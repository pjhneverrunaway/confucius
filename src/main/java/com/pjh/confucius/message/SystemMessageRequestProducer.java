package com.pjh.confucius.message;

import com.pjh.confucius.outbox.OutboxEvent;
import com.pjh.confucius.outbox.OutboxEventRepository;
import com.pjh.confucius.systemmessage.SystemMessageType;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes an outbox row instead of producing to Kafka directly
 * (003-unread-tracking research.md §12) — this method is always called
 * from inside the SAME @Transactional business method as the triggering
 * change (e.g. TrialService.join()), so the DB change and the eventual
 * Kafka event can never diverge: a direct Kafka produce here would be a
 * dual-write (two systems, no shared commit), which is exactly the bug
 * this class originally had. A Debezium CDC connector relays new rows
 * to transcript-entries-requested asynchronously, entirely outside this
 * transaction.
 */
@Component
public class SystemMessageRequestProducer {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public SystemMessageRequestProducer(OutboxEventRepository outboxEventRepository, ObjectMapper objectMapper) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    public void publish(UUID trialId, SystemMessageType type, Map<String, Object> payload) {
        SystemMessageRequested requested = new SystemMessageRequested(trialId, type, payload);
        String json = objectMapper.writeValueAsString(requested);
        outboxEventRepository.save(new OutboxEvent(trialId, json));
    }
}
