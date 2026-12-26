package com.pjh.confucius.readstate;

import com.pjh.confucius.message.NonceEvictionRequestProducer;
import com.pjh.confucius.trial.domain.trialmember.TrialMemberRepository;
import java.util.Map;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodic flush of ReadSeqCache -> TrialMember.read_seq
 * (003-unread-tracking research.md §5) — 15s is a deliberately round "clearly not per-scroll, clearly
 * not minutes" choice, not derived from a measured requirement.
 */
@Component
public class ReadSeqFlushScheduler {

    private final ReadSeqCache readSeqCache;
    private final TrialMemberRepository trialMemberRepository;
    private final NonceEvictionRequestProducer nonceEvictionRequestProducer;

    public ReadSeqFlushScheduler(
            ReadSeqCache readSeqCache,
            TrialMemberRepository trialMemberRepository,
            NonceEvictionRequestProducer nonceEvictionRequestProducer) {
        this.readSeqCache = readSeqCache;
        this.trialMemberRepository = trialMemberRepository;
        this.nonceEvictionRequestProducer = nonceEvictionRequestProducer;
    }

    @Scheduled(fixedRate = 15000)
    public void flush() {
        for (Map.Entry<ReadSeqKey, Long> entry : readSeqCache.snapshot().entrySet()) {
            flushOne(entry.getKey(), entry.getValue());
        }
    }

    /**
     * Shared with TrialDisconnectListener's defensive single-entry flush
     * — same idempotent GREATEST-based update, same conditional
     * nonce-eviction trigger (003-unread-tracking research.md §10).
     */
    void flushOne(ReadSeqKey key, long seq) {
        int rowsAffected = trialMemberRepository.advanceReadSeqIfGreater(key.trialId(), key.memberId(), seq);
        if (rowsAffected > 0) {
            nonceEvictionRequestProducer.publish(key.trialId(), key.memberId(), seq);
        }
    }
}
