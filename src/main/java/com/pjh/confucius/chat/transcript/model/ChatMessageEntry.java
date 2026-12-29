package com.pjh.confucius.chat.transcript.model;

import java.time.Instant;
import java.util.UUID;

public record ChatMessageEntry(UUID trialId, long seq, UUID memberId, String content, Instant recordedAt)
        implements TranscriptEntry {
}
