package com.pjh.confucius.systemmessage;

import com.pjh.confucius.message.SystemMessageRequestProducer;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Produces to the shared transcript store instead of writing to Postgres
 * directly (003-unread-tracking research.md §9) — seq assignment,
 * storage, and the real-time push all now happen inside
 * TranscriptProcessor once this reaches Kafka, not here.
 */
@Service
public class SystemMessageService {

    private final SystemMessageRequestProducer producer;

    public SystemMessageService(SystemMessageRequestProducer producer) {
        this.producer = producer;
    }

    public void append(UUID trialId, SystemMessageType type, Map<String, Object> payload) {
        producer.publish(trialId, type, payload);
    }
}
