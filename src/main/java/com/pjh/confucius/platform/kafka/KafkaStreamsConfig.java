package com.pjh.confucius.platform.kafka;

import com.pjh.confucius.message.TranscriptTopology;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.Topology;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

/**
 * Infrastructure only (research.md §6 of 001-trial-lifecycle) — turns the
 * Topology built by message/TranscriptTopology into a running KafkaStreams
 * instance and owns its start/stop lifecycle. No Spring-Kafka
 * StreamsBuilder/DSL wiring here: this feature's topology is built with
 * the raw Processor API (research.md §1), which StreamsBuilder has no way
 * to express, so the KafkaStreams instance is constructed and started
 * directly from the Topology bean instead.
 *
 * <p>The input/output topics are declared here as {@code NewTopic} beans
 * rather than left to the broker's auto-create-on-produce behavior —
 * this is deliberately explicit, not automatic, so a missing topic is a
 * startup-time guarantee failure instead of a silent runtime surprise
 * (the broker in this project runs with auto.create.topics.enable=false,
 * matching the "no implicit infrastructure" posture already used for
 * Postgres's explicit Liquibase step). Spring's auto-configured
 * {@code KafkaAdmin} creates these on context startup via
 * {@code SmartInitializingSingleton}, which runs only after every
 * singleton bean — including this class's own {@code kafkaStreams} bean
 * — is already constructed. Starting {@code KafkaStreams} has to wait
 * for {@code ApplicationReadyEvent} instead of happening inside the
 * {@code @Bean} method itself, otherwise it would race the topics into
 * existence.
 */
@Configuration
public class KafkaStreamsConfig {

    @Bean
    public NewTopic transcriptEntriesRequestedTopic() {
        return new NewTopic(TranscriptTopology.INPUT_TOPIC, 1, (short) 1);
    }

    @Bean
    public NewTopic transcriptEntriesRecordedTopic() {
        return new NewTopic(TranscriptTopology.OUTPUT_TOPIC, 1, (short) 1);
    }

    @Bean
    public Topology topology(TranscriptTopology transcriptTopologyBuilder) {
        return transcriptTopologyBuilder.build();
    }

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
