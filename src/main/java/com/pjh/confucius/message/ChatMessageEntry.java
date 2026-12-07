package com.pjh.confucius.message;

import java.time.Instant;
import java.util.UUID;

public record ChatMessageEntry(UUID trialId, long seq, UUID memberId, String content, Instant recordedAt)
        implements TranscriptEntry {
}
