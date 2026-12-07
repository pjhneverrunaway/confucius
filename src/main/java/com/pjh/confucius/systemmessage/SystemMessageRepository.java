package com.pjh.confucius.systemmessage;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface SystemMessageRepository extends JpaRepository<SystemMessage, UUID> {

    @Query("select max(s.seq) from SystemMessage s where s.trialId = :trialId")
    Optional<Long> findMaxSeqByTrialId(UUID trialId);
}
