package com.pjh.confucius.chat.messaging.kafka.config;

import com.pjh.confucius.chat.messaging.kafka.streams.config.TranscriptTopology;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.common.serialization.UUIDSerializer;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;

/**
 * The chat pipeline's own Kafka footprint — the topics it reads from and
 * writes to, and the producer it uses from outside the Streams topology
 * itself (006-message-structure-refactor research.md §5). None of this is
 * shared by `trial/` or `auth/`, which only ever go through the outbox
 * pattern (`SystemMessageService`) and never touch Kafka directly, so it
 * lives here rather than in platform/kafka/ — unlike `kafkaStreams`/
 * `startKafkaStreams` there, which run whatever `Topology` bean exists
 * with no knowledge of which feature built it.
 *
 * <p>The input/output topics are declared here as {@code NewTopic} beans
 * rather than left to the broker's auto-create-on-produce behavior —
 * this is deliberately explicit, not automatic, so a missing topic is a
 * startup-time guarantee failure instead of a silent runtime surprise
 * (the broker in this project runs with auto.create.topics.enable=false,
 * matching the "no implicit infrastructure" posture already used for
 * Postgres's explicit Liquibase step).
 */
@Configuration
public class ChatKafkaConfig {

    /**
     * 6 partitions, not 1 — raised now while neither topic carries any
     * production data, since resizing later risks a given trialId's
     * future events landing on a different partition than its past ones
     * (003-unread-tracking research.md §8). Headroom for this project's
     * eventual multi-instance future; a single instance simply owns all
     * 6 partitions' tasks today, same as it owns the 1 it has now.
     */
    @Bean
    public NewTopic transcriptEntriesRequestedTopic() {
        return new NewTopic(TranscriptTopology.INPUT_TOPIC, 6, (short) 1);
    }

    @Bean
    public NewTopic transcriptEntriesRecordedTopic() {
        return new NewTopic(TranscriptTopology.OUTPUT_TOPIC, 6, (short) 1);
    }

    /**
     * 6 partitions, matching the other two — safe because
     * {@code debezium/outbox-connector.json}'s {@code message.key.columns}
     * overrides Debezium's default key (the outbox row's own id) to just
     * {@code trial_id}, so every event for a given trial always hashes to
     * the same partition, same as the other two trialId-keyed topics
     * (verified empirically: inserting several rows across two trials and
     * consuming with print.key/print.partition showed every row for a
     * given trial landing on one partition — 003-unread-tracking research.md §12). Must exist
     * before {@code KafkaStreams} starts, same reasoning as the other two
     * beans' Javadoc above: this is a Streams source topic too
     * (TranscriptTopology.OUTBOX_CDC_TOPIC), and it would otherwise only
     * come into existence lazily, whenever Debezium first produces to it
     * — which never happens before the first outbox_event row is
     * inserted, which never happens before this app can insert one.
     */
    @Bean
    public NewTopic outboxCdcTopic() {
        return new NewTopic(TranscriptTopology.OUTBOX_CDC_TOPIC, 6, (short) 1);
    }

    /**
     * 6 partitions, matching the other transcript topics for
     * co-partitioning — NonceEvictionProcessor only shares nonceStore
     * with TranscriptProcessor for a given trialId if both land in the
     * same Streams task (003-unread-tracking research.md §8, §10).
     */
    @Bean
    public NewTopic nonceEvictionRequestedTopic() {
        return new NewTopic(TranscriptTopology.NONCE_EVICTION_TOPIC, 6, (short) 1);
    }

    /**
     * Keyed with {@link UUIDSerializer} to match {@code TranscriptTopology}'s
     * topics, whose keys are always a trialId (003-unread-tracking plan.md
     * Project Structure). Used by {@code NonceEvictionRequestProducer} to
     * produce into those topics from outside the Streams topology itself.
     */
    @Bean
    public KafkaTemplate<UUID, String> transcriptKafkaTemplate(KafkaProperties kafkaProperties) {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaProperties.getBootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, UUIDSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        ProducerFactory<UUID, String> producerFactory = new DefaultKafkaProducerFactory<>(props);
        return new KafkaTemplate<>(producerFactory);
    }
}
