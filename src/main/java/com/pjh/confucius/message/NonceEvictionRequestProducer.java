package com.pjh.confucius.message;

import java.util.UUID;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Thin KafkaTemplate wrapper, deliberately NOT outboxed unlike
 * SystemMessageRequestProducer (003-unread-tracking research.md §12's self-healing
 * argument) — a lost publish here just means that member's nonce
 * entries linger a bit longer; the next flush that genuinely advances
 * readSeq further will cover the same range again.
 */
@Component
public class NonceEvictionRequestProducer {

    private final KafkaTemplate<UUID, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public NonceEvictionRequestProducer(KafkaTemplate<UUID, String> kafkaTemplate, ObjectMapper objectMapper) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    public void publish(UUID trialId, UUID memberId, long upToSeq) {
        NonceEvictionRequested requested = new NonceEvictionRequested(trialId, memberId, upToSeq);
        kafkaTemplate.send(
                TranscriptTopology.NONCE_EVICTION_TOPIC, trialId, objectMapper.writeValueAsString(requested));
    }
}
