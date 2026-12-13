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
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** contracts/api.md — REST surface for trial create/join/cancel + state fetch. */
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

    public record CreateTrialRequest(String issueTitle, String nickname, UUID memberId) {
    }

    public record CreateTrialResponse(UUID trialId, String inviteLink) {
    }

    public record JoinTrialRequest(String nickname, UUID memberId) {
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

    public record ReadyRequest(UUID memberId) {
    }

    public record SubmitStatementRequest(UUID memberId, String content) {
    }

    public record SubmitStatementResponse(boolean revealed, List<StatementView> statements) {
    }

    @PostMapping
    public ResponseEntity<CreateTrialResponse> create(@RequestBody CreateTrialRequest request) {
        Trial trial = trialService.create(request.issueTitle(), request.memberId(), request.nickname());
        String inviteLink = "/trials/" + trial.getId() + "/join?token=" + trial.getInviteToken();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CreateTrialResponse(trial.getId(), inviteLink));
    }

    @PostMapping("/{trialId}/join")
    public ResponseEntity<Void> join(@PathVariable UUID trialId, @RequestBody JoinTrialRequest request) {
        trialService.join(trialId, request.memberId(), request.nickname());
        return ResponseEntity.ok().build();
    }

    @PostMapping("/{trialId}/cancel")
    public ResponseEntity<Void> cancel(@PathVariable UUID trialId) {
        trialService.cancel(trialId);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/{trialId}/ready")
    public ResponseEntity<Void> ready(@PathVariable UUID trialId, @RequestBody ReadyRequest request) {
        trialService.ready(trialId, request.memberId());
        return ResponseEntity.ok().build();
    }

    @PostMapping("/{trialId}/statements")
    public ResponseEntity<SubmitStatementResponse> submitStatement(
            @PathVariable UUID trialId, @RequestBody SubmitStatementRequest request) {
        StatementSubmissionResult result = statementService.submit(trialId, request.memberId(), request.content());
        return ResponseEntity.ok(new SubmitStatementResponse(result.revealed(), result.statements()));
    }

    /** contracts/unread-tracking-api.md — memberId is required since unreadCount is per-member. */
    @GetMapping("/{trialId}")
    public ResponseEntity<TrialStateResponse> get(@PathVariable UUID trialId, @RequestParam UUID memberId) {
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

    @ExceptionHandler(TrialNotFoundException.class)
    public ResponseEntity<Void> handleNotFound() {
        return ResponseEntity.notFound().build();
    }

    @ExceptionHandler(TrialConflictException.class)
    public ResponseEntity<Void> handleConflict() {
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }
}
