package com.pjh.confucius.chat.transcript.topology;

import com.pjh.confucius.chat.transcript.model.TranscriptEntry;
import com.pjh.confucius.chat.transcript.model.TranscriptKey;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.streams.state.KeyValueIterator;
import org.apache.kafka.streams.state.KeyValueStore;

/**
 * Not durable, not changelog-backed, never needs to be (data-model.md
 * SeqCache) — any loss is repaired by one seekForPrev-style read against
 * messageStore on the next access for that trialId (002-trial-message-store research.md §3).
 * Plain HashMap, not ConcurrentHashMap: a Kafka Streams task processes
 * one partition single-threaded, so plain read-then-write is already
 * race-free.
 */
public final class SeqCache {

    private final Map<UUID, Long> currentMaxSeq = new HashMap<>();

    public long nextSeq(UUID trialId, KeyValueStore<TranscriptKey, TranscriptEntry> messageStore) {
        long lastSeq = currentMaxSeq.computeIfAbsent(trialId, id -> lastStoredSeq(id, messageStore));
        long assigned = lastSeq + 1;
        currentMaxSeq.put(trialId, assigned);
        return assigned;
    }

    private long lastStoredSeq(UUID trialId, KeyValueStore<TranscriptKey, TranscriptEntry> messageStore) {
        try (KeyValueIterator<TranscriptKey, TranscriptEntry> iterator =
                messageStore.reverseRange(TranscriptKey.rangeStart(trialId), TranscriptKey.rangeEnd(trialId))) {
            return iterator.hasNext() ? iterator.next().key.seq() : 0L;
        }
    }
}
