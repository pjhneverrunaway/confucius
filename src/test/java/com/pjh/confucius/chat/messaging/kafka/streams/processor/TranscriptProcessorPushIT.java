package com.pjh.confucius.chat.messaging.kafka.streams.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.pjh.confucius.chat.messaging.kafka.streams.config.TranscriptTopology;
import com.pjh.confucius.chat.messaging.kafka.streams.processor.dto.SystemMessagePush;
import com.pjh.confucius.chat.messaging.kafka.streams.processor.dto.SystemMessageRequested;
import com.pjh.confucius.chat.model.SystemMessageType;
import com.pjh.confucius.chat.service.TranscriptReader;
import java.nio.file.Files;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.common.serialization.UUIDSerializer;
import org.apache.kafka.streams.CloseOptions;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StreamsConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * Real-broker proof that completing 002's SystemMessage cutover didn't
 * silently drop real-time delivery (003-unread-tracking spec.md US1,
 * 003-unread-tracking research.md §1-§3): TranscriptProcessor pushes directly, reshaped to
 * the pre-existing wire shape, and the entry survives a restart exactly
 * like 002's own TranscriptRestartIT already proves for storage alone.
 */
@Testcontainers
class TranscriptProcessorPushIT {

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.1");

    private KafkaStreams kafkaStreams;

    @AfterEach
    void tearDown() {
        if (kafkaStreams != null) {
            kafkaStreams.close(Duration.ofSeconds(10));
        }
    }

    @Test
    void pushesRecordedSystemMessageReshapedToPreExistingWireShape() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        SimpMessagingTemplate messagingTemplate = mock(SimpMessagingTemplate.class);
        String applicationId = "transcript-push-it-" + UUID.randomUUID();
        createTopics();
        kafkaStreams = startStreams(objectMapper, messagingTemplate, applicationId, Files.createTempDirectory("ks-state-1"));
        TranscriptReader reader = new TranscriptReader(kafkaStreams);

        UUID trialId = UUID.randomUUID();
        Map<String, Object> payload = new HashMap<>();
        payload.put("memberId", UUID.randomUUID().toString());

        try (KafkaProducer<UUID, String> producer = producer()) {
            SystemMessageRequested requested =
                    new SystemMessageRequested(trialId, SystemMessageType.MEMBER_JOINED, payload);
            producer.send(new ProducerRecord<>(
                    TranscriptTopology.INPUT_TOPIC, trialId, objectMapper.writeValueAsString(requested)));
        }

        await().atMost(Duration.ofSeconds(30))
                .ignoreExceptions()
                .untilAsserted(() -> assertThat(reader.readHistory(trialId)).hasSize(1));

        ArgumentCaptor<Object> pushed = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/trials/" + trialId), pushed.capture());
        SystemMessagePush pushedMessage = (SystemMessagePush) pushed.getValue();
        assertThat(pushedMessage.trialId()).isEqualTo(trialId);
        assertThat(pushedMessage.seq()).isEqualTo(1L);
        assertThat(pushedMessage.type()).isEqualTo(SystemMessageType.MEMBER_JOINED);
        assertThat(pushedMessage.createdAt()).isNotNull();

        // Plain close() leaves consumer-group membership intact (REMAIN_IN_GROUP) —
        // without LEAVE_GROUP, the broker treats this member as alive until
        // session.timeout.ms elapses, stalling the restart's rebalance until then
        // (same gotcha 002's own TranscriptRestartIT already documents).
        kafkaStreams.close(CloseOptions.groupMembershipOperation(CloseOptions.GroupMembershipOperation.LEAVE_GROUP)
                .withTimeout(Duration.ofSeconds(10)));
        kafkaStreams = startStreams(
                objectMapper, mock(SimpMessagingTemplate.class), applicationId, Files.createTempDirectory("ks-state-2"));
        TranscriptReader readerAfterRestart = new TranscriptReader(kafkaStreams);
        await().atMost(Duration.ofSeconds(30))
                .ignoreExceptions()
                .untilAsserted(() -> assertThat(readerAfterRestart.readHistory(trialId)).hasSize(1));
    }

    private KafkaStreams startStreams(
            ObjectMapper objectMapper,
            SimpMessagingTemplate messagingTemplate,
            String applicationId,
            java.nio.file.Path stateDir) {
        TranscriptTopology topologyBuilder = new TranscriptTopology(objectMapper, messagingTemplate);
        Map<String, Object> props = new HashMap<>();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, applicationId);
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(StreamsConfig.STATE_DIR_CONFIG, stateDir.toString());
        KafkaStreams streams = new KafkaStreams(topologyBuilder.build(), new StreamsConfig(props));
        streams.start();
        return streams;
    }

    private KafkaProducer<UUID, String> producer() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, UUIDSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        return new KafkaProducer<>(props);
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
