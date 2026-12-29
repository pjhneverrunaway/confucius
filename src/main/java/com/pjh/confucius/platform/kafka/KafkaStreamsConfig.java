package com.pjh.confucius.platform.kafka;

import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.Topology;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

/**
 * Infrastructure only (research.md §6 of 001-trial-lifecycle) — turns
 * whichever {@link Topology} bean exists into a running
 * {@link KafkaStreams} instance and owns its start/stop lifecycle, with
 * no knowledge of which feature built that Topology (today, only
 * chat/transcript/TranscriptTopology does — see its own {@code @Bean}
 * method). No Spring-Kafka StreamsBuilder/DSL wiring here: this
 * feature's topology is built with the raw Processor API
 * (002-trial-message-store research.md §1), which StreamsBuilder has no
 * way to express, so the KafkaStreams instance is constructed and
 * started directly from the Topology bean instead.
 *
 * <p>Feature-owned concerns — which topics must exist, and any
 * KafkaTemplate a feature produces into the topology from outside it —
 * live with that feature instead (chat/config/kafka/ChatKafkaConfig,
 * 006-message-structure-refactor research.md §5), since no other
 * feature in this project shares them.
 */
@Configuration
public class KafkaStreamsConfig {

    /**
     * Spring's auto-configured {@code KafkaAdmin} creates a feature's
     * declared {@code NewTopic} beans on context startup via
     * {@code SmartInitializingSingleton}, which runs only after every
     * singleton bean — including this class's own {@code kafkaStreams}
     * bean — is already constructed. Starting {@code KafkaStreams} has to
     * wait for {@code ApplicationReadyEvent} instead of happening inside
     * the {@code @Bean} method itself, otherwise it would race the
     * topics into existence.
     */
    @Bean(destroyMethod = "close")
    public KafkaStreams kafkaStreams(Topology topology, KafkaProperties kafkaProperties) {
        Map<String, Object> props = new HashMap<>();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, kafkaProperties.getStreams().getApplicationId());
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaProperties.getBootstrapServers());
        return new KafkaStreams(topology, new StreamsConfig(props));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startKafkaStreams(ApplicationReadyEvent event) {
        event.getApplicationContext().getBean(KafkaStreams.class).start();
    }
}
