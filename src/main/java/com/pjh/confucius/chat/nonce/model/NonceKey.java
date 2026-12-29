package com.pjh.confucius.chat.nonce.model;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.kafka.common.serialization.Serde;
import org.apache.kafka.common.serialization.Serdes;

/**
 * memberId scopes the nonce to one member — two different members in the
 * same trial may independently reuse the same nonce value without
 * collision (data-model.md NonceKey). No ordering requirement on this
 * store (unlike TranscriptKey), so trialId/memberId's fixed 16-byte width
 * followed by the variable-length nonce bytes is unambiguous for exact
 * get/put lookups without needing a length prefix.
 */
public record NonceKey(UUID trialId, UUID memberId, String nonce) {

    private static final int FIXED_PREFIX_BYTES = 32;

    public byte[] toBytes() {
        byte[] nonceBytes = nonce.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(FIXED_PREFIX_BYTES + nonceBytes.length)
                .putLong(trialId.getMostSignificantBits())
                .putLong(trialId.getLeastSignificantBits())
                .putLong(memberId.getMostSignificantBits())
                .putLong(memberId.getLeastSignificantBits())
                .put(nonceBytes)
                .array();
    }

    public static NonceKey fromBytes(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        UUID trialId = new UUID(buffer.getLong(), buffer.getLong());
        UUID memberId = new UUID(buffer.getLong(), buffer.getLong());
        byte[] nonceBytes = new byte[bytes.length - FIXED_PREFIX_BYTES];
        buffer.get(nonceBytes);
        return new NonceKey(trialId, memberId, new String(nonceBytes, StandardCharsets.UTF_8));
    }

    public static Serde<NonceKey> serde() {
        return Serdes.serdeFrom(
                (topic, key) -> key.toBytes(),
                (topic, bytes) -> NonceKey.fromBytes(bytes));
    }
}
