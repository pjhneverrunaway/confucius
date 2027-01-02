package com.pjh.confucius.chat.messaging.kafka.streams.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.pjh.confucius.chat.messaging.kafka.streams.processor.dto.NonceEvictionRequested;
import com.pjh.confucius.chat.model.NonceKey;
import com.pjh.confucius.chat.messaging.kafka.streams.processor.TranscriptProcessor;
import com.pjh.confucius.chat.messaging.kafka.streams.config.TranscriptTopology;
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
 * TopologyTestDriver (no broker) — proves NonceEvictionProcessor's
 * range-scan deletion is correctly bounded to one (trialId, memberId)
 * and to seq <= upToSeq (003-unread-tracking research.md §10).
 */
class NonceEvictionProcessorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private TopologyTestDriver driver;
    private TestInputTopic<UUID, String> nonceEvictionTopic;
    private KeyValueStore<NonceKey, Long> nonceStore;

    @BeforeEach
    void setUp() {
        Properties props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "nonce-eviction-processor-test");
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "dummy:1234");

        driver = new TopologyTestDriver(
                new TranscriptTopology(objectMapper, mock(SimpMessagingTemplate.class)).build(), props);
        nonceEvictionTopic = driver.createInputTopic(
                TranscriptTopology.NONCE_EVICTION_TOPIC, Serdes.UUID().serializer(), Serdes.String().serializer());
        nonceStore = driver.getKeyValueStore(TranscriptProcessor.NONCE_STORE_NAME);
    }

    @AfterEach
    void tearDown() {
        driver.close();
    }

    @Test
    void evictsOnlyThisMembersEntriesAtOrBelowUpToSeq() {
        UUID trialId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        UUID otherMemberId = UUID.randomUUID();
        UUID otherTrialId = UUID.randomUUID();

        nonceStore.put(new NonceKey(trialId, memberId, "n-1"), 1L);
        nonceStore.put(new NonceKey(trialId, memberId, "n-2"), 2L);
        nonceStore.put(new NonceKey(trialId, memberId, "n-3"), 3L);
        nonceStore.put(new NonceKey(trialId, otherMemberId, "n-1"), 1L);
        nonceStore.put(new NonceKey(otherTrialId, memberId, "n-1"), 1L);

        nonceEvictionTopic.pipeInput(
                trialId, objectMapper.writeValueAsString(new NonceEvictionRequested(trialId, memberId, 2L)));

        assertThat(nonceStore.get(new NonceKey(trialId, memberId, "n-1"))).isNull();
        assertThat(nonceStore.get(new NonceKey(trialId, memberId, "n-2"))).isNull();
        assertThat(nonceStore.get(new NonceKey(trialId, memberId, "n-3"))).isEqualTo(3L);
        assertThat(nonceStore.get(new NonceKey(trialId, otherMemberId, "n-1"))).isEqualTo(1L);
        assertThat(nonceStore.get(new NonceKey(otherTrialId, memberId, "n-1"))).isEqualTo(1L);
    }
}
