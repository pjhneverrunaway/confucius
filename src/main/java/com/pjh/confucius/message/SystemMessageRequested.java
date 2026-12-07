package com.pjh.confucius.message;

import com.pjh.confucius.systemmessage.SystemMessage;
import java.util.Map;
import java.util.UUID;

/**
 * No nonce — server-generated, not subject to client resend, no dedup
 * needed (data-model.md; research.md §9).
 */
public record SystemMessageRequested(UUID trialId, SystemMessage.Type type, Map<String, Object> payload) {
}
