package com.pjh.confucius.chat.transcript.model;

import java.nio.ByteBuffer;
import java.util.UUID;
import org.apache.kafka.common.serialization.Serde;
import org.apache.kafka.common.serialization.Serdes;

/**
 * Fixed-width binary composite key (16 bytes trialId + 8 bytes big-endian
 * seq), not a string concatenation — makes RocksDB's byte-lexicographic
 * order match numeric seq order, so a range scan between
 * rangeStart(trialId) and rangeEnd(trialId) gives ordered per-trial reads
 * (data-model.md TranscriptKey; 002-trial-message-store research.md §2).
 */
public record TranscriptKey(UUID trialId, long seq) {

    private static final int KEY_SIZE_BYTES = 24;

    public byte[] toBytes() {
        return ByteBuffer.allocate(KEY_SIZE_BYTES)
                .putLong(trialId.getMostSignificantBits())
                .putLong(trialId.getLeastSignificantBits())
                .putLong(seq)
                .array();
    }

    public static TranscriptKey fromBytes(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        UUID trialId = new UUID(buffer.getLong(), buffer.getLong());
        return new TranscriptKey(trialId, buffer.getLong());
    }

    public static TranscriptKey rangeStart(UUID trialId) {
        return new TranscriptKey(trialId, 0L);
    }

    public static TranscriptKey rangeEnd(UUID trialId) {
        return new TranscriptKey(trialId, Long.MAX_VALUE);
    }

    public static Serde<TranscriptKey> serde() {
        return Serdes.serdeFrom(
                (topic, key) -> key.toBytes(),
                (topic, bytes) -> TranscriptKey.fromBytes(bytes));
    }
}
