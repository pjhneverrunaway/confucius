package com.pjh.confucius.message;

import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueStore;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Processor API, not DSL (research.md §1): the dedup lookup, cache-aside
 * seq assignment, conditional store write, and self-healing repair all
 * need direct, imperative access to two named state stores within one
 * record's processing.
 */
public class TranscriptProcessor implements Processor<UUID, String, UUID, TranscriptEntry> {

    public static final String MESSAGE_STORE_NAME = "messageStore";
    public static final String NONCE_STORE_NAME = "nonceStore";

    private final ObjectMapper objectMapper;
    private final SeqCache seqCache = new SeqCache();

    private ProcessorContext<UUID, TranscriptEntry> context;
    private KeyValueStore<TranscriptKey, TranscriptEntry> messageStore;
    private KeyValueStore<NonceKey, Long> nonceStore;

    public TranscriptProcessor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void init(ProcessorContext<UUID, TranscriptEntry> context) {
        this.context = context;
        this.messageStore = context.getStateStore(MESSAGE_STORE_NAME);
        this.nonceStore = context.getStateStore(NONCE_STORE_NAME);
    }

    @Override
    public void process(Record<UUID, String> record) {
        UUID trialId = record.key();
        JsonNode node = objectMapper.readTree(record.value());
        if (node.has("nonce")) {
            processChatMessageRequested(trialId, record, objectMapper.treeToValue(node, ChatMessageRequested.class));
        } else {
            processSystemMessageRequested(
                    trialId, record, objectMapper.treeToValue(node, SystemMessageRequested.class));
        }
    }

    private void processSystemMessageRequested(
            UUID trialId, Record<UUID, String> record, SystemMessageRequested requested) {
        long seq = seqCache.nextSeq(trialId, messageStore);
        SystemMessageEntry entry = new SystemMessageEntry(
                trialId, seq, requested.type(), objectMapper.writeValueAsString(requested.payload()), Instant.now());
        messageStore.put(new TranscriptKey(trialId, seq), entry);
        context.forward(record.withValue((TranscriptEntry) entry));
    }

    /**
     * Three-way nonce branch (research.md §4): (1) nonce absent — fresh
     * write, assigns a new seq and marks the nonce seen; (2) nonce present
     * and messageStore already has an entry at that seq — pure delivery
     * retry, forward the existing entry, write nothing new; (3) nonce
     * present but messageStore has no entry at that seq (nonce-seen,
     * message-missing partial-failure state) — repair by writing at the
     * already-assigned seq, consuming no new seq. No exception from a
     * store write below is ever caught and swallowed — that would break
     * Kafka Streams' default LogAndFailProcessingExceptionHandler
     * behavior the repair logic's safety story depends on (research.md
     * §6; FR-008).
     */
    private void processChatMessageRequested(
            UUID trialId, Record<UUID, String> record, ChatMessageRequested requested) {
        NonceKey nonceKey = new NonceKey(trialId, requested.memberId(), requested.nonce());
        Long existingSeq = nonceStore.get(nonceKey);

        if (existingSeq == null) {
            long seq = seqCache.nextSeq(trialId, messageStore);
            ChatMessageEntry entry =
                    new ChatMessageEntry(trialId, seq, requested.memberId(), requested.content(), Instant.now());
            messageStore.put(new TranscriptKey(trialId, seq), entry);
            nonceStore.put(nonceKey, seq);
            context.forward(record.withValue((TranscriptEntry) entry));
            return;
        }

        TranscriptKey existingKey = new TranscriptKey(trialId, existingSeq);
        TranscriptEntry existingEntry = messageStore.get(existingKey);
        if (existingEntry != null) {
            context.forward(record.withValue(existingEntry));
            return;
        }

        ChatMessageEntry repaired = new ChatMessageEntry(
                trialId, existingSeq, requested.memberId(), requested.content(), Instant.now());
        messageStore.put(existingKey, repaired);
        context.forward(record.withValue((TranscriptEntry) repaired));
    }
}
