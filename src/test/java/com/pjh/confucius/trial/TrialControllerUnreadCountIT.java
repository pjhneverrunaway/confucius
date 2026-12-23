package com.pjh.confucius.trial;

import static org.assertj.core.api.Assertions.assertThat;

import com.pjh.confucius.member.Member;
import com.pjh.confucius.member.MemberRepository;
import com.pjh.confucius.member.TrialMember;
import com.pjh.confucius.member.TrialMemberRepository;
import com.pjh.confucius.test.AuthTestSupport;
import com.pjh.confucius.test.LiquibaseSchema;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Real-HTTP, real-Postgres proof of contracts/auth-api.md's
 * GET /api/trials/{trialId} — exercises the controller directly (not
 * just the repository/Kafka plumbing), covering spec.md 003's US2
 * acceptance scenarios and SC-002/SC-003/SC-004. As of 004-auth, the
 * requesting member comes from an authenticated session instead of a
 * memberId query parameter (004-auth research.md §10), so every member here is a
 * real, logged-in Member, not just an ad-hoc UUID.
 */
/** @DirtiesContext — see ReadSeqFlushIT's Javadoc for why this matters when run alongside other such classes. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TrialControllerUnreadCountIT {

    private static final String PASSWORD = "password123";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.16");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.1");

    @Container
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.kafka.streams.application-id", () -> "trial-controller-unread-it-" + UUID.randomUUID());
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

    @LocalServerPort
    private int port;

    @Autowired
    private TrialRepository trialRepository;

    @Autowired
    private TrialMemberRepository trialMemberRepository;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private RestClient restClient;

    @BeforeEach
    void setUpRestClient() {
        restClient = RestClient.create("http://localhost:" + port);
    }

    @Test
    void unreadCountIsZeroRightAfterReadSeqIsAdvancedToMatchLastSeq() {
        Seed seed = seedTrial(5L, 5L);

        assertThat(getUnreadCount(seed)).isZero();
    }

    @Test
    void unreadCountIsPositiveWhenAnotherMembersEventHasntBeenAcknowledged() {
        Seed seed = seedTrial(7L, 5L);

        assertThat(getUnreadCount(seed)).isEqualTo(2L);
    }

    @Test
    void unreadCountIsUnaffectedByTheMembersOwnProducedEvent() {
        // Seeded as if the member's own action already advanced both lastSeq
        // and readSeq equally (003-unread-tracking research.md §7) — their own action was never
        // counted unread in the first place, so there's nothing to "clear".
        Seed seed = seedTrial(3L, 3L);

        assertThat(getUnreadCount(seed)).isZero();
    }

    @Test
    void disconnectReconnectCycleAloneNeitherClearsNorInflatesUnreadCount() {
        Seed seed = seedTrial(4L, 1L);

        long firstRead = getUnreadCount(seed);
        // No read-ack sent in between — simulating a disconnect/reconnect with
        // no server-side state change (003-unread-tracking research.md §6).
        long secondRead = getUnreadCount(seed);

        assertThat(firstRead).isEqualTo(3L);
        assertThat(secondRead).isEqualTo(3L);
    }

    @Test
    void memberNotInTrialReturnsNotFound() {
        Seed seed = seedTrial(1L, 0L);
        Member outsider = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "outsider-" + UUID.randomUUID() + "@example.com", PASSWORD);
        String cookie = AuthTestSupport.login(restClient, outsider.getEmail(), PASSWORD);

        ResponseEntity<Void> response = restClient
                .get()
                .uri("/api/trials/{trialId}", seed.trial().getId())
                .header(HttpHeaders.COOKIE, cookie)
                .retrieve()
                .onStatus(status -> true, (req, res) -> { })
                .toBodilessEntity();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private record Seed(Trial trial, Member member) {
    }

    private Seed seedTrial(long lastSeq, long readSeq) {
        Member member = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "member-" + UUID.randomUUID() + "@example.com", PASSWORD);
        Trial trial = trialRepository.save(Trial.create("issue", UUID.randomUUID().toString()));
        trialMemberRepository.save(TrialMember.creator(trial, member.getId(), "nick"));
        trialRepository.advanceLastSeqIfGreater(trial.getId(), lastSeq);
        trialMemberRepository.advanceReadSeqIfGreater(trial.getId(), member.getId(), readSeq);
        return new Seed(trial, member);
    }

    private long getUnreadCount(Seed seed) {
        String cookie = AuthTestSupport.login(restClient, seed.member().getEmail(), PASSWORD);
        TrialController.TrialStateResponse body = restClient
                .get()
                .uri("/api/trials/{trialId}", seed.trial().getId())
                .header(HttpHeaders.COOKIE, cookie)
                .retrieve()
                .body(TrialController.TrialStateResponse.class);
        return body.unreadCount();
    }
}
