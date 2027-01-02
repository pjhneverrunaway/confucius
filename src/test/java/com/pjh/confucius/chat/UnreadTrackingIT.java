package com.pjh.confucius.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.pjh.confucius.chat.model.NonceKey;
import com.pjh.confucius.chat.model.ReadSeqKey;
import com.pjh.confucius.chat.service.ReadSeqCache;
import com.pjh.confucius.chat.service.ReadSeqFlushScheduler;
import com.pjh.confucius.chat.messaging.kafka.streams.processor.dto.ChatMessageRequested;
import com.pjh.confucius.chat.messaging.kafka.streams.processor.dto.SystemMessageRequested;
import com.pjh.confucius.chat.model.SystemMessageType;
import com.pjh.confucius.chat.service.TranscriptReader;
import com.pjh.confucius.chat.messaging.kafka.streams.processor.TranscriptProcessor;
import com.pjh.confucius.chat.messaging.kafka.streams.config.TranscriptTopology;
import com.pjh.confucius.member.domain.Member;
import com.pjh.confucius.member.domain.MemberRepository;
import com.pjh.confucius.test.AuthTestSupport;
import com.pjh.confucius.test.LiquibaseSchema;
import com.pjh.confucius.trial.domain.trial.Trial;
import com.pjh.confucius.trial.domain.trial.TrialRepository;
import com.pjh.confucius.trial.domain.trialmember.TrialMember;
import com.pjh.confucius.trial.domain.trialmember.TrialMemberRepository;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.common.serialization.UUIDSerializer;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StoreQueryParameters;
import org.apache.kafka.streams.state.QueryableStoreTypes;
import org.apache.kafka.streams.state.ReadOnlyKeyValueStore;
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
import tools.jackson.databind.ObjectMapper;

/**
 * Real-broker, real-Postgres end-to-end proof of US2's tracking pipeline
 * (spec.md; 003-unread-tracking research.md §4, §5, §10): a produced SystemMessageRequested
 * advances Trial.lastSeq via LastSeqUpdateListener; a simulated
 * read-acknowledgment landing in ReadSeqCache and then flushed advances
 * TrialMember.readSeq and fires a NonceEvictionRequested that actually
 * removes the now-redundant nonce entry from nonceStore.
 */
/** @DirtiesContext — see ReadSeqFlushIT's Javadoc for why this matters when run alongside other such classes. */
@Testcontainers
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class UnreadTrackingIT {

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
        registry.add("spring.kafka.streams.application-id", () -> "unread-tracking-it-" + UUID.randomUUID());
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
    private TranscriptReader transcriptReader;

    @Autowired
    private KafkaStreams kafkaStreams;

    @Autowired
    private ReadSeqCache readSeqCache;

    @Autowired
    private ReadSeqFlushScheduler readSeqFlushScheduler;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void lastSeqAdvancesAndConfirmedReadEvictsItsNonce() {
        Trial trial = trialRepository.save(Trial.create("issue", UUID.randomUUID().toString()));
        UUID trialId = trial.getId();
        Member seededMember = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "member-" + UUID.randomUUID() + "@example.com", "password123");
        UUID memberId = seededMember.getId();
        TrialMember member = trialMemberRepository.save(TrialMember.creator(trial, memberId, "nick"));

        try (KafkaProducer<UUID, String> producer = producer()) {
            SystemMessageRequested requested =
                    new SystemMessageRequested(trialId, SystemMessageType.MEMBER_JOINED, Map.of());
            producer.send(new ProducerRecord<>(
                    TranscriptTopology.INPUT_TOPIC, trialId, objectMapper.writeValueAsString(requested)));
        }

        await().atMost(Duration.ofSeconds(30))
                .ignoreExceptions()
                .untilAsserted(
                        () -> assertThat(trialRepository.findById(trialId).orElseThrow().getLastSeq()).isEqualTo(1L));

        try (KafkaProducer<UUID, String> producer = producer()) {
            ChatMessageRequested chatRequested = new ChatMessageRequested(trialId, memberId, "hello", "n-1");
            producer.send(new ProducerRecord<>(
                    TranscriptTopology.INPUT_TOPIC, trialId, objectMapper.writeValueAsString(chatRequested)));
        }

        await().atMost(Duration.ofSeconds(30))
                .ignoreExceptions()
                .untilAsserted(() -> assertThat(transcriptReader.readHistory(trialId)).hasSize(2));
        await().atMost(Duration.ofSeconds(30))
                .ignoreExceptions()
                .untilAsserted(
                        () -> assertThat(trialRepository.findById(trialId).orElseThrow().getLastSeq()).isEqualTo(2L));

        assertThat(nonceStore().get(new NonceKey(trialId, memberId, "n-1"))).isEqualTo(2L);

        // Simulate a read-acknowledgment reaching ReadSeqCache (003-unread-tracking research.md §7 — same
        // mechanism regardless of who produced the acknowledged entry), then flush.
        readSeqCache.recordRead(new ReadSeqKey(trialId, memberId), 2L);
        readSeqFlushScheduler.flush();

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(trialMemberRepository.findById(member.getId()).orElseThrow()
                        .getReadSeq()).isEqualTo(2L));

        await().atMost(Duration.ofSeconds(30))
                .ignoreExceptions()
                .untilAsserted(
                        () -> assertThat(nonceStore().get(new NonceKey(trialId, memberId, "n-1"))).isNull());
    }

    private ReadOnlyKeyValueStore<NonceKey, Long> nonceStore() {
        return kafkaStreams.store(StoreQueryParameters.fromNameAndType(
                TranscriptProcessor.NONCE_STORE_NAME, QueryableStoreTypes.keyValueStore()));
    }

    private KafkaProducer<UUID, String> producer() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, UUIDSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        return new KafkaProducer<>(props);
    }
}
