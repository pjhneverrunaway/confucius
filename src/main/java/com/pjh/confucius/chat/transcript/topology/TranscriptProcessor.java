package com.pjh.confucius.chat.transcript.topology;

import com.pjh.confucius.chat.nonce.model.NonceKey;
import com.pjh.confucius.chat.transcript.dto.ChatMessageRequested;
import com.pjh.confucius.chat.transcript.dto.SystemMessageRequested;
import com.pjh.confucius.chat.transcript.model.ChatMessageEntry;
import com.pjh.confucius.chat.transcript.model.SystemMessageEntry;
import com.pjh.confucius.chat.transcript.model.SystemMessageType;
import com.pjh.confucius.chat.transcript.model.TranscriptEntry;
import com.pjh.confucius.chat.transcript.model.TranscriptKey;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Processor API, not DSL (002-trial-message-store research.md §1): the dedup lookup, cache-aside
 * seq assignment, conditional store write, and self-healing repair all
 * need direct, imperative access to two named state stores within one
 * record's processing.
 */
@RequiredArgsConstructor
public class TranscriptProcessor implements Processor<UUID, String, UUID, TranscriptEntry> {

    private static final Logger log = LoggerFactory.getLogger(TranscriptProcessor.class);

    public static final String MESSAGE_STORE_NAME = "messageStore";
    public static final String NONCE_STORE_NAME = "nonceStore";

    /**
     * Pre-002 wire shape, preserved so existing subscribers see no change
     * (003-unread-tracking research.md §3). Package-private, not private
     * — asserted on directly by tests in this package (e.g.
     * TranscriptProcessorPushIT).
     */
    record SystemMessagePush(UUID trialId, long seq, SystemMessageType type, String payload, Instant createdAt) {
    }

    record ChatMessagePush(UUID trialId, long seq, UUID memberId, String content, Instant createdAt) {
    }

    private final ObjectMapper objectMapper;
    private final SimpMessagingTemplate messagingTemplate;
    private final SeqCache seqCache = new SeqCache();

    private ProcessorContext<UUID, TranscriptEntry> context;
    private KeyValueStore<TranscriptKey, TranscriptEntry> messageStore;
    private KeyValueStore<NonceKey, Long> nonceStore;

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
        pushSafely(trialId,
                new SystemMessagePush(entry.trialId(), entry.seq(), entry.type(), entry.payload(), entry.recordedAt()));
        context.forward(record.withValue((TranscriptEntry) entry));
    }

    /**
     * Three-way nonce branch (002-trial-message-store research.md §4): (1) nonce absent — fresh
     * write, assigns a new seq and marks the nonce seen; (2) nonce present
     * and messageStore already has an entry at that seq — pure delivery
     * retry, forward the existing entry, write nothing new; (3) nonce
     * present but messageStore has no entry at that seq (nonce-seen,
     * message-missing partial-failure state) — repair by writing at the
     * already-assigned seq, consuming no new seq. No exception from a
     * store write below is ever caught and swallowed — that would break
     * Kafka Streams' default LogAndFailProcessingExceptionHandler
     * behavior the repair logic's safety story depends on
     * (002-trial-message-store research.md §6; 002-trial-message-store FR-008).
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
            pushSafely(trialId,
                    new ChatMessagePush(entry.trialId(), entry.seq(), entry.memberId(), entry.content(), entry.recordedAt()));
            context.forward(record.withValue((TranscriptEntry) entry));
            return;
        }

        TranscriptKey existingKey = new TranscriptKey(trialId, existingSeq);
        TranscriptEntry existingEntry = messageStore.get(existingKey);
        if (existingEntry != null) {
            ChatMessageEntry existingChatEntry = (ChatMessageEntry) existingEntry;
            pushSafely(trialId, new ChatMessagePush(
                    existingChatEntry.trialId(),
                    existingChatEntry.seq(),
                    existingChatEntry.memberId(),
                    existingChatEntry.content(),
                    existingChatEntry.recordedAt()));
            context.forward(record.withValue(existingEntry));
            return;
        }

        ChatMessageEntry repaired = new ChatMessageEntry(
                trialId, existingSeq, requested.memberId(), requested.content(), Instant.now());
        messageStore.put(existingKey, repaired);
        pushSafely(trialId, new ChatMessagePush(
                repaired.trialId(), repaired.seq(), repaired.memberId(), repaired.content(), repaired.recordedAt()));
        context.forward(record.withValue((TranscriptEntry) repaired));
    }

    /**
     * Same-server locality means this is a local, same-JVM method call to
     * an already-open session — no second Kafka hop, no external system
     * (003-unread-tracking research.md §1). Any failure is caught and
     * logged here, never propagated: it must never reach Kafka Streams'
     * LogAndFailProcessingExceptionHandler, since a WebSocket hiccup has
     * nothing to do with the durability guarantee that handler protects
     * (003-unread-tracking research.md §2).
     */
    private void pushSafely(UUID trialId, Object pushPayload) {
        try {
            messagingTemplate.convertAndSend("/topic/trials/" + trialId, pushPayload);
        } catch (RuntimeException e) {
            log.warn("Failed to push transcript entry to /topic/trials/{} - will be seen as unread instead", trialId, e);
        }
    }
}
