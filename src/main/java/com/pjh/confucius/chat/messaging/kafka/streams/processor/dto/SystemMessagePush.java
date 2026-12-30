package com.pjh.confucius.chat.messaging.kafka.streams.processor.dto;

import com.pjh.confucius.chat.model.SystemMessageType;
import java.time.Instant;
import java.util.UUID;

/**
 * Pre-002 wire shape, preserved so existing subscribers see no change
 * (003-unread-tracking research.md §3). Pushed by TranscriptProcessor
 * directly over SimpMessagingTemplate — asserted on directly by tests in
 * that package (e.g. TranscriptProcessorPushIT).
 */
public record SystemMessagePush(UUID trialId, long seq, SystemMessageType type, String payload, Instant createdAt) {
}
