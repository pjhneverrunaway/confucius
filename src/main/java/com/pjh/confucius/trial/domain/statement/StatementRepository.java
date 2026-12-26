package com.pjh.confucius.trial.domain.statement;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StatementRepository extends JpaRepository<Statement, StatementId> {

    List<Statement> findByTrial_Id(UUID trialId);
}
