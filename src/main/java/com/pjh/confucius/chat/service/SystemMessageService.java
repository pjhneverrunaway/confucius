package com.pjh.confucius.chat.service;

import com.pjh.confucius.chat.messaging.kafka.streams.processor.dto.SystemMessageRequested;
import com.pjh.confucius.chat.model.SystemMessageType;
import com.pjh.confucius.outbox.OutboxEvent;
import com.pjh.confucius.outbox.OutboxEventRepository;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes an outbox row instead of producing to Kafka or writing to
 * Postgres directly (003-unread-tracking research.md §9, §12) — a
 * Debezium CDC connector relays it to the shared transcript store
 * asynchronously; seq assignment, storage, and the real-time push all
 * happen inside TranscriptProcessor once it arrives there.
 *
 * <p>Propagation.MANDATORY: this method's whole correctness guarantee
 * depends on running inside the caller's own @Transactional business
 * method, so the outbox write commits atomically with whatever change
 * triggered it (e.g. TrialService.join()'s TrialMember insert). Calling
 * this with no active transaction would silently reintroduce the exact
 * dual-write bug this design fixes — failing loudly here instead.
 */
@Service
@RequiredArgsConstructor
public class SystemMessageService {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(UUID trialId, SystemMessageType type, Map<String, Object> payload) {
        SystemMessageRequested requested = new SystemMessageRequested(trialId, type, payload);
        String json = objectMapper.writeValueAsString(requested);
        outboxEventRepository.save(new OutboxEvent(trialId, json));
    }
}
