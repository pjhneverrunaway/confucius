package com.pjh.confucius.trial.domain.trialmember;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface TrialMemberRepository extends JpaRepository<TrialMember, TrialMemberId> {

    @Query("select m from TrialMember m where m.trial.id = :trialId")
    List<TrialMember> findByTrialId(UUID trialId);

    /**
     * Same GREATEST-via-guard pattern as TrialRepository.advanceLastSeqIfGreater
     * (003-unread-tracking research.md §5) — @Transactional since callers
     * (ReadSeqFlushScheduler, TrialDisconnectListener) have no surrounding
     * transaction of their own.
     */
    @Modifying
    @Transactional
    @Query("update TrialMember m set m.readSeq = :seq "
            + "where m.id.trialId = :trialId and m.id.memberId = :memberId and m.readSeq < :seq")
    int advanceReadSeqIfGreater(UUID trialId, UUID memberId, long seq);
}
