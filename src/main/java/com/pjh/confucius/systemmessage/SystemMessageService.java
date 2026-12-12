package com.pjh.confucius.systemmessage;

import com.pjh.confucius.message.SystemMessageRequestProducer;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes an outbox row (via SystemMessageRequestProducer) instead of
 * producing to Kafka or writing to Postgres directly
 * (003-unread-tracking research.md §9, §12) — a Debezium CDC connector
 * relays it to the shared transcript store asynchronously; seq
 * assignment, storage, and the real-time push all happen inside
 * TranscriptProcessor once it arrives there.
 *
 * <p>Propagation.MANDATORY: this method's whole correctness guarantee
 * depends on running inside the caller's own @Transactional business
 * method, so the outbox write commits atomically with whatever change
 * triggered it (e.g. TrialService.join()'s TrialMember insert). Calling
 * this with no active transaction would silently reintroduce the exact
 * dual-write bug this design fixes — failing loudly here instead.
 */
@Service
public class SystemMessageService {

    private final SystemMessageRequestProducer producer;

    public SystemMessageService(SystemMessageRequestProducer producer) {
        this.producer = producer;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(UUID trialId, SystemMessageType type, Map<String, Object> payload) {
        producer.publish(trialId, type, payload);
    }
}
