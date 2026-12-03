package com.pjh.confucius.statement;

import com.pjh.confucius.trial.Trial;
import com.pjh.confucius.trial.TrialConflictException;
import com.pjh.confucius.trial.TrialNotFoundException;
import com.pjh.confucius.trial.TrialRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StatementService {

    private record RevealedEvent(UUID trialId, List<StatementView> statements) {
    }

    private final StatementRepository statementRepository;
    private final TrialRepository trialRepository;
    private final SimpMessagingTemplate messagingTemplate;

    public StatementService(
            StatementRepository statementRepository,
            TrialRepository trialRepository,
            SimpMessagingTemplate messagingTemplate) {
        this.statementRepository = statementRepository;
        this.trialRepository = trialRepository;
        this.messagingTemplate = messagingTemplate;
    }

    /**
     * Withholds content until both Statement rows exist for the trialId
     * (data-model.md Statement constraint). Once the second one lands,
     * moves the trial STATEMENTS_PENDING -> REVEALED and pushes both
     * statements to /topic/trials/{trialId}.
     */
    @Transactional
    public StatementSubmissionResult submit(UUID trialId, UUID memberId, String content) {
        Trial trial = trialRepository.lockById(trialId).orElseThrow(TrialNotFoundException::new);
        if (statementRepository.findByTrialIdAndMemberId(trialId, memberId).isPresent()) {
            throw new TrialConflictException("Member already submitted a statement for this trial");
        }
        statementRepository.save(Statement.create(trialId, memberId, content));

        List<Statement> statements = statementRepository.findByTrialId(trialId);
        if (statements.size() < 2) {
            return new StatementSubmissionResult(false, List.of());
        }

        trial.setStatus(Trial.Status.REVEALED);
        List<StatementView> views = statements.stream()
                .map(s -> new StatementView(s.getMemberId(), s.getContent()))
                .toList();
        messagingTemplate.convertAndSend("/topic/trials/" + trialId, new RevealedEvent(trialId, views));
        return new StatementSubmissionResult(true, views);
    }
}
