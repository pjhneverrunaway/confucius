package com.pjh.confucius.member;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface TrialMemberRepository extends JpaRepository<TrialMember, TrialMemberId> {

    @Query("select m from TrialMember m where m.id.trialId = :trialId")
    List<TrialMember> findByTrialId(UUID trialId);
}
