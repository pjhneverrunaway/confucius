package com.pjh.confucius.chat.service;

import com.pjh.confucius.chat.model.TranscriptEntry;
import com.pjh.confucius.chat.model.TranscriptKey;
import com.pjh.confucius.chat.messaging.kafka.streams.processor.TranscriptProcessor;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.pjh.confucius.chat.service.exception.StoreRestoringException;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StoreQueryParameters;
import org.apache.kafka.streams.errors.InvalidStateStoreException;
import org.apache.kafka.streams.state.KeyValueIterator;
import org.apache.kafka.streams.state.QueryableStoreTypes;
import org.apache.kafka.streams.state.ReadOnlyKeyValueStore;
import org.springframework.stereotype.Component;

/**
 * Read-side: ordered history for a trialId via Interactive Query against
 * the local messageStore — no network round-trip to the relational
 * datastore (contracts/message-store-api.md "Read"; 002-trial-message-store FR-003).
 */
@Component
@RequiredArgsConstructor
public class TranscriptReader {

    private final KafkaStreams kafkaStreams;

    public List<TranscriptEntry> readHistory(UUID trialId) {
        if (kafkaStreams.state() != KafkaStreams.State.RUNNING) {
            throw new StoreRestoringException(
                    "messageStore is still restoring (KafkaStreams state=" + kafkaStreams.state() + ")");
        }
        ReadOnlyKeyValueStore<TranscriptKey, TranscriptEntry> messageStore;
        try {
            messageStore = kafkaStreams.store(StoreQueryParameters.fromNameAndType(
                    TranscriptProcessor.MESSAGE_STORE_NAME, QueryableStoreTypes.keyValueStore()));
        } catch (InvalidStateStoreException e) {
            throw new StoreRestoringException("messageStore is not yet queryable", e);
        }
        List<TranscriptEntry> history = new ArrayList<>();
        try (KeyValueIterator<TranscriptKey, TranscriptEntry> iterator =
                messageStore.range(TranscriptKey.rangeStart(trialId), TranscriptKey.rangeEnd(trialId))) {
            while (iterator.hasNext()) {
                history.add(iterator.next().value);
            }
        }
        return history;
    }
}
