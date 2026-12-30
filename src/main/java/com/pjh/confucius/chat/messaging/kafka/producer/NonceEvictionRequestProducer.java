package com.pjh.confucius.chat.messaging.kafka.producer;

import com.pjh.confucius.chat.messaging.kafka.streams.processor.dto.NonceEvictionRequested;
import com.pjh.confucius.chat.messaging.kafka.streams.config.TranscriptTopology;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Thin KafkaTemplate wrapper, deliberately NOT outboxed unlike
 * SystemMessageService (003-unread-tracking research.md §12's self-healing
 * argument) — a lost publish here just means that member's nonce
 * entries linger a bit longer; the next flush that genuinely advances
 * readSeq further will cover the same range again.
 */
@Component
@RequiredArgsConstructor
public class NonceEvictionRequestProducer {

    private final KafkaTemplate<UUID, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public void publish(UUID trialId, UUID memberId, long upToSeq) {
        NonceEvictionRequested requested = new NonceEvictionRequested(trialId, memberId, upToSeq);
        kafkaTemplate.send(
                TranscriptTopology.NONCE_EVICTION_TOPIC, trialId, objectMapper.writeValueAsString(requested));
    }
}
