package com.pjh.confucius.chat.messaging.kafka.streams.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.pjh.confucius.chat.messaging.kafka.streams.config.TranscriptTopology;
import com.pjh.confucius.chat.messaging.kafka.streams.processor.TranscriptProcessor;
import com.pjh.confucius.chat.model.SystemMessageEntry;
import com.pjh.confucius.chat.model.SystemMessageType;
import com.pjh.confucius.chat.model.TranscriptEntry;
import com.pjh.confucius.chat.model.TranscriptKey;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.apache.kafka.streams.state.KeyValueStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * TopologyTestDriver proof that OutboxRelayProcessor correctly unwraps
 * Debezium's raw CDC envelope and feeds the main transcript sub-topology
 * exactly as a direct produce would have (003-unread-tracking
 * research.md §12) — both sub-topologies run synchronously in one
 * pipeInput() cascade here, same as they would via a real shared topic.
 */
class OutboxRelayProcessorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private TopologyTestDriver driver;
    private TestInputTopic<String, String> outboxCdcTopic;
    private KeyValueStore<TranscriptKey, TranscriptEntry> messageStore;

    @BeforeEach
    void setUp() {
        Properties props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "outbox-relay-processor-test");
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "dummy:1234");

        driver = new TopologyTestDriver(
                new TranscriptTopology(objectMapper, mock(SimpMessagingTemplate.class)).build(), props);
        outboxCdcTopic = driver.createInputTopic(
                TranscriptTopology.OUTBOX_CDC_TOPIC, Serdes.String().serializer(), Serdes.String().serializer());
        messageStore = driver.getKeyValueStore(TranscriptProcessor.MESSAGE_STORE_NAME);
    }

    @AfterEach
    void tearDown() {
        driver.close();
    }

    @Test
    void insertEnvelopeRelaysIntoTheMainPipelineKeyedByTrialId() {
        UUID trialId = UUID.randomUUID();
        UUID outboxRowId = UUID.randomUUID();
        String innerPayloadJson =
                "{\"trialId\":\"" + trialId + "\",\"type\":\"MEMBER_JOINED\",\"payload\":{}}";
        String envelope = debeziumEnvelope("c", outboxRowId, trialId, innerPayloadJson);

        outboxCdcTopic.pipeInput("{\"id\":\"" + outboxRowId + "\"}", envelope);

        TranscriptEntry entry = messageStore.get(new TranscriptKey(trialId, 1L));
        assertThat(entry).isInstanceOf(SystemMessageEntry.class);
        assertThat(((SystemMessageEntry) entry).type())
                .isEqualTo(SystemMessageType.MEMBER_JOINED);
    }

    @Test
    void nonInsertOpIsIgnored() {
        UUID trialId = UUID.randomUUID();
        UUID outboxRowId = UUID.randomUUID();
        String innerPayloadJson =
                "{\"trialId\":\"" + trialId + "\",\"type\":\"MEMBER_JOINED\",\"payload\":{}}";
        String envelope = debeziumEnvelope("d", outboxRowId, trialId, innerPayloadJson);

        outboxCdcTopic.pipeInput("{\"id\":\"" + outboxRowId + "\"}", envelope);

        assertThat(messageStore.get(new TranscriptKey(trialId, 1L))).isNull();
    }

    private String debeziumEnvelope(String op, UUID outboxRowId, UUID trialId, String innerPayloadJson) {
        String escapedPayload = innerPayloadJson.replace("\"", "\\\"");
        return "{\"before\":null,\"after\":{\"id\":\"" + outboxRowId + "\",\"trial_id\":\"" + trialId
                + "\",\"payload\":\"" + escapedPayload + "\",\"created_at\":1234567890},"
                + "\"source\":{},\"op\":\"" + op + "\",\"ts_ms\":1234567890}";
    }
}
