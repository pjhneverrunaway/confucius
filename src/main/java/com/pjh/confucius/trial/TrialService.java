package com.pjh.confucius.trial;

import com.pjh.confucius.member.TrialMember;
import com.pjh.confucius.member.TrialMemberRepository;
import com.pjh.confucius.systemmessage.SystemMessage;
import com.pjh.confucius.systemmessage.SystemMessageService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TrialService {

    private final TrialRepository trialRepository;
    private final TrialMemberRepository trialMemberRepository;
    private final SystemMessageService systemMessageService;

    public TrialService(
            TrialRepository trialRepository,
            TrialMemberRepository trialMemberRepository,
            SystemMessageService systemMessageService) {
        this.trialRepository = trialRepository;
        this.trialMemberRepository = trialMemberRepository;
        this.systemMessageService = systemMessageService;
    }

    @Transactional
    public Trial create(String issueTitle, String creatorNickname) {
        Trial trial = trialRepository.save(Trial.create(issueTitle, UUID.randomUUID().toString()));
        TrialMember creator = trialMemberRepository.save(TrialMember.creator(trial.getId(), creatorNickname));
        systemMessageService.append(trial.getId(), SystemMessage.Type.MEMBER_JOINED,
                Map.of("memberId", creator.getId(), "role", creator.getRole()));
        return trial;
    }

    @Transactional
    public TrialMember join(UUID trialId, String inviteeNickname) {
        Trial trial = trialRepository.lockById(trialId).orElseThrow(TrialNotFoundException::new);
        List<TrialMember> members = trialMemberRepository.findByTrialId(trialId);
        if (members.size() >= 2) {
            throw new TrialConflictException("Trial already has two members");
        }
        TrialMember invitee = trialMemberRepository.save(TrialMember.invitee(trialId, inviteeNickname));
        trial.setStatus(Trial.Status.WAITING_FOR_READY);
        systemMessageService.append(trialId, SystemMessage.Type.MEMBER_JOINED,
                Map.of("memberId", invitee.getId(), "role", invitee.getRole()));
        return invitee;
    }

    /**
     * Once both members are ready, moves STATEMENTS_PENDING and emits
     * TRIAL_STARTED (data-model.md State Machine).
     */
    @Transactional
    public TrialMember ready(UUID trialId, UUID memberId) {
        Trial trial = trialRepository.lockById(trialId).orElseThrow(TrialNotFoundException::new);
        List<TrialMember> members = trialMemberRepository.findByTrialId(trialId);
        TrialMember member = members.stream()
                .filter(m -> m.getId().equals(memberId))
                .findFirst()
                .orElseThrow(TrialNotFoundException::new);
        member.setReadyAt(Instant.now());
        systemMessageService.append(trialId, SystemMessage.Type.MEMBER_READY, Map.of("memberId", memberId));

        boolean allReady = members.size() == 2 && members.stream().allMatch(m -> m.getReadyAt() != null);
        if (allReady) {
            trial.setStatus(Trial.Status.STATEMENTS_PENDING);
            systemMessageService.append(trialId, SystemMessage.Type.TRIAL_STARTED, Map.of());
        }
        return member;
    }

    /**
     * Cancel is only valid while WAITING_FOR_SECOND_MEMBER (data-model.md
     * Trial Cancel note) — hard-deletes the row, cascading via FK to its
     * TrialMember and SystemMessage rows.
     */
    @Transactional
    public void cancel(UUID trialId) {
        Trial trial = trialRepository.lockById(trialId).orElseThrow(TrialNotFoundException::new);
        if (trial.getStatus() != Trial.Status.WAITING_FOR_SECOND_MEMBER) {
            throw new TrialConflictException("Trial already has two members");
        }
        trialRepository.delete(trial);
    }

    @Transactional(readOnly = true)
    public Trial findOrThrow(UUID trialId) {
        return trialRepository.findById(trialId).orElseThrow(TrialNotFoundException::new);
    }
}
