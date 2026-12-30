package com.pjh.confucius.chat.messaging.kafka.streams.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

import com.pjh.confucius.chat.messaging.kafka.streams.config.TranscriptTopology;
import com.pjh.confucius.chat.model.ChatMessageEntry;
import com.pjh.confucius.chat.model.SystemMessageEntry;
import com.pjh.confucius.chat.model.SystemMessageType;
import com.pjh.confucius.chat.model.TranscriptEntry;
import com.pjh.confucius.chat.service.exception.StoreRestoringException;
import com.pjh.confucius.chat.service.TranscriptReader;

import java.nio.file.Files;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.common.serialization.UUIDSerializer;
import org.apache.kafka.streams.CloseOptions;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.processor.StateRestoreListener;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * Real-broker test of US2 (spec.md): a trial's recorded history survives
 * a server process restart (SC-003), and a read attempted while the
 * local store is still restoring fails clearly with a retryable
 * StoreRestoringException instead of blocking or returning partial data
 * (002-trial-message-store FR-004). The "restart" is simulated by closing
 * the first KafkaStreams instance and starting a second with a fresh,
 * empty state.dir but the same application.id, forcing a real restore
 * from the Kafka changelog rather than a fast local-disk resume
 * (002-trial-message-store research.md §8).
 */
@Testcontainers
class TranscriptRestartIT {

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.1");

    @Test
    void historySurvivesRestartAndRestoringReadsFailClearly() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        String applicationId = "transcript-restart-it-" + UUID.randomUUID();
        UUID trialId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        createTopics();

        // Kafka Streams stores state data both on local disk and in Kafka changelog topics.
        // First, we run the Streams application using a temporary state directory and then close it.
        // Next, we restart the application with a different, empty state directory.
        // Since the local state is unavailable, Kafka Streams restores the state by reading from the changelog topics.
        // During this restoration process, we verify that attempting to read from the state store throws the expected StoreRestoringException until restoration is complete.
        KafkaStreams firstRun = startStreams(objectMapper, applicationId, Files.createTempDirectory("ks-state-1"));
        try {
            TranscriptReader firstReader = new TranscriptReader(firstRun);
            try (KafkaProducer<UUID, String> producer = producer()) {
                send(producer, trialId, "{\"trialId\":\"" + trialId + "\",\"type\":\"MEMBER_JOINED\",\"payload\":{}}");
                send(
                        producer,
                        trialId,
                        "{\"trialId\":\"" + trialId + "\",\"memberId\":\"" + memberId
                                + "\",\"content\":\"before restart\",\"nonce\":\"n-1\"}");
            }
            await().atMost(Duration.ofSeconds(30))
                    .ignoreExceptions()
                    .untilAsserted(() -> assertThat(firstReader.readHistory(trialId)).hasSize(2));
        } finally {
            // KafkaStreams.close() does not leave the consumer group by default
            // (REMAIN_IN_GROUP) — without LEAVE_GROUP, the broker treats this
            // member as still alive until session.timeout.ms elapses, stalling
            // secondRun's rebalance until then.
            firstRun.close(CloseOptions.groupMembershipOperation(CloseOptions.GroupMembershipOperation.LEAVE_GROUP)
                    .withTimeout(Duration.ofSeconds(10)));
        }

        KafkaStreams secondRun = buildStreams(objectMapper, applicationId, Files.createTempDirectory("ks-state-2"));
        TranscriptReader secondReader = new TranscriptReader(secondRun);
        CountDownLatch probed = new CountDownLatch(1);
        AtomicReference<Throwable> probeFailure = new AtomicReference<>();
        secondRun.setGlobalStateRestoreListener(new StateRestoreListener() {
            @Override
            public void onRestoreStart(
                    TopicPartition topicPartition, String storeName, long startingOffset, long endingOffset) {
                if (probed.getCount() == 0) {
                    return;
                }
                try {
                    // onRestoreStart fires synchronously on the restoring thread, before any
                    // batch is actually replayed — probing readHistory() from inside this
                    // callback is the only race-free way to land on "restoration genuinely in
                    // progress" (KafkaStreams.State has no separate RESTORING value; restoring
                    // happens inside REBALANCING, and polling state() after start() could just
                    // as easily observe CREATED before restoration has even begun).
                    if (secondRun.state() != KafkaStreams.State.REBALANCING) {
                        throw new AssertionError(
                                "expected REBALANCING while a store is actively restoring, was "
                                        + secondRun.state());
                    }
                    secondReader.readHistory(trialId);
                    probeFailure.set(new AssertionError("expected StoreRestoringException mid-restore"));
                } catch (StoreRestoringException expected) {
                    // this is the behavior under test
                } catch (Throwable t) {
                    probeFailure.set(t);
                } finally {
                    probed.countDown();
                }
            }

            @Override
            public void onBatchRestored(
                    TopicPartition topicPartition, String storeName, long batchEndOffset, long numRestored) {}

            @Override
            public void onRestoreEnd(TopicPartition topicPartition, String storeName, long totalRestored) {}
        });
        secondRun.start();
        try {
            assertThat(probed.await(30, TimeUnit.SECONDS))
                    .as("expected onRestoreStart to fire within 30s")
                    .isTrue();
            if (probeFailure.get() != null) {
                throw new AssertionError("mid-restore probe failed", probeFailure.get());
            }

            await().atMost(Duration.ofSeconds(60))
                    .pollInterval(Duration.ofSeconds(1))
                    .ignoreExceptions()
                    .untilAsserted(() -> assertThat(secondReader.readHistory(trialId)).hasSize(2));

            List<TranscriptEntry> restoredHistory = secondReader.readHistory(trialId);
            assertThat(restoredHistory.stream().map(TranscriptEntry::seq).toList()).containsExactly(1L, 2L);
            assertThat(((SystemMessageEntry) restoredHistory.get(0)).type()).isEqualTo(
                    SystemMessageType.MEMBER_JOINED);
            assertThat(((ChatMessageEntry) restoredHistory.get(1)).content()).isEqualTo("before restart");
        } finally {
            secondRun.close(Duration.ofSeconds(10));
        }
    }

    private KafkaStreams startStreams(ObjectMapper objectMapper, String applicationId, java.nio.file.Path stateDir) {
        KafkaStreams streams = buildStreams(objectMapper, applicationId, stateDir);
        streams.start();
        return streams;
    }

    private KafkaStreams buildStreams(ObjectMapper objectMapper, String applicationId, java.nio.file.Path stateDir) {
        TranscriptTopology topologyBuilder = new TranscriptTopology(objectMapper, mock(SimpMessagingTemplate.class));
        Map<String, Object> props = new HashMap<>();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, applicationId);
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(StreamsConfig.STATE_DIR_CONFIG, stateDir.toString());
        props.put(StreamsConfig.COMMIT_INTERVAL_MS_CONFIG, 100L);
        return new KafkaStreams(topologyBuilder.build(), new StreamsConfig(props));
    }

    private KafkaProducer<UUID, String> producer() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, UUIDSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        return new KafkaProducer<>(props);
    }

    private void send(KafkaProducer<UUID, String> producer, UUID trialId, String json) {
        producer.send(new ProducerRecord<>(TranscriptTopology.INPUT_TOPIC, trialId, json));
        producer.flush();
    }

    /**
     * Kafka Streams' internal consumer explicitly disables consumer-side
     * auto-topic-creation — OUTBOX_CDC_TOPIC/NONCE_EVICTION_TOPIC are pure
     * source topics nothing in this test ever produces to, so they need
     * creating explicitly (matching KafkaStreamsConfig's production
     * NewTopic beans), unlike INPUT_TOPIC/OUTPUT_TOPIC which happen to
     * get producer-side auto-created via this test's own producer/sink.
     */
    private void createTopics() throws Exception {
        Map<String, Object> adminProps = new HashMap<>();
        adminProps.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        try (Admin admin = Admin.create(adminProps)) {
            admin.createTopics(List.of(
                            new NewTopic(TranscriptTopology.INPUT_TOPIC, 1, (short) 1),
                            new NewTopic(TranscriptTopology.OUTPUT_TOPIC, 1, (short) 1),
                            new NewTopic(TranscriptTopology.OUTBOX_CDC_TOPIC, 1, (short) 1),
                            new NewTopic(TranscriptTopology.NONCE_EVICTION_TOPIC, 1, (short) 1)))
                    .all()
                    .get();
        }
    }
}
