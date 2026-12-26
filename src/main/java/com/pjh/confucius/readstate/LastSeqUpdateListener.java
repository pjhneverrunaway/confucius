package com.pjh.confucius.readstate;

import com.pjh.confucius.message.TranscriptEntry;
import com.pjh.confucius.message.TranscriptTopology;
import com.pjh.confucius.trial.domain.trial.TrialRepository;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Plain consumer-group listener, not Kafka Streams — unlike the
 * WebSocket push (already done synchronously inside TranscriptProcessor
 * before this ever sees the record), this is a genuine cross-system
 * write to Postgres, which is exactly why it stays isolated here
 * (003-unread-tracking research.md §1, §4).
 */
@Component
public class LastSeqUpdateListener {

    private final TrialRepository trialRepository;
    private final ObjectMapper objectMapper;

    public LastSeqUpdateListener(TrialRepository trialRepository, ObjectMapper objectMapper) {
        this.trialRepository = trialRepository;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TranscriptTopology.OUTPUT_TOPIC, groupId = "confucius-last-seq-update")
    public void onRecorded(String value) {
        TranscriptEntry entry = objectMapper.readValue(value, TranscriptEntry.class);
        trialRepository.advanceLastSeqIfGreater(entry.trialId(), entry.seq());
    }
}
