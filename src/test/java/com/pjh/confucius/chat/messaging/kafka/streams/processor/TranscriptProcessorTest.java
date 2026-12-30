package com.pjh.confucius.chat.messaging.kafka.streams.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.pjh.confucius.chat.messaging.kafka.streams.config.TranscriptTopology;
import com.pjh.confucius.chat.messaging.kafka.streams.processor.TranscriptProcessor;
import com.pjh.confucius.chat.model.NonceKey;
import com.pjh.confucius.chat.messaging.kafka.streams.processor.dto.ChatMessageRequested;
import com.pjh.confucius.chat.model.ChatMessageEntry;
import com.pjh.confucius.chat.model.TranscriptEntry;
import com.pjh.confucius.chat.model.TranscriptKey;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TestOutputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.apache.kafka.streams.state.KeyValueStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * TopologyTestDriver (no broker needed) — deterministic proof of US3's
 * nonce dedup/self-healing repair logic (002-trial-message-store
 * research.md §4/§7), including 002-trial-message-store FR-008's required repair test.
 */
class TranscriptProcessorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private TopologyTestDriver driver;
    private TestInputTopic<UUID, String> inputTopic;
    private TestOutputTopic<UUID, TranscriptEntry> outputTopic;
    private KeyValueStore<TranscriptKey, TranscriptEntry> messageStore;
    private KeyValueStore<NonceKey, Long> nonceStore;

    @BeforeEach
    void setUp() {
        Properties props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "transcript-processor-test");
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "dummy:1234");

        driver = new TopologyTestDriver(
                new TranscriptTopology(objectMapper, mock(SimpMessagingTemplate.class)).build(), props);
        inputTopic = driver.createInputTopic(
                TranscriptTopology.INPUT_TOPIC, Serdes.UUID().serializer(), Serdes.String().serializer());
        outputTopic = driver.createOutputTopic(
                TranscriptTopology.OUTPUT_TOPIC,
                Serdes.UUID().deserializer(),
                TranscriptEntry.serde(objectMapper).deserializer());
        messageStore = driver.getKeyValueStore(TranscriptProcessor.MESSAGE_STORE_NAME);
        nonceStore = driver.getKeyValueStore(TranscriptProcessor.NONCE_STORE_NAME);
    }

    @AfterEach
    void tearDown() {
        driver.close();
    }

    @Test
    void freshChatMessageRequestAssignsSeqAndMarksNonceSeen() {
        UUID trialId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();

        inputTopic.pipeInput(trialId, chatMessageRequestedJson(trialId, memberId, "hello", "n-1"));

        ChatMessageEntry entry = (ChatMessageEntry) outputTopic.readValue();
        assertThat(entry.seq()).isEqualTo(1L);
        assertThat(entry.content()).isEqualTo("hello");
        assertThat(outputTopic.isEmpty()).isTrue();

        assertThat(nonceStore.get(new NonceKey(trialId, memberId, "n-1"))).isEqualTo(1L);
        assertThat(messageStore.get(new TranscriptKey(trialId, 1L))).isEqualTo(entry);
    }

    @Test
    void resendOfAlreadyStoredNonceReForwardsExistingEntryAndWritesNothingNew() {
        UUID trialId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();

        inputTopic.pipeInput(trialId, chatMessageRequestedJson(trialId, memberId, "hello", "n-1"));
        ChatMessageEntry firstForward = (ChatMessageEntry) outputTopic.readValue();

        inputTopic.pipeInput(trialId, chatMessageRequestedJson(trialId, memberId, "hello", "n-1"));
        ChatMessageEntry resendForward = (ChatMessageEntry) outputTopic.readValue();

        assertThat(resendForward).isEqualTo(firstForward);
        assertThat(outputTopic.isEmpty()).isTrue();
        assertThat(messageStore.get(new TranscriptKey(trialId, 2L))).isNull();
    }

    @Test
    void nonceSeenButMessageMissingRepairsAtTheAlreadyAssignedSeq() {
        UUID trialId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        NonceKey nonceKey = new NonceKey(trialId, memberId, "n-1");

        // Pre-seed the partial-failure state 002-trial-message-store FR-008 requires: nonce already
        // marked seen at seq 5, but messageStore has no entry there.
        nonceStore.put(nonceKey, 5L);

        inputTopic.pipeInput(trialId, chatMessageRequestedJson(trialId, memberId, "repaired content", "n-1"));

        ChatMessageEntry repaired = (ChatMessageEntry) outputTopic.readValue();
        assertThat(repaired.seq()).isEqualTo(5L);
        assertThat(repaired.content()).isEqualTo("repaired content");
        assertThat(outputTopic.isEmpty()).isTrue();

        assertThat(messageStore.get(new TranscriptKey(trialId, 5L))).isEqualTo(repaired);
        long entriesForTrial = countEntriesForTrial(trialId);
        assertThat(entriesForTrial).isEqualTo(1L);
    }

    private long countEntriesForTrial(UUID trialId) {
        try (var iterator = messageStore.range(TranscriptKey.rangeStart(trialId), TranscriptKey.rangeEnd(trialId))) {
            long count = 0;
            while (iterator.hasNext()) {
                iterator.next();
                count++;
            }
            return count;
        }
    }

    private String chatMessageRequestedJson(UUID trialId, UUID memberId, String content, String nonce) {
        return objectMapper.writeValueAsString(new ChatMessageRequested(trialId, memberId, content, nonce));
    }
}
