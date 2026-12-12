package com.pjh.confucius.message;

import com.pjh.confucius.systemmessage.SystemMessageType;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Replaces SystemMessageService's old direct-Postgres write
 * (003-unread-tracking research.md §9) — publishes to the same input
 * topic TranscriptProcessor already consumes, so a system message is
 * recorded through the shared transcript store, not a relational table.
 */
@Component
public class SystemMessageRequestProducer {

    private final KafkaTemplate<UUID, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public SystemMessageRequestProducer(KafkaTemplate<UUID, String> kafkaTemplate, ObjectMapper objectMapper) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    public void publish(UUID trialId, SystemMessageType type, Map<String, Object> payload) {
        SystemMessageRequested requested = new SystemMessageRequested(trialId, type, payload);
        String json = objectMapper.writeValueAsString(requested);
        kafkaTemplate.send(new ProducerRecord<>(TranscriptTopology.INPUT_TOPIC, trialId, json));
    }
}
