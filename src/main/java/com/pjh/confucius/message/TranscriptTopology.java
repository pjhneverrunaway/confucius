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

    private static final String SOURCE_NODE = "transcript-source";
    private static final String PROCESSOR_NODE = "transcript-processor";
    private static final String SINK_NODE = "transcript-sink";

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
        return topology;
    }
}
