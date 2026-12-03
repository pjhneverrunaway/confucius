package com.pjh.confucius.systemmessage;

import com.pjh.confucius.trial.TrialNotFoundException;
import com.pjh.confucius.trial.TrialRepository;
import java.util.Map;
import java.util.UUID;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class SystemMessageService {

    private final SystemMessageRepository systemMessageRepository;
    private final TrialRepository trialRepository;
    private final SimpMessagingTemplate messagingTemplate;
    private final ObjectMapper objectMapper;

    public SystemMessageService(
            SystemMessageRepository systemMessageRepository,
            TrialRepository trialRepository,
            SimpMessagingTemplate messagingTemplate,
            ObjectMapper objectMapper) {
        this.systemMessageRepository = systemMessageRepository;
        this.trialRepository = trialRepository;
        this.messagingTemplate = messagingTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Locks the Trial row first so seq assignment for this trialId is
     * serialized against any concurrent append, regardless of whether the
     * caller already holds that lock (data-model.md SystemMessage.seq).
     */
    @Transactional
    public SystemMessage append(UUID trialId, SystemMessage.Type type, Map<String, Object> payload) {
        trialRepository.lockById(trialId).orElseThrow(TrialNotFoundException::new);
        long nextSeq = systemMessageRepository.findMaxSeqByTrialId(trialId).orElse(0L) + 1;
        SystemMessage message = systemMessageRepository.save(
                SystemMessage.create(trialId, nextSeq, type, objectMapper.writeValueAsString(payload)));
        messagingTemplate.convertAndSend("/topic/trials/" + trialId, message);
        return message;
    }
}
