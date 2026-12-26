package com.pjh.confucius.statement.service;

import com.pjh.confucius.statement.domain.Statement;
import com.pjh.confucius.statement.domain.StatementId;
import com.pjh.confucius.statement.domain.StatementRepository;
import com.pjh.confucius.statement.service.dto.StatementView;
import com.pjh.confucius.systemmessage.SystemMessageService;
import com.pjh.confucius.systemmessage.SystemMessageType;
import com.pjh.confucius.trial.domain.Trial;
import com.pjh.confucius.trial.domain.TrialRepository;
import com.pjh.confucius.trial.service.exception.TrialConflictException;
import com.pjh.confucius.trial.service.exception.TrialNotFoundException;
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
    public void submit(UUID trialId, UUID memberId, String content) {
        Trial trial = trialRepository.lockById(trialId).orElseThrow(TrialNotFoundException::new);
        if (statementRepository.existsById(new StatementId(trialId, memberId))) {
            throw new TrialConflictException("Member already submitted a statement for this trial");
        }
        statementRepository.save(Statement.create(trial, memberId, content));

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
