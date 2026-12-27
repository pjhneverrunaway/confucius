# Data Model: Code Structure Refactor

No persisted schema changes (spec.md FR-006) — no new table, column, or
Liquibase changeset. This document records the one behavioral addition
to an existing entity and the package relocations that affect where
entities physically live, not what they contain.

## Trial

**Location**: `com.pjh.confucius.trial.Trial` → `com.pjh.confucius.trial.domain.Trial`
(package move only; no column change).

**New method**: `assertCanAcceptNewMember(int currentMemberCount)` —
throws `TrialConflictException` if `currentMemberCount >= 2`. Replaces
the equivalent inline check previously in `TrialService.join()`
(research.md §2). No new field backs this method; it validates the
existing `trial_member` row count, computed the same way it always was
(`trialMemberRepository.findByTrialId(trialId).size()`).

**Constructor change**: `protected Trial() {}` (JPA no-arg) becomes
Lombok `@NoArgsConstructor(access = AccessLevel.PROTECTED)`. The
private `Trial(String issueTitle, String inviteToken)` factory
constructor behind `Trial.create(...)` stays hand-written (research.md
§3 — it derives `status`/`createdAt`, not pure field assignment).

## TrialMember / TrialMemberId / TrialMemberRepository

**Location**: `com.pjh.confucius.member.TrialMember` →
`com.pjh.confucius.trial.domain.TrialMember` (and likewise for
`TrialMemberId`, `TrialMemberRepository`) — package move only, driven by
aggregate-boundary correction (research.md §5), not a field or
relationship change. The `@ManyToOne` association to `Trial` and the
`@EmbeddedId TrialMemberId` composite key are unchanged.

**Constructor change**: `protected TrialMember() {}` becomes Lombok
`@NoArgsConstructor(access = AccessLevel.PROTECTED)`. The private
`TrialMember(Trial, UUID, String, Role)` factory constructor behind
`TrialMember.creator(...)`/`TrialMember.invitee(...)` stays hand-written
(derives `id`/`joinedAt`).

## Statement

**Location**: `com.pjh.confucius.statement.Statement` →
`com.pjh.confucius.statement.domain.Statement` (package move only).

**Constructor change**: `protected Statement() {}` becomes Lombok
`@NoArgsConstructor(access = AccessLevel.PROTECTED)`. The private
`Statement(Trial, UUID, String)` factory constructor behind
`Statement.create(...)` stays hand-written (derives `submittedAt`).

## Member

**Location**: `com.pjh.confucius.member.Member` →
`com.pjh.confucius.member.domain.Member` (package move only — no change
to this refactor's handling of `Member`'s existing nullable
`verificationCode`/`verificationCodeExpiresAt` fields, which `004-auth`
already settled).

## StatementView / StatementSubmissionResult

Not entities — `StatementService.submit()`'s return shape, moved to
`com.pjh.confucius.statement.service.dto` (research.md §4's
`service/dto/` vs. `web/dto/` distinction). No field change.

## TrialStateResponse (web-layer response, not an entity)

Loses its `statements` field (spec.md FR-007/User Story 4) — the one
response-shape change this refactor makes; tracked in
`contracts/trial-api-changes.md`, not here, since it's a wire contract,
not a persisted entity.
