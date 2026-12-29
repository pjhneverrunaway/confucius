package com.pjh.confucius.chat.readstate;

import com.pjh.confucius.chat.readstate.model.ReadSeqKey;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * In-memory layer this feature caches read-acknowledgments in before
 * flushing to TrialMember.read_seq (data-model.md ReadSeqCache). Losing
 * this entirely (process crash before a flush) is an accepted, bounded
 * staleness window, not a correctness failure (003-unread-tracking research.md §5).
 */
@Component
public class ReadSeqCache {

    private final ConcurrentHashMap<ReadSeqKey, Long> cache = new ConcurrentHashMap<>();

    /** Keeps the max across repeated calls for the same key. */
    public void recordRead(UUID trialId, UUID memberId, long seq) {
        cache.merge(new ReadSeqKey(trialId, memberId), seq, Math::max);
    }

    public Long get(UUID trialId, UUID memberId) {
        return cache.get(new ReadSeqKey(trialId, memberId));
    }

    /** Snapshot for ReadSeqFlushScheduler's periodic flush — not cleared here, the flush itself is idempotent. */
    public Map<ReadSeqKey, Long> snapshot() {
        return Map.copyOf(cache);
    }
}
