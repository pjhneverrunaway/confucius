package com.pjh.confucius.trial.web;

import com.pjh.confucius.trial.domain.trial.Trial;
import com.pjh.confucius.trial.service.statement.StatementService;
import com.pjh.confucius.trial.service.statement.dto.SubmitStatementCommand;
import com.pjh.confucius.trial.service.trial.TrialService;
import com.pjh.confucius.trial.service.trial.dto.CreateTrialCommand;
import com.pjh.confucius.trial.service.trial.dto.JoinTrialCommand;
import com.pjh.confucius.trial.web.dto.statement.SubmitStatementRequest;
import com.pjh.confucius.trial.web.dto.trial.CreateTrialRequest;
import com.pjh.confucius.trial.web.dto.trial.CreateTrialResponse;
import com.pjh.confucius.trial.web.dto.trial.JoinTrialRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * contracts/api.md — REST surface for trial create/join/cancel/ready/
 * submit-statement. As of 004-auth, memberId is derived from the
 * authenticated session instead of a client-supplied request field
 * (004-auth research.md §10) — every endpoint below now requires an
 * active session (SecurityConfig). There is deliberately no state-fetch
 * endpoint (no `GET /api/trials/{trialId}`) — status, membership, and
 * statement content are all carried by the WebSocket transcript feed, a
 * client's one source for trial state (005-code-structure-refactor
 * FR-007/FR-010).
 */
@RestController
@RequestMapping("/api/trials")
@RequiredArgsConstructor
public class TrialController {

    private final TrialService trialService;
    private final StatementService statementService;

    @PostMapping
    public ResponseEntity<CreateTrialResponse> create(
            @Valid @RequestBody CreateTrialRequest request, Authentication authentication) {
        Trial trial = trialService.create(
                new CreateTrialCommand(request.issueTitle(), memberId(authentication), request.nickname()));

        String inviteLink = "/trials/" + trial.getId() + "/join?token=" + trial.getInviteToken();

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CreateTrialResponse(trial.getId(), inviteLink));
    }

    @PostMapping("/{trialId}/join")
    public ResponseEntity<Void> join(
            @PathVariable UUID trialId, @Valid @RequestBody JoinTrialRequest request, Authentication authentication) {
        trialService.join(new JoinTrialCommand(trialId, memberId(authentication), request.nickname()));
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
    public ResponseEntity<Void> submitStatement(
            @PathVariable UUID trialId,
            @Valid @RequestBody SubmitStatementRequest request,
            Authentication authentication) {
        statementService.submit(new SubmitStatementCommand(trialId, memberId(authentication), request.content()));
        return ResponseEntity.ok().build();
    }

    private UUID memberId(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
