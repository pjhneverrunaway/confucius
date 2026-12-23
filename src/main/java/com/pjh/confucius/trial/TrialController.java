package com.pjh.confucius.trial;

import com.pjh.confucius.member.TrialMember;
import com.pjh.confucius.member.TrialMemberRepository;
import com.pjh.confucius.statement.StatementRepository;
import com.pjh.confucius.statement.StatementService;
import com.pjh.confucius.statement.StatementSubmissionResult;
import com.pjh.confucius.statement.StatementView;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * contracts/api.md — REST surface for trial create/join/cancel + state
 * fetch. As of 004-auth, memberId is derived from the authenticated
 * session instead of a client-supplied request field (004-auth research.md §10) —
 * every endpoint below now requires an active session (SecurityConfig).
 */
@RestController
@RequestMapping("/api/trials")
public class TrialController {

    private final TrialService trialService;
    private final TrialMemberRepository trialMemberRepository;
    private final StatementService statementService;
    private final StatementRepository statementRepository;

    public TrialController(
            TrialService trialService,
            TrialMemberRepository trialMemberRepository,
            StatementService statementService,
            StatementRepository statementRepository) {
        this.trialService = trialService;
        this.trialMemberRepository = trialMemberRepository;
        this.statementService = statementService;
        this.statementRepository = statementRepository;
    }

    public record CreateTrialRequest(String issueTitle, String nickname) {
    }

    public record CreateTrialResponse(UUID trialId, String inviteLink) {
    }

    public record JoinTrialRequest(String nickname) {
    }

    public record MemberView(UUID memberId, String nickname, TrialMember.Role role) {
    }

    public record TrialStateResponse(
            UUID trialId,
            String issueTitle,
            Trial.Status status,
            List<MemberView> members,
            List<StatementView> statements,
            long unreadCount) {
    }

    public record SubmitStatementRequest(String content) {
    }

    public record SubmitStatementResponse(boolean revealed, List<StatementView> statements) {
    }

    @PostMapping
    public ResponseEntity<CreateTrialResponse> create(
            @RequestBody CreateTrialRequest request, Authentication authentication) {
        Trial trial = trialService.create(request.issueTitle(), memberId(authentication), request.nickname());
        String inviteLink = "/trials/" + trial.getId() + "/join?token=" + trial.getInviteToken();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CreateTrialResponse(trial.getId(), inviteLink));
    }

    @PostMapping("/{trialId}/join")
    public ResponseEntity<Void> join(
            @PathVariable UUID trialId, @RequestBody JoinTrialRequest request, Authentication authentication) {
        trialService.join(trialId, memberId(authentication), request.nickname());
        return ResponseEntity.ok().build();
    }

    @PostMapping("/{trialId}/cancel")
    public ResponseEntity<Void> cancel(@PathVariable UUID trialId) {
        trialService.cancel(trialId);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/{trialId}/ready")
    public ResponseEntity<Void> ready(@PathVariable UUID trialId, Authentication authentication) {
        trialService.ready(trialId, memberId(authentication));
        return ResponseEntity.ok().build();
    }

    @PostMapping("/{trialId}/statements")
    public ResponseEntity<SubmitStatementResponse> submitStatement(
            @PathVariable UUID trialId, @RequestBody SubmitStatementRequest request, Authentication authentication) {
        StatementSubmissionResult result =
                statementService.submit(trialId, memberId(authentication), request.content());
        return ResponseEntity.ok(new SubmitStatementResponse(result.revealed(), result.statements()));
    }

    @GetMapping("/{trialId}")
    public ResponseEntity<TrialStateResponse> get(@PathVariable UUID trialId, Authentication authentication) {
        UUID memberId = memberId(authentication);
        Trial trial = trialService.findOrThrow(trialId);
        List<TrialMember> trialMembers = trialMemberRepository.findByTrialId(trialId);
        TrialMember requestingMember = trialMembers.stream()
                .filter(m -> m.getMemberId().equals(memberId))
                .findFirst()
                .orElseThrow(TrialNotFoundException::new);
        List<MemberView> members = trialMembers.stream()
                .map(member -> new MemberView(member.getMemberId(), member.getNickname(), member.getRole()))
                .toList();
        List<StatementView> statements = trial.getStatus() == Trial.Status.REVEALED
                ? statementRepository.findByTrial_Id(trialId).stream()
                        .map(s -> new StatementView(s.getMemberId(), s.getContent()))
                        .toList()
                : List.of();
        long unreadCount = Math.max(0, trial.getLastSeq() - requestingMember.getReadSeq());
        return ResponseEntity.ok(new TrialStateResponse(
                trial.getId(), trial.getIssueTitle(), trial.getStatus(), members, statements, unreadCount));
    }

    private UUID memberId(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }

    @ExceptionHandler(TrialNotFoundException.class)
    public ResponseEntity<Void> handleNotFound() {
        return ResponseEntity.notFound().build();
    }

    @ExceptionHandler(TrialConflictException.class)
    public ResponseEntity<Void> handleConflict() {
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }
}
