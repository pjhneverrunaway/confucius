package com.pjh.confucius.chat.messaging.kafka.streams.processor.dto;

import com.pjh.confucius.chat.model.SystemMessageType;
import java.util.Map;
import java.util.UUID;

/**
 * No nonce — server-generated, not subject to client resend, no dedup
 * needed (data-model.md; 002-trial-message-store research.md §9).
 */
public record SystemMessageRequested(UUID trialId, SystemMessageType type, Map<String, Object> payload) {
}
