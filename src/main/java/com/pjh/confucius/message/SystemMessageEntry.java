package com.pjh.confucius.message;

import com.pjh.confucius.systemmessage.SystemMessageType;
import java.time.Instant;
import java.util.UUID;

/**
 * type/payload are the same shape as 001-trial-lifecycle's old
 * SystemMessage entity's type/.payload (data-model.md) — payload stays a
 * serialized JSON string, matching that entity's former column shape.
 */
public record SystemMessageEntry(UUID trialId, long seq, SystemMessageType type, String payload, Instant recordedAt)
        implements TranscriptEntry {
}
