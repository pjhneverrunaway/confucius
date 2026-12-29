package com.pjh.confucius.chat.transcript.model;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.common.serialization.Serde;
import org.apache.kafka.common.serialization.Serdes;
import tools.jackson.databind.ObjectMapper;

/**
 * The stored record at a TranscriptKey — a sealed interface with two
 * independently-shaped records, not one generic envelope, since a system
 * message and a chat message genuinely differ (data-model.md
 * TranscriptEntry). "Transcript" reuses 001-trial-lifecycle's existing
 * term rather than introducing new generic "event" vocabulary.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "entryType")
@JsonSubTypes({
    @JsonSubTypes.Type(value = SystemMessageEntry.class, name = "SYSTEM_MESSAGE"),
    @JsonSubTypes.Type(value = ChatMessageEntry.class, name = "CHAT_MESSAGE")
})
public sealed interface TranscriptEntry permits SystemMessageEntry, ChatMessageEntry {

    UUID trialId();

    long seq();

    Instant recordedAt();

    static Serde<TranscriptEntry> serde(ObjectMapper objectMapper) {
        return Serdes.serdeFrom(
                (topic, entry) -> entry == null ? null : objectMapper.writeValueAsBytes(entry),
                (topic, bytes) -> bytes == null ? null : objectMapper.readValue(bytes, TranscriptEntry.class));
    }
}
