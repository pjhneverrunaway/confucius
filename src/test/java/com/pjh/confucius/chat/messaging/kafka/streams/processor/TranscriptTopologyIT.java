package com.pjh.confucius.chat.messaging.kafka.streams.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

import com.pjh.confucius.chat.messaging.kafka.streams.config.TranscriptTopology;
import com.pjh.confucius.chat.model.ChatMessageEntry;
import com.pjh.confucius.chat.model.SystemMessageEntry;
import com.pjh.confucius.chat.model.SystemMessageType;
import com.pjh.confucius.chat.model.TranscriptEntry;
import com.pjh.confucius.chat.service.TranscriptReader;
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
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StreamsConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * Real-broker test of US1's ordering/interleaving guarantee (spec.md US1
 * Acceptance Scenarios 1-2): several interleaved system-message and
 * chat-message requests for the same trial stay in exact send order and
 * nothing is missing, read back via TranscriptReader with no Postgres
 * involved (002-trial-message-store research.md §7's Testcontainers-Kafka layer).
 */
@Testcontainers
class TranscriptTopologyIT {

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
    void interleavedRequestsForSameTrialStayInSendOrder() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        kafkaStreams = startStreams(objectMapper, "transcript-topology-it-" + UUID.randomUUID());
        TranscriptReader reader = new TranscriptReader(kafkaStreams);

        UUID trialId = UUID.randomUUID();
        UUID memberA = UUID.randomUUID();
        UUID memberB = UUID.randomUUID();

        try (KafkaProducer<UUID, String> producer = producer()) {
            send(producer, trialId, "{\"trialId\":\"" + trialId + "\",\"type\":\"MEMBER_JOINED\",\"payload\":{}}");
            send(
                    producer,
                    trialId,
                    "{\"trialId\":\"" + trialId + "\",\"memberId\":\"" + memberA
                            + "\",\"content\":\"hi from A\",\"nonce\":\"a-1\"}");
            send(
                    producer,
                    trialId,
                    "{\"trialId\":\"" + trialId + "\",\"memberId\":\"" + memberB
                            + "\",\"content\":\"hi from B\",\"nonce\":\"b-1\"}");
            send(producer, trialId, "{\"trialId\":\"" + trialId + "\",\"type\":\"MEMBER_READY\",\"payload\":{}}");
            send(
                    producer,
                    trialId,
                    "{\"trialId\":\"" + trialId + "\",\"memberId\":\"" + memberA
                            + "\",\"content\":\"second from A\",\"nonce\":\"a-2\"}");
        }

        await().atMost(Duration.ofSeconds(30))
                .ignoreExceptions()
                .untilAsserted(() -> assertThat(reader.readHistory(trialId)).hasSize(5));

        List<TranscriptEntry> history = reader.readHistory(trialId);
        assertThat(history.stream().map(TranscriptEntry::seq).toList()).containsExactly(1L, 2L, 3L, 4L, 5L);
        assertThat(((SystemMessageEntry) history.get(0)).type()).isEqualTo(
                SystemMessageType.MEMBER_JOINED);
        assertThat(((ChatMessageEntry) history.get(1)).content()).isEqualTo("hi from A");
        assertThat(((ChatMessageEntry) history.get(2)).content()).isEqualTo("hi from B");
        assertThat(((SystemMessageEntry) history.get(3)).type()).isEqualTo(
                SystemMessageType.MEMBER_READY);
        assertThat(((ChatMessageEntry) history.get(4)).content()).isEqualTo("second from A");
    }

    private KafkaStreams startStreams(ObjectMapper objectMapper, String applicationId) throws Exception {
        createTopics();
        TranscriptTopology topologyBuilder = new TranscriptTopology(objectMapper, mock(SimpMessagingTemplate.class));
        Map<String, Object> props = new HashMap<>();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, applicationId);
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        KafkaStreams streams = new KafkaStreams(topologyBuilder.build(), new StreamsConfig(props));
        streams.start();
        return streams;
    }

    /**
     * Kafka Streams' internal consumer explicitly disables consumer-side
     * auto-topic-creation (to avoid silently mis-provisioning partition
     * counts) — INPUT_TOPIC/OUTPUT_TOPIC only ever "worked" here via this
     * test's own producer (and the sink) triggering producer-side
     * auto-create; OUTBOX_CDC_TOPIC/NONCE_EVICTION_TOPIC are pure source
     * topics nothing here ever produces to, so they need to be created
     * explicitly, matching KafkaStreamsConfig's production NewTopic beans.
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
}
