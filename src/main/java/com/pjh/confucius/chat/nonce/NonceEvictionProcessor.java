package com.pjh.confucius.chat.nonce;

import com.pjh.confucius.chat.nonce.dto.NonceEvictionRequested;
import com.pjh.confucius.chat.nonce.model.NonceKey;
import com.pjh.confucius.chat.transcript.topology.TranscriptProcessor;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.streams.KeyValue;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueIterator;
import org.apache.kafka.streams.state.KeyValueStore;
import tools.jackson.databind.ObjectMapper;

/**
 * Terminal node sharing nonceStore with TranscriptProcessor via
 * connectProcessorAndStateStores (003-unread-tracking research.md §10) — once a member's
 * readSeq has genuinely advanced past a stored nonce's seq, their
 * client's own send-timeout/resend logic for that nonce has already
 * resolved, so it's safe to evict.
 *
 * <p>The range scan is bounded to just this (trialId, memberId) using
 * NonceKey's fixed 32-byte trialId+memberId prefix, the same technique
 * TranscriptKey.rangeStart/rangeEnd already uses for messageStore.
 * Deletion happens after the iterator is closed — mutating a RocksDB
 * range iterator while it's still open is unsafe.
 */
@RequiredArgsConstructor
public class NonceEvictionProcessor implements Processor<UUID, String, Void, Void> {

    private final ObjectMapper objectMapper;

    private KeyValueStore<NonceKey, Long> nonceStore;

    @Override
    public void init(ProcessorContext<Void, Void> context) {
        this.nonceStore = context.getStateStore(TranscriptProcessor.NONCE_STORE_NAME);
    }

    @Override
    public void process(Record<UUID, String> record) {
        NonceEvictionRequested requested = objectMapper.readValue(record.value(), NonceEvictionRequested.class);
        UUID memberId = requested.memberId();
        NonceKey from = new NonceKey(requested.trialId(), memberId, "");
        NonceKey to = new NonceKey(
                requested.trialId(),
                new UUID(memberId.getMostSignificantBits(), memberId.getLeastSignificantBits() + 1),
                "");

        List<NonceKey> toDelete = new ArrayList<>();
        try (KeyValueIterator<NonceKey, Long> iterator = nonceStore.range(from, to)) {
            while (iterator.hasNext()) {
                KeyValue<NonceKey, Long> entry = iterator.next();
                if (entry.value <= requested.upToSeq()) {
                    toDelete.add(entry.key);
                }
            }
        }
        toDelete.forEach(nonceStore::delete);
    }
}
