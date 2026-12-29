package com.pjh.confucius.trial.service.statement;

import com.pjh.confucius.chat.transcript.model.SystemMessageType;
import com.pjh.confucius.chat.transcript.service.SystemMessageService;
import com.pjh.confucius.trial.domain.statement.Statement;
import com.pjh.confucius.trial.domain.statement.StatementId;
import com.pjh.confucius.trial.domain.statement.StatementRepository;
import com.pjh.confucius.trial.domain.trial.Trial;
import com.pjh.confucius.trial.domain.trial.TrialRepository;
import com.pjh.confucius.trial.service.statement.dto.StatementView;
import com.pjh.confucius.trial.service.statement.dto.SubmitStatementCommand;
import com.pjh.confucius.trial.service.trial.exception.TrialConflictException;
import com.pjh.confucius.trial.service.trial.exception.TrialNotFoundException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class StatementService {

    private final StatementRepository statementRepository;
    private final TrialRepository trialRepository;
    private final SystemMessageService systemMessageService;

    /**
     * Withholds content until both Statement rows exist for the trialId
     * (data-model.md Statement constraint). Once the second one lands,
     * moves the trial STATEMENTS_PENDING -> REVEALED and appends both
     * statements through the outbox (SystemMessageService.append), the
     * same path every other system message already uses.
     */
    @Transactional
    public void submit(SubmitStatementCommand command) {
        UUID trialId = command.trialId();
        UUID memberId = command.memberId();

        Trial trial = trialRepository.lockById(trialId).orElseThrow(TrialNotFoundException::new);
        if (statementRepository.existsById(new StatementId(trialId, memberId))) {
            throw new TrialConflictException("Member already submitted a statement for this trial");
        }
        statementRepository.save(Statement.create(trial, memberId, command.content()));

        List<Statement> statements = statementRepository.findByTrial_Id(trialId);
        if (statements.size() < 2) {
            systemMessageService.append(trialId, SystemMessageType.STATEMENT_SUBMITTED, Map.of("memberId", memberId));
            return;
        }

        trial.setStatus(Trial.Status.REVEALED);
        List<StatementView> views = statements.stream()
                .map(s -> new StatementView(s.getMemberId(), s.getContent()))
                .toList();
        systemMessageService.append(trialId, SystemMessageType.STATEMENTS_REVEALED, Map.of("statements", views));
    }
}
