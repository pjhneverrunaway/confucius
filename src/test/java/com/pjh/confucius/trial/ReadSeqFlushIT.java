package com.pjh.confucius.trial;

import static org.assertj.core.api.Assertions.assertThat;

import com.pjh.confucius.member.domain.Member;
import com.pjh.confucius.member.domain.MemberRepository;
import com.pjh.confucius.trial.domain.trial.Trial;
import com.pjh.confucius.trial.domain.trialmember.TrialMember;
import com.pjh.confucius.trial.domain.trialmember.TrialMemberRepository;
import com.pjh.confucius.trial.domain.trial.TrialRepository;
import com.pjh.confucius.test.AuthTestSupport;
import com.pjh.confucius.test.LiquibaseSchema;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Real-Postgres proof of TrialRepository.advanceLastSeqIfGreater and
 * TrialMemberRepository.advanceReadSeqIfGreater's idempotent
 * GREATEST-via-guard semantics (data-model.md Trial.lastSeq,
 * TrialMember.readSeq; 003-unread-tracking research.md §4/§5) — a lower incoming seq is a
 * no-op, a higher one advances and reports it via the affected-row
 * count, and redundant/concurrent-equivalent calls are safe to repeat.
 *
 * <p>Full @SpringBootTest, not a test slice — this Spring Boot version
 * has none (no @DataJpaTest/@AutoConfigureTestDatabase on the
 * classpath), consistent with this project's existing style of always
 * exercising the real, fully-wired app rather than mocks or slices.
 * Kafka is still required alongside Postgres purely because the full
 * context includes KafkaStreamsConfig's KafkaStreams bean.
 *
 * <p>@DirtiesContext forces Spring to close this context (and its
 * KafkaStreams bean) right after this class finishes, rather than
 * leaving it in the test-context cache — without it, running this
 * alongside other Testcontainers-backed @SpringBootTest classes in one
 * JVM can leave multiple live KafkaStreams instances open at once,
 * which deadlocks during shutdown (observed: a StreamThread blocked
 * forever in coordinatorUnknownAndUnreadySync while close() held a
 * conflicting lock).
 */
@Testcontainers
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReadSeqFlushIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.16");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.1");

    // Spring Session's Redis-backed store (004-auth) is wired app-wide, so
    // every full @SpringBootTest needs a reachable Redis regardless of
    // whether this particular test exercises auth.
    @Container
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.kafka.streams.application-id", () -> "read-seq-flush-it-" + UUID.randomUUID());
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @BeforeAll
    static void migrate() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            LiquibaseSchema.apply(connection);
        }
    }

    @Autowired
    private TrialRepository trialRepository;

    @Autowired
    private TrialMemberRepository trialMemberRepository;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void advanceLastSeqIfGreaterIsIdempotentAndReportsWhetherItAdvanced() {
        Trial trial = trialRepository.save(Trial.create("issue", UUID.randomUUID().toString()));

        assertThat(trialRepository.advanceLastSeqIfGreater(trial.getId(), 0L)).isZero();
        assertThat(trialRepository.advanceLastSeqIfGreater(trial.getId(), 5L)).isEqualTo(1);
        assertThat(trialRepository.findById(trial.getId()).orElseThrow().getLastSeq()).isEqualTo(5L);

        assertThat(trialRepository.advanceLastSeqIfGreater(trial.getId(), 3L)).isZero();
        assertThat(trialRepository.findById(trial.getId()).orElseThrow().getLastSeq()).isEqualTo(5L);

        assertThat(trialRepository.advanceLastSeqIfGreater(trial.getId(), 5L)).isZero();
        assertThat(trialRepository.findById(trial.getId()).orElseThrow().getLastSeq()).isEqualTo(5L);
    }

    @Test
    void advanceReadSeqIfGreaterIsIdempotentAndReportsWhetherItAdvanced() {
        Trial trial = trialRepository.save(Trial.create("issue", UUID.randomUUID().toString()));
        Member seededMember = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "member-" + UUID.randomUUID() + "@example.com", "password123");
        UUID memberId = seededMember.getId();
        TrialMember member = trialMemberRepository.save(TrialMember.creator(trial, memberId, "nick"));

        assertThat(trialMemberRepository.advanceReadSeqIfGreater(trial.getId(), memberId, 0L)).isZero();
        assertThat(trialMemberRepository.advanceReadSeqIfGreater(trial.getId(), memberId, 4L)).isEqualTo(1);
        assertThat(trialMemberRepository.findById(member.getId()).orElseThrow().getReadSeq()).isEqualTo(4L);

        assertThat(trialMemberRepository.advanceReadSeqIfGreater(trial.getId(), memberId, 2L)).isZero();
        assertThat(trialMemberRepository.advanceReadSeqIfGreater(trial.getId(), memberId, 4L)).isZero();
        assertThat(trialMemberRepository.findById(member.getId()).orElseThrow().getReadSeq()).isEqualTo(4L);
    }
}
