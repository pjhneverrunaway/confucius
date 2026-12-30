package com.pjh.confucius.chat.messaging.kafka.streams.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

import com.pjh.confucius.chat.messaging.kafka.streams.config.TranscriptTopology;
import com.pjh.confucius.chat.messaging.kafka.streams.processor.TranscriptProcessor;
import com.pjh.confucius.chat.model.TranscriptEntry;
import com.pjh.confucius.chat.model.TranscriptKey;
import com.pjh.confucius.chat.service.TranscriptReader;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.common.serialization.UUIDSerializer;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.apache.kafka.streams.state.KeyValueStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * Manual benchmark documenting specs/002-trial-message-store/benchmark.md:
 * compares the append/read operation itself — direct-Postgres (the path
 * 001-trial-lifecycle used for SystemMessage) vs. TranscriptProcessor's
 * RocksDB state-store write/range-scan (the operation this feature's
 * design actually bets on for performance) — with Kafka's own
 * broker/network/durability round-trip measured separately, not folded
 * into the append-speed number (that round-trip is a distinct, real cost,
 * but it is Kafka's cost, not RocksDB's).
 *
 * <p>The isolated RocksDB measurement uses {@code TopologyTestDriver} (the
 * same no-broker harness {@code TranscriptProcessorTest} already uses) —
 * {@code pipeInput()} runs {@code TranscriptProcessor.process()}
 * synchronously against a real RocksDB-backed state store: no network,
 * no consumer poll loop, no broker round trip. That isolates the actual
 * LSM-tree append this feature was chosen for.
 *
 * <p>Deliberately self-contained: it does NOT call
 * {@code SystemMessageService} (the real Postgres path), since
 * that gets deleted once SystemMessageService is rewired onto this
 * feature's store. This class owns its own minimal schema/JDBC so the
 * comparison stays reproducible as a standing demonstration even after the
 * real source no longer has a Postgres message path at all.
 *
 * <p>Not a correctness test (no CI value, environment-sensitive numbers) —
 * run manually: {@code ./gradlew test --tests MessageStoreBenchmarkIT -Dbenchmark=true}
 */
@Testcontainers
@EnabledIfSystemProperty(named = "benchmark", matches = "true")
class MessageStoreBenchmarkIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.16");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.1");

    private static final int[] BURST_SIZES = {100, 1_000, 5_000, 20_000};
    private static final int LATENCY_SAMPLES = 50;
    private static final int READ_HISTORY_SIZE = 5_000;
    private static final int READ_REPS = 10;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private TopologyTestDriver driver;
    private KafkaStreams kafkaStreams;

    @AfterEach
    void tearDown() {
        if (driver != null) {
            driver.close();
        }
        if (kafkaStreams != null) {
            kafkaStreams.close(Duration.ofSeconds(10));
        }
    }

    @Test
    void benchmark() throws Exception {
        try (Connection pg = postgresConnection()) {
            createPostgresSchema(pg);

            System.out.println("\n================================================================");
            System.out.println("PRIMARY: pure append-operation speed (no broker, no network, no polling)");
            System.out.println("================================================================");
            for (int n : BURST_SIZES) {
                double pgThroughput = burstPostgres(pg, n);
                double rocksThroughput = burstRocksDb(n);
                System.out.printf(
                        "N=%-6d  postgres-append=%9.1f op/s   rocksdb-append=%10.1f op/s   speedup=%.2fx%n",
                        n, pgThroughput, rocksThroughput, rocksThroughput / pgThroughput);
            }

            System.out.println("\n--- Per-append latency (" + LATENCY_SAMPLES + " samples, no batching) ---");
            long[] pgLatencies = latencyPostgres(pg, LATENCY_SAMPLES);
            long[] rocksLatencies = latencyRocksDb(LATENCY_SAMPLES);
            printPercentiles("postgres append", pgLatencies);
            printPercentiles("rocksdb  append", rocksLatencies);

            System.out.println("\n--- Full-history read speed (" + READ_HISTORY_SIZE + " rows/entries, "
                    + READ_REPS + " reps) ---");
            UUID pgTrial = UUID.randomUUID();
            insertTrial(pg, pgTrial);
            for (int i = 0; i < READ_HISTORY_SIZE; i++) {
                appendPostgres(pg, pgTrial);
            }
            double pgReadMs = readAllPostgres(pg, pgTrial, READ_REPS);
            double rocksReadMs = readAllRocksDb(READ_HISTORY_SIZE, READ_REPS);
            System.out.printf("postgres SELECT ... ORDER BY seq:     %.3f ms/read%n", pgReadMs);
            System.out.printf("rocksdb  messageStore.range():        %.3f ms/read%n", rocksReadMs);

            System.out.println("\n================================================================");
            System.out.println("SECONDARY (for context only): full Kafka Streams pipeline latency —");
            System.out.println("this is Kafka's own produce/broker-ack/consumer-poll round trip,");
            System.out.println("NOT the RocksDB append operation measured above.");
            System.out.println("================================================================");
            kafkaStreams = startStreams();
            TranscriptReader reader = new TranscriptReader(kafkaStreams);
            try (KafkaProducer<UUID, String> producer = producer()) {
                for (int n : BURST_SIZES) {
                    if (n > 5_000) {
                        continue; // keep the real-broker section fast; the point is already made above
                    }
                    BurstResult kafkaResult = burstKafka(producer, reader, n);
                    System.out.printf(
                            "N=%-6d  kafka-produce-ack=%9.1f msg/s   rocksdb-catchup-lag=%7.1f ms (until all %d queryable)%n",
                            n, kafkaResult.ackThroughput, kafkaResult.catchupLagMs, n);
                }
                long[] kafkaLatencies = latencyKafka(producer, reader, LATENCY_SAMPLES);
                printPercentiles("full pipeline  ", kafkaLatencies);
            }
        }
    }

    // ---- Postgres side: self-contained, no dependency on main's SystemMessage classes ----

    private Connection postgresConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private void createPostgresSchema(Connection pg) throws SQLException {
        try (var st = pg.createStatement()) {
            st.execute("CREATE TABLE trial (id UUID PRIMARY KEY)");
            st.execute(
                    "CREATE TABLE system_message ("
                            + "id UUID NOT NULL PRIMARY KEY, "
                            + "trial_id UUID NOT NULL REFERENCES trial(id), "
                            + "seq BIGINT NOT NULL, "
                            + "type VARCHAR(32) NOT NULL, "
                            + "payload JSONB, "
                            + "created_at TIMESTAMP NOT NULL, "
                            + "CONSTRAINT uk_system_message_trial_seq UNIQUE (trial_id, seq))");
        }
    }

    private void insertTrial(Connection pg, UUID trialId) throws SQLException {
        try (PreparedStatement ps = pg.prepareStatement("INSERT INTO trial(id) VALUES (?)")) {
            ps.setObject(1, trialId);
            ps.executeUpdate();
        }
    }

    /** Mirrors SystemMessageService.append(): lock trial row, max(seq)+1, insert, commit. */
    private void appendPostgres(Connection pg, UUID trialId) throws SQLException {
        pg.setAutoCommit(false);
        try (PreparedStatement lock = pg.prepareStatement("SELECT id FROM trial WHERE id = ? FOR UPDATE")) {
            lock.setObject(1, trialId);
            lock.executeQuery();
        }
        long nextSeq;
        try (PreparedStatement maxSeq =
                pg.prepareStatement("SELECT COALESCE(MAX(seq), 0) FROM system_message WHERE trial_id = ?")) {
            maxSeq.setObject(1, trialId);
            try (ResultSet rs = maxSeq.executeQuery()) {
                rs.next();
                nextSeq = rs.getLong(1) + 1;
            }
        }
        try (PreparedStatement insert = pg.prepareStatement(
                "INSERT INTO system_message(id, trial_id, seq, type, payload, created_at) VALUES (?, ?, ?, ?, ?::jsonb, ?)")) {
            insert.setObject(1, UUID.randomUUID());
            insert.setObject(2, trialId);
            insert.setLong(3, nextSeq);
            insert.setString(4, "MEMBER_JOINED");
            insert.setString(5, "{}");
            insert.setTimestamp(6, Timestamp.from(Instant.now()));
            insert.executeUpdate();
        }
        pg.commit();
    }

    private double burstPostgres(Connection pg, int n) throws SQLException {
        UUID trialId = UUID.randomUUID();
        insertTrial(pg, trialId);
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            appendPostgres(pg, trialId);
        }
        double elapsedSeconds = (System.nanoTime() - start) / 1_000_000_000.0;
        return n / elapsedSeconds;
    }

    private long[] latencyPostgres(Connection pg, int samples) throws SQLException {
        UUID trialId = UUID.randomUUID();
        insertTrial(pg, trialId);
        long[] latencies = new long[samples];
        for (int i = 0; i < samples; i++) {
            long start = System.nanoTime();
            appendPostgres(pg, trialId);
            latencies[i] = System.nanoTime() - start;
        }
        return latencies;
    }

    private double readAllPostgres(Connection pg, UUID trialId, int reps) throws SQLException {
        long total = 0;
        for (int i = 0; i < reps; i++) {
            long start = System.nanoTime();
            try (PreparedStatement ps = pg.prepareStatement(
                    "SELECT id, seq, type, payload, created_at FROM system_message WHERE trial_id = ? ORDER BY seq")) {
                ps.setObject(1, trialId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rs.getLong("seq");
                        rs.getString("type");
                        rs.getString("payload");
                    }
                }
            }
            total += System.nanoTime() - start;
        }
        return (total / (double) reps) / 1_000_000.0;
    }

    // ---- RocksDB side (PRIMARY): TopologyTestDriver — no broker, no network, no polling ----

    private TopologyTestDriver createTopologyTestDriver() {
        Properties props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "message-store-benchmark-" + UUID.randomUUID());
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "dummy:1234");
        return new TopologyTestDriver(new TranscriptTopology(objectMapper, mock(SimpMessagingTemplate.class)).build(), props);
    }

    private double burstRocksDb(int n) {
        TopologyTestDriver localDriver = createTopologyTestDriver();
        try {
            TestInputTopic<UUID, String> inputTopic = localDriver.createInputTopic(
                    TranscriptTopology.INPUT_TOPIC, Serdes.UUID().serializer(), Serdes.String().serializer());
            UUID trialId = UUID.randomUUID();
            long start = System.nanoTime();
            for (int i = 0; i < n; i++) {
                inputTopic.pipeInput(trialId, systemMessageJson(trialId));
            }
            double elapsedSeconds = (System.nanoTime() - start) / 1_000_000_000.0;
            return n / elapsedSeconds;
        } finally {
            localDriver.close();
        }
    }

    private long[] latencyRocksDb(int samples) {
        TopologyTestDriver localDriver = createTopologyTestDriver();
        try {
            TestInputTopic<UUID, String> inputTopic = localDriver.createInputTopic(
                    TranscriptTopology.INPUT_TOPIC, Serdes.UUID().serializer(), Serdes.String().serializer());
            UUID trialId = UUID.randomUUID();
            long[] latencies = new long[samples];
            for (int i = 0; i < samples; i++) {
                long start = System.nanoTime();
                inputTopic.pipeInput(trialId, systemMessageJson(trialId));
                latencies[i] = System.nanoTime() - start;
            }
            return latencies;
        } finally {
            localDriver.close();
        }
    }

    private double readAllRocksDb(int historySize, int reps) {
        driver = createTopologyTestDriver();
        TestInputTopic<UUID, String> inputTopic = driver.createInputTopic(
                TranscriptTopology.INPUT_TOPIC, Serdes.UUID().serializer(), Serdes.String().serializer());
        UUID trialId = UUID.randomUUID();
        for (int i = 0; i < historySize; i++) {
            inputTopic.pipeInput(trialId, systemMessageJson(trialId));
        }
        KeyValueStore<TranscriptKey, TranscriptEntry> messageStore =
                driver.getKeyValueStore(TranscriptProcessor.MESSAGE_STORE_NAME);

        long total = 0;
        for (int i = 0; i < reps; i++) {
            long start = System.nanoTime();
            try (var iterator =
                    messageStore.range(TranscriptKey.rangeStart(trialId), TranscriptKey.rangeEnd(trialId))) {
                while (iterator.hasNext()) {
                    iterator.next();
                }
            }
            total += System.nanoTime() - start;
        }
        return (total / (double) reps) / 1_000_000.0;
    }

    private String systemMessageJson(UUID trialId) {
        return "{\"trialId\":\"" + trialId + "\",\"type\":\"MEMBER_JOINED\",\"payload\":{}}";
    }

    // ---- Kafka Streams full pipeline (SECONDARY, for context): real broker, real network ----

    private void createTopics() throws Exception {
        Map<String, Object> adminProps = new HashMap<>();
        adminProps.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        try (Admin admin = Admin.create(adminProps)) {
            admin.createTopics(List.of(
                            new NewTopic(TranscriptTopology.INPUT_TOPIC, 1, (short) 1),
                            new NewTopic(TranscriptTopology.OUTPUT_TOPIC, 1, (short) 1)))
                    .all()
                    .get();
        }
    }

    private KafkaStreams startStreams() throws Exception {
        createTopics();
        TranscriptTopology topologyBuilder = new TranscriptTopology(objectMapper, mock(SimpMessagingTemplate.class));
        Map<String, Object> props = new HashMap<>();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "message-store-benchmark-live-" + UUID.randomUUID());
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        KafkaStreams streams = new KafkaStreams(topologyBuilder.build(), new StreamsConfig(props));
        streams.start();
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(streams.state()).isEqualTo(KafkaStreams.State.RUNNING));
        return streams;
    }

    private KafkaProducer<UUID, String> producer() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, UUIDSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        return new KafkaProducer<>(props);
    }

    private void send(KafkaProducer<UUID, String> producer, UUID trialId) throws Exception {
        producer.send(new ProducerRecord<>(TranscriptTopology.INPUT_TOPIC, trialId, systemMessageJson(trialId)))
                .get();
    }

    private record BurstResult(double ackThroughput, double catchupLagMs) {
    }

    private BurstResult burstKafka(KafkaProducer<UUID, String> producer, TranscriptReader reader, int n)
            throws Exception {
        UUID trialId = UUID.randomUUID();
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            send(producer, trialId);
        }
        double ackThroughput = n / ((System.nanoTime() - start) / 1_000_000_000.0);

        long catchupStart = System.nanoTime();
        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(1))
                .ignoreExceptions()
                .untilAsserted(() -> assertThat(reader.readHistory(trialId)).hasSize(n));
        double catchupLagMs = (System.nanoTime() - catchupStart) / 1_000_000.0;
        return new BurstResult(ackThroughput, catchupLagMs);
    }

    private long[] latencyKafka(KafkaProducer<UUID, String> producer, TranscriptReader reader, int samples)
            throws Exception {
        UUID trialId = UUID.randomUUID();
        long[] latencies = new long[samples];
        for (int i = 0; i < samples; i++) {
            int expectedSize = i + 1;
            long start = System.nanoTime();
            send(producer, trialId);
            await().atMost(Duration.ofSeconds(30))
                    .pollInterval(Duration.ofMillis(1))
                    .ignoreExceptions()
                    .untilAsserted(() -> assertThat(reader.readHistory(trialId)).hasSize(expectedSize));
            latencies[i] = System.nanoTime() - start;
        }
        return latencies;
    }

    private void printPercentiles(String label, long[] nanos) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        System.out.printf(
                "%s  p50=%.3fms  p95=%.3fms  max=%.3fms%n",
                label,
                sorted[sorted.length / 2] / 1_000_000.0,
                sorted[(int) (sorted.length * 0.95)] / 1_000_000.0,
                sorted[sorted.length - 1] / 1_000_000.0);
    }
}
