package com.pjh.confucius.chat.messaging.kafka.streams.processor.dto;

import java.util.UUID;

/**
 * Produced to nonce-eviction-requested whenever a flush genuinely
 * advances a member's persisted readSeq (data-model.md nonceStore
 * lifecycle change; 003-unread-tracking research.md §10).
 */
public record NonceEvictionRequested(UUID trialId, UUID memberId, long upToSeq) {
}
