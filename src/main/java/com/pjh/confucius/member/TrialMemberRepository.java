package com.pjh.confucius.member;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TrialMemberRepository extends JpaRepository<TrialMember, UUID> {

    List<TrialMember> findByTrialId(UUID trialId);
}
