package com.pjh.confucius.statement;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StatementRepository extends JpaRepository<Statement, UUID> {

    Optional<Statement> findByTrialIdAndMemberId(UUID trialId, UUID memberId);

    List<Statement> findByTrialId(UUID trialId);
}
