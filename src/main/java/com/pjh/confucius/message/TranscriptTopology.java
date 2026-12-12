package com.pjh.confucius.message;

import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.Topology;
import org.apache.kafka.streams.state.KeyValueStore;
import org.apache.kafka.streams.state.StoreBuilder;
import org.apache.kafka.streams.state.Stores;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Builds the raw Processor-API Topology (research.md §1): wires the input
 * topic to TranscriptProcessor, registers messageStore/nonceStore as
 * persistent, changelog-backed KeyValueStores connected to it, and
 * forwards recorded entries to the output topic.
 * platform/kafka/KafkaStreamsConfig only turns the resulting Topology
 * into a running KafkaStreams instance — which stores/processors/topics
 * exist is decided here, not there (plan.md Project Structure).
 */
@Component
public class TranscriptTopology {

    public static final String INPUT_TOPIC = "transcript-entries-requested";
    public static final String OUTPUT_TOPIC = "transcript-entries-recorded";

    /** Debezium's default topic naming: {@code <topic.prefix>.<schema>.<table>} (research.md §12). */
    public static final String OUTBOX_CDC_TOPIC = "confucius.public.outbox_event";

    private static final String SOURCE_NODE = "transcript-source";
    private static final String PROCESSOR_NODE = "transcript-processor";
    private static final String SINK_NODE = "transcript-sink";

    private static final String OUTBOX_SOURCE_NODE = "outbox-cdc-source";
    private static final String OUTBOX_RELAY_NODE = "outbox-relay-processor";
    private static final String OUTBOX_SINK_NODE = "outbox-relay-sink";

    private final ObjectMapper objectMapper;
    private final SimpMessagingTemplate messagingTemplate;

    public TranscriptTopology(ObjectMapper objectMapper, SimpMessagingTemplate messagingTemplate) {
        this.objectMapper = objectMapper;
        this.messagingTemplate = messagingTemplate;
    }

    public Topology build() {
        StoreBuilder<KeyValueStore<TranscriptKey, TranscriptEntry>> messageStoreBuilder = Stores.keyValueStoreBuilder(
                Stores.persistentKeyValueStore(TranscriptProcessor.MESSAGE_STORE_NAME),
                TranscriptKey.serde(),
                TranscriptEntry.serde(objectMapper));

        StoreBuilder<KeyValueStore<NonceKey, Long>> nonceStoreBuilder = Stores.keyValueStoreBuilder(
                Stores.persistentKeyValueStore(TranscriptProcessor.NONCE_STORE_NAME),
                NonceKey.serde(),
                Serdes.Long());

        Topology topology = new Topology();
        topology.addSource(SOURCE_NODE, Serdes.UUID().deserializer(), Serdes.String().deserializer(), INPUT_TOPIC);
        topology.addProcessor(
                PROCESSOR_NODE, () -> new TranscriptProcessor(objectMapper, messagingTemplate), SOURCE_NODE);
        topology.addStateStore(messageStoreBuilder);
        topology.addStateStore(nonceStoreBuilder);
        topology.connectProcessorAndStateStores(
                PROCESSOR_NODE, TranscriptProcessor.MESSAGE_STORE_NAME, TranscriptProcessor.NONCE_STORE_NAME);
        topology.addSink(
                SINK_NODE,
                OUTPUT_TOPIC,
                Serdes.UUID().serializer(),
                TranscriptEntry.serde(objectMapper).serializer(),
                PROCESSOR_NODE);

        // Independent sub-topology (research.md §12): relays Debezium's raw
        // outbox CDC envelope into INPUT_TOPIC, which the sub-topology above
        // sources from — equivalent to two separate Streams apps linked by a
        // topic, co-located here. No shared state store with the above.
        topology.addSource(
                OUTBOX_SOURCE_NODE, Serdes.String().deserializer(), Serdes.String().deserializer(), OUTBOX_CDC_TOPIC);
        topology.addProcessor(OUTBOX_RELAY_NODE, () -> new OutboxRelayProcessor(objectMapper), OUTBOX_SOURCE_NODE);
        topology.addSink(
                OUTBOX_SINK_NODE,
                INPUT_TOPIC,
                Serdes.UUID().serializer(),
                Serdes.String().serializer(),
                OUTBOX_RELAY_NODE);
        return topology;
    }
}
