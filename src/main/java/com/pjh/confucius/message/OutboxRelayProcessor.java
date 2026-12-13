package com.pjh.confucius.message;

import java.util.UUID;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Hand-rolled equivalent of Debezium's Outbox Event Router SMT
 * (003-unread-tracking research.md §12) — deliberately not using the
 * built-in SMT, since Kafka Connect + Debezium are required
 * infrastructure either way, and doing the envelope-unwrapping
 * ourselves is more consistent with how this project already builds
 * everything else (TranscriptProcessor, NonceEvictionProcessor) and more
 * instructive than configuring someone else's transform.
 *
 * <p>Consumes Debezium's raw CDC envelope off {@code confucius.public.outbox_event}
 * ({@code {before, after, source, op, ts_ms}} — standard across all
 * Debezium connectors); the incoming key ({@code trial_id}, via
 * {@code debezium/outbox-connector.json}'s {@code message.key.columns} —
 * overriding Debezium's default of the outbox row's own {@code id}, so
 * same-trial events co-partition instead of scattering across the
 * topic's 6 partitions) is still irrelevant here and discarded, since
 * {@code trialId} is read from {@code after} instead and re-keying
 * happens on the outgoing {@code forward} below regardless. Debezium's
 * {@code after} object uses the
 * database's own column names (snake_case — {@code trial_id}, not the
 * Java entity's {@code trialId}), and represents the {@code payload}
 * JSONB column as a plain string already containing the exact
 * SystemMessageRequested JSON text {@link com.pjh.confucius.outbox.OutboxEvent}
 * was saved with — forwarded as-is, no re-serialization needed.
 *
 * <p>Only {@code op == "c"} (insert) is relayed — outbox rows are
 * insert-only by design, so anything else is unexpected and ignored
 * rather than relayed incorrectly.
 */
public class OutboxRelayProcessor implements Processor<String, String, UUID, String> {

    private final ObjectMapper objectMapper;

    private ProcessorContext<UUID, String> context;

    public OutboxRelayProcessor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void init(ProcessorContext<UUID, String> context) {
        this.context = context;
    }

    @Override
    public void process(Record<String, String> record) {
        if (record.value() == null) {
            return;
        }
        JsonNode envelope = objectMapper.readTree(record.value());
        JsonNode op = envelope.get("op");
        if (op == null || !"c".equals(op.asString())) {
            return;
        }
        JsonNode after = envelope.get("after");
        if (after == null) {
            return;
        }
        UUID trialId = UUID.fromString(after.get("trial_id").asString());
        String payload = after.get("payload").asString();
        context.forward(new Record<>(trialId, payload, record.timestamp()));
    }
}
