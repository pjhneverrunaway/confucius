package com.pjh.confucius.message;

import com.pjh.confucius.systemmessage.SystemMessage;
import java.time.Instant;
import java.util.UUID;

/**
 * type/payload are the same shape as 001-trial-lifecycle's
 * SystemMessage.type/.payload (data-model.md) — payload stays a
 * serialized JSON string, matching SystemMessage's own column shape.
 */
public record SystemMessageEntry(UUID trialId, long seq, SystemMessage.Type type, String payload, Instant recordedAt)
        implements TranscriptEntry {
}
