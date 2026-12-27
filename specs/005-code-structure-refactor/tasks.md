---

description: "Task list for Code Structure Refactor implementation"
---

# Tasks: Code Structure Refactor

**Input**: Design documents from `/specs/005-code-structure-refactor/`

**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/trial-api-changes.md, quickstart.md

**Tests**: Not included as new tasks — no new user-facing behavior is
introduced (spec.md FR-006), so the existing automated suite is updated
in place (import paths, the one assertion FR-007 requires removing) and
re-run, rather than new contract/integration tests being authored from
scratch (see Polish phase).

**Organization**: Tasks are grouped by user story in the order that
minimizes rework: User Story 1 (P1) and the P2 stories (2, 4, 5) finish
their logic changes with every file still in its *current* package
location; User Story 3 (P3) — the big mechanical `domain/web/service`
reorganization — runs last precisely because it physically relocates
files every earlier story already edited in place, and would have to be
redone if sequenced first. This ordering is an implementation-sequencing
choice, not a reprioritization — spec.md's priorities (P1 > P2 > P3)
still reflect each story's independent value.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no unmet dependency)
- **[Story]**: Which user story this task belongs to (US1, US2, US3, US4, US5)
- All paths are under the existing single Gradle project, package
  `com.pjh.confucius` (plan.md Project Structure)

---

## Phase 1: Setup

Not applicable — this refactor introduces no new dependency, build
config, or environment setup (plan.md Technical Context: Lombok is
already a project dependency). No tasks in this phase.

## Phase 2: Foundational (Blocking Prerequisites)

Not applicable — User Stories 1, 2, 4, and 5 touch disjoint files and
have no shared blocking prerequisite; User Story 3 depends on all four
(see Organization above), which is captured as a phase-ordering
decision below, not a separate foundational task. No tasks in this
phase.

---

## Phase 3: User Story 1 - Every system message flows through one outbox path (Priority: P1)

**Goal**: `StatementService.submit()` publishes `STATEMENT_SUBMITTED`/
`STATEMENTS_REVEALED` through the transactional outbox
(`SystemMessageService.append(...)`) instead of a direct
`SimpMessagingTemplate` push; `SystemMessageRequestProducer` is removed.

**Independent Test**: Submit both members' statements for a trial;
confirm the resulting outbox events are recorded in the same
transaction as the `Statement` insert / `Trial.status = REVEALED`
update, with no direct WebSocket send anywhere in `StatementService`
(spec.md US1 Acceptance Scenarios).

### Implementation for User Story 1

- [X] T001 [US1] Add `STATEMENT_SUBMITTED` and `STATEMENTS_REVEALED`
  values to the enum in
  `src/main/java/com/pjh/confucius/systemmessage/SystemMessageType.java`
- [X] T002 [US1] Inline `SystemMessageRequestProducer`'s outbox-row-write
  body (construct a `SystemMessageRequested`, serialize it, save a new
  `OutboxEvent`) directly into `append(...)` in
  `src/main/java/com/pjh/confucius/systemmessage/SystemMessageService.java`;
  inject `OutboxEventRepository` and `ObjectMapper` directly; apply
  `@RequiredArgsConstructor` (research.md §1) (depends on: T001)
- [X] T003 [US1] Delete
  `src/main/java/com/pjh/confucius/message/SystemMessageRequestProducer.java`
  (depends on: T002)
- [X] T004 [P] [US1] Fix the stale javadoc on the `transcriptKafkaTemplate`
  bean in
  `src/main/java/com/pjh/confucius/platform/kafka/KafkaStreamsConfig.java` —
  remove the now-incorrect "Used by `SystemMessageRequestProducer`"
  reference, keep only `NonceEvictionRequestProducer` (depends on: T003)
- [X] T005 [P] [US1] Fix the stale comment in
  `src/main/java/com/pjh/confucius/message/NonceEvictionRequestProducer.java`
  that names `SystemMessageRequestProducer` — update it to name
  `SystemMessageService` instead (depends on: T003)
- [X] T006 [US1] Rewrite `submit(...)` in
  `src/main/java/com/pjh/confucius/statement/StatementService.java`:
  remove the `SimpMessagingTemplate` field and the private
  `RevealedEvent` record; inject `SystemMessageService`; when the
  statement just saved is the first of the two
  (`statements.size() < 2`), call
  `systemMessageService.append(trialId, SystemMessageType.STATEMENT_SUBMITTED, Map.of("memberId", memberId))`;
  when it's the second, set `trial.setStatus(Trial.Status.REVEALED)`
  and call
  `systemMessageService.append(trialId, SystemMessageType.STATEMENTS_REVEALED, Map.of("statements", views))`
  (depends on: T001, T002)

**Checkpoint**: `./gradlew compileJava compileTestJava` succeeds;
quickstart.md steps 1–2 verified.

---

## Phase 4: User Story 2 - Trial enforces its own membership limit (Priority: P2)

**Goal**: The "at most two members" rule lives on `Trial`, not inlined
in `TrialService.join()`.

**Independent Test**: Attempt to join a trial that already has two
members and confirm the same conflict response as before; confirm
`TrialService.join()` delegates to a `Trial` method (spec.md US2
Acceptance Scenarios).

### Implementation for User Story 2

- [X] T007 [US2] Add `assertCanAcceptNewMember(int currentMemberCount)`
  to `src/main/java/com/pjh/confucius/trial/Trial.java`, throwing
  `TrialConflictException("Trial already has two members")` if
  `currentMemberCount >= 2` (research.md §2)
- [X] T008 [US2] In
  `src/main/java/com/pjh/confucius/trial/TrialService.java`'s `join(...)`,
  replace `if (members.size() >= 2) throw ...` with
  `trial.assertCanAcceptNewMember(members.size());` (depends on: T007)

**Checkpoint**: `./gradlew compileJava compileTestJava` succeeds;
quickstart.md step 3 verified.

---

## Phase 5: User Story 4 - Statement content isn't fetched twice (Priority: P2)

**Goal**: `TrialController.get()` no longer independently queries
`StatementRepository` to build `TrialStateResponse.statements`, since
`STATEMENTS_REVEALED` (User Story 1) already carries that content
through the transcript.

**Independent Test**: Call `GET /api/trials/{trialId}` after a reveal
and confirm the response has no `statements` field, while a WebSocket
subscriber still receives the full content via `STATEMENTS_REVEALED`
(spec.md US4 Acceptance Scenarios; contracts/trial-api-changes.md).

### Implementation for User Story 4

- [X] T009 [US4] Remove the `statements` field from
  `TrialController.TrialStateResponse` and the
  `statementRepository.findByTrial_Id(...)`-based block that builds it,
  in `get(...)` in
  `src/main/java/com/pjh/confucius/trial/TrialController.java`
  (depends on: T006 — the content removed here must already be
  reachable via `STATEMENTS_REVEALED` before this lands)
- [X] T010 [US4] Remove the now-unused `StatementRepository` field and
  constructor parameter from `TrialController` if nothing else in the
  class still needs it (depends on: T009)

**Checkpoint**: `./gradlew compileJava compileTestJava` succeeds;
quickstart.md step 4 verified.

---

## Phase 6: User Story 5 - TrialMember lives with the aggregate it belongs to (Priority: P2)

**Goal**: `TrialMember`, `TrialMemberId`, and `TrialMemberRepository`
move from `member/` to `trial/domain/`.

**Independent Test**: `member/` contains only `Member`-related code
afterward; `trial/domain/` contains `TrialMember`, `TrialMemberId`,
`TrialMemberRepository`; full suite compiles and passes with only
import-path changes (spec.md US5 Acceptance Scenarios).

### Implementation for User Story 5

- [X] T011 [P] [US5] Move
  `src/main/java/com/pjh/confucius/member/TrialMember.java` to
  `src/main/java/com/pjh/confucius/trial/domain/TrialMember.java`,
  updating its package declaration to `com.pjh.confucius.trial.domain`
- [X] T012 [P] [US5] Move
  `src/main/java/com/pjh/confucius/member/TrialMemberId.java` to
  `src/main/java/com/pjh/confucius/trial/domain/TrialMemberId.java`,
  updating its package declaration
- [X] T013 [US5] Move
  `src/main/java/com/pjh/confucius/member/TrialMemberRepository.java` to
  `src/main/java/com/pjh/confucius/trial/domain/TrialMemberRepository.java`,
  updating its package declaration (depends on: T011, T012)
- [X] T014 [US5] Update every import of the old
  `com.pjh.confucius.member.TrialMember`/`TrialMemberId`/
  `TrialMemberRepository` path to `com.pjh.confucius.trial.domain` in:
  `src/main/java/com/pjh/confucius/trial/TrialService.java`,
  `src/main/java/com/pjh/confucius/trial/TrialController.java`,
  `src/main/java/com/pjh/confucius/readstate/ReadSeqFlushScheduler.java`,
  `src/test/java/com/pjh/confucius/trial/ReadSeqFlushIT.java`,
  `src/test/java/com/pjh/confucius/trial/TrialControllerUnreadCountIT.java`,
  `src/test/java/com/pjh/confucius/message/UnreadTrackingIT.java`
  (depends on: T011, T012, T013)

**Checkpoint**: `./gradlew compileJava compileTestJava` succeeds; full
test suite passes; quickstart.md step 5 verified.

---

## Phase 7: User Story 3 - Every module follows one layered package convention (Priority: P3)

**Goal**: `auth/`, `trial/`, `statement/`, `member/` all converge on
`domain/` (entity + repository), `web/` (controller + `dto/`),
`service/` (business logic + its own `dto/` + `exception/`); every
touched service/controller uses `@RequiredArgsConstructor`; every
touched entity's trivial no-arg constructor becomes
`@NoArgsConstructor(access = AccessLevel.PROTECTED)`.

**Independent Test**: Directory listing of each module shows the
`domain/web/service` split; no hand-written DI constructor remains in
`TrialService`/`TrialController`/`StatementService`; `auth/controller/`
no longer exists (spec.md US3 Acceptance Scenarios).

**Note**: This phase physically relocates files that Phases 3–6 already
edited in place — it depends on all of T001–T014 being complete so the
content being moved is final, not still in flux.

### Implementation for User Story 3

- [X] T015 [US3] Rename `src/main/java/com/pjh/confucius/auth/controller/`
  to `src/main/java/com/pjh/confucius/auth/web/` (including its `dto/`
  subfolder), updating the package declaration of every file moved and
  every import referencing the old `auth.controller`/`auth.controller.dto`
  paths (at minimum
  `src/test/java/com/pjh/confucius/auth/RegistrationVerificationIT.java`,
  `src/test/java/com/pjh/confucius/auth/LoginSingleSessionIT.java`)
- [X] T016 [P] [US3] Move
  `src/main/java/com/pjh/confucius/trial/Trial.java` to
  `src/main/java/com/pjh/confucius/trial/domain/Trial.java`; replace
  `protected Trial() {}` with
  `@NoArgsConstructor(access = AccessLevel.PROTECTED)`; keep the private
  `Trial(String, String)` factory constructor hand-written (research.md
  §3) (depends on: T007)
- [X] T017 [P] [US3] Move
  `src/main/java/com/pjh/confucius/trial/TrialRepository.java` to
  `src/main/java/com/pjh/confucius/trial/domain/TrialRepository.java`
- [X] T018 [US3] Move
  `src/main/java/com/pjh/confucius/trial/TrialController.java` to
  `src/main/java/com/pjh/confucius/trial/web/TrialController.java`;
  apply `@RequiredArgsConstructor` (depends on: T009, T010, T016, T017)
- [X] T019 [P] [US3] Extract `TrialController`'s inline nested DTO
  records (`CreateTrialRequest`, `CreateTrialResponse`,
  `JoinTrialRequest`, `MemberView`, `TrialStateResponse`,
  `SubmitStatementRequest`, `SubmitStatementResponse`) into individual
  files under
  `src/main/java/com/pjh/confucius/trial/web/dto/` (depends on: T018)
- [X] T020 [US3] Move
  `src/main/java/com/pjh/confucius/trial/TrialService.java` to
  `src/main/java/com/pjh/confucius/trial/service/TrialService.java`;
  apply `@RequiredArgsConstructor` (depends on: T008, T016, T017)
- [X] T021 [P] [US3] Move
  `src/main/java/com/pjh/confucius/trial/TrialConflictException.java`
  and
  `src/main/java/com/pjh/confucius/trial/TrialNotFoundException.java`
  to `src/main/java/com/pjh/confucius/trial/service/exception/`
- [X] T022 [P] [US3] Move
  `src/main/java/com/pjh/confucius/statement/Statement.java` to
  `src/main/java/com/pjh/confucius/statement/domain/Statement.java`;
  replace `protected Statement() {}` with
  `@NoArgsConstructor(access = AccessLevel.PROTECTED)`; keep the private
  `Statement(Trial, UUID, String)` factory constructor hand-written
  (research.md §3)
- [X] T023 [P] [US3] Move
  `src/main/java/com/pjh/confucius/statement/StatementRepository.java`
  to
  `src/main/java/com/pjh/confucius/statement/domain/StatementRepository.java`
- [X] T024 [US3] Move
  `src/main/java/com/pjh/confucius/statement/StatementService.java` to
  `src/main/java/com/pjh/confucius/statement/service/StatementService.java`;
  apply `@RequiredArgsConstructor` (depends on: T006, T022, T023)
- [X] T025 [P] [US3] Move
  `src/main/java/com/pjh/confucius/statement/StatementView.java` and
  `src/main/java/com/pjh/confucius/statement/StatementSubmissionResult.java`
  to `src/main/java/com/pjh/confucius/statement/service/dto/`
- [X] T026 [P] [US3] Move
  `src/main/java/com/pjh/confucius/member/Member.java` to
  `src/main/java/com/pjh/confucius/member/domain/Member.java`; replace
  `protected Member() {}` with
  `@NoArgsConstructor(access = AccessLevel.PROTECTED)`; keep the private
  `Member(String, String)` factory constructor hand-written (research.md
  §3)
- [X] T027 [P] [US3] Move
  `src/main/java/com/pjh/confucius/member/MemberRepository.java` to
  `src/main/java/com/pjh/confucius/member/domain/MemberRepository.java`
- [X] T028 [US3] Update every remaining import across `src/main/java`
  and `src/test/java` referencing the old flat paths for `Trial`,
  `TrialRepository`, `TrialController`, `TrialService`,
  `TrialConflictException`, `TrialNotFoundException`, `Statement`,
  `StatementRepository`, `StatementService`, `StatementView`,
  `StatementSubmissionResult`, `Member`, `MemberRepository` to their new
  `domain`/`web`/`service` package paths — at minimum
  `src/main/java/com/pjh/confucius/auth/controller/AuthController.java`'s
  (now `auth/web/`) `Member` import,
  `src/main/java/com/pjh/confucius/auth/service/AuthService.java`,
  `src/main/java/com/pjh/confucius/auth/service/MemberUserDetailsService.java`,
  `src/main/java/com/pjh/confucius/readstate/LastSeqUpdateListener.java`,
  `src/test/java/com/pjh/confucius/test/AuthTestSupport.java`,
  `src/test/java/com/pjh/confucius/trial/TrialControllerAuthIT.java`,
  `src/test/java/com/pjh/confucius/trial/TrialControllerUnreadCountIT.java`,
  `src/test/java/com/pjh/confucius/trial/ReadSeqFlushIT.java`,
  `src/test/java/com/pjh/confucius/auth/LoginSingleSessionIT.java`,
  `src/test/java/com/pjh/confucius/message/UnreadTrackingIT.java`,
  `src/test/java/com/pjh/confucius/platform/websocket/HttpSessionDestructionIT.java`,
  `src/test/java/com/pjh/confucius/platform/websocket/SingleSessionWebSocketIT.java`
  (depends on: T015–T027)

**Checkpoint**: `./gradlew compileJava compileTestJava` succeeds;
quickstart.md step 6 verified.

---

## Phase 8: Polish & Cross-Cutting Concerns

- [X] T029 Run the full quickstart.md validation scenario list (steps
  1–7) end to end
- [X] T030 Run
  `./gradlew test --tests "com.pjh.confucius.trial.*" --tests "com.pjh.confucius.statement.*" --tests "com.pjh.confucius.auth.*" --tests "com.pjh.confucius.systemmessage.*" --tests "com.pjh.confucius.message.*"`
  and confirm all green, with the only expected diffs being updated
  import paths and the one assertion removed for FR-007 (SC-003)
- [X] T031 [US4] Review finding (post-implementation): remove
  `SubmitStatementResponse`'s `statements` field — no consumer builds UI
  state from a POST response body instead of the WebSocket transcript it
  already subscribes to for every other system message (spec.md FR-007
  extended). Then, since the remaining `revealed` field had no consumer
  either, drop the response body entirely —
  `TrialController.submitStatement()` returns `ResponseEntity<Void>`,
  matching `join`/`cancel`/`ready`; `StatementService.submit()` returns
  `void`; `StatementSubmissionResult` and `SubmitStatementResponse` are
  deleted (contracts/trial-api-changes.md)
- [X] T032 [US3] Review finding (post-implementation): migrate
  `TrialNotFoundException`/`TrialConflictException` from plain
  `RuntimeException` to `platform/web/ApiException`, so they're handled
  by the existing `GlobalExceptionHandler` instead of two per-controller
  `@ExceptionHandler` methods duplicated in `TrialController` — the same
  mechanism `auth`'s domain exceptions already use. Status codes
  unchanged (404/409); error response body changes from empty to
  `ErrorResponse` (`{"error": "TRIAL_NOT_FOUND"}` /
  `{"error": "TRIAL_CONFLICT"}`) (spec.md FR-009,
  contracts/trial-api-changes.md)
- [X] T033 [US4] Review finding (post-implementation): remove
  `GET /api/trials/{trialId}` entirely — `status`/`members`/
  `unreadCount` are all derivable from the same WebSocket transcript
  feed every other piece of trial state comes from, so a REST-polled
  snapshot has no consumer any more than the statement content removed
  in T031 did. Deleted `TrialController.get()`,
  `TrialService.findOrThrow(UUID)`, `TrialStateResponse`, `MemberView`,
  and `TrialController`'s now-unused `TrialMemberRepository`
  dependency; deleted `TrialControllerUnreadCountIT` (no remaining
  surface to test unread-count against — repository-level seq-advance
  coverage stays in `ReadSeqFlushIT`); reworked
  `TrialControllerAuthIT`'s attribution test to assert via
  `TrialMemberRepository` directly instead of the removed endpoint
  (spec.md FR-010, contracts/trial-api-changes.md)
- [X] T034 [US3] Review finding (post-implementation): `trial/web/dto/`'s
  request records (`CreateTrialRequest`, `JoinTrialRequest`,
  `SubmitStatementRequest`) had zero Bean Validation annotations,
  inconsistent with `auth/web/dto/`'s established `@NotBlank`/`@Size`/
  `@Valid` convention. Added `@NotBlank @Size(max = 255)` to
  `issueTitle`/`nickname` (matching the `VARCHAR(255)` columns in
  `001-foundational-trial-tables.sql`) and `@NotBlank` to `content`
  (matching the unbounded `TEXT` column — no `@Size`); added `@Valid` to
  every `@RequestBody` parameter in `TrialController`. Also deleted
  `TrialControllerAuthIT.trialIsAttributedToTheAuthenticatedMemberEvenIfABogusMemberIdIsSentInTheBody`
  — structurally meaningless, since `CreateTrialRequest` has no
  `memberId` field for a client to even attempt setting, and
  `TrialController.create()` visibly derives `memberId` only from
  `Authentication`, never the request body; stripped the test class
  down to its one remaining, actually meaningful test
  (`creatingATrialWithoutASessionIsRejected`)
- [X] T035 [US3] Review finding (post-implementation): narrow
  `trial.issue_title` from `VARCHAR(255)` to `VARCHAR(50)` and
  `trial_member.nickname` from `VARCHAR(255)` to `VARCHAR(16)` — both
  were the generic default from `001-trial-lifecycle`'s foundational
  migration, never a reasoned limit; matching `@Size` tightened on
  `CreateTrialRequest`/`JoinTrialRequest`
  (`005-code-structure-refactor/001-narrow-issue-title-and-nickname.sql`).
  Give `statement` a `(trial_id, member_id)` composite primary key,
  dropping the unused surrogate `id` column and the now-redundant
  `uk_statement_trial_member` constraint — nothing ever read
  `statement.id`, and the composite key already enforced the same
  uniqueness; matches `trial_member`'s existing key shape exactly: new
  `StatementId` embeddable, `Statement.id` becomes `@EmbeddedId`,
  `StatementRepository` keyed by `StatementId` instead of `UUID`
  (`005-code-structure-refactor/002-statement-composite-key.sql`).
  `CURRENT_SCHEMA.sql` updated to match (spec.md FR-014)
- [X] T036 [US3] Review finding (post-implementation): merge the
  standalone `statement/` module into `trial/` (a `Statement` has no
  existence outside the `Trial` aggregate it belongs to), and split
  `trial/domain/`, `trial/service/`, and `trial/web/dto/` further by
  feature instead of one flat folder per layer:
  `trial/domain/{trial,trialmember,statement}/`,
  `trial/service/{trial,statement}/` (+ `trial/`'s own `exception/`,
  `statement/`'s own `dto/`), `trial/web/dto/{trial,statement}/`.
  `TrialController` stays a single, un-nested class at `trial/web/` —
  it genuinely serves both features (create/join/cancel/ready plus
  submit-statement) through one REST resource, so splitting it into two
  controller classes would misrepresent that as two independent
  resources; only its DTOs split by feature. `TrialConflictException`/
  `TrialNotFoundException` stay as one shared pair under
  `trial/service/trial/exception/` rather than being duplicated per
  feature — `StatementService` already reused them before this change
  and continues to, via a plain cross-feature import; they originate
  from `Trial`'s own domain logic, not from `Statement`'s (spec.md
  FR-005)
- [X] T037 [US3] Review finding (post-implementation): introduce
  `*Command` records for service methods with 3+ params, or same-type
  params that could be silently swapped at a call site with nothing to
  catch it at compile time — `TrialService.create()`/`join()`'s two
  `String` params (`issueTitle`/`creatorNickname`,
  `inviteeNickname`/no same-type risk but 3 params) and
  `StatementService.submit()`'s 3 params. Threshold-based, not blanket:
  `TrialService.cancel(UUID trialId)` and
  `TrialService.ready(UUID trialId, UUID memberId)` keep plain
  primitives. New `CreateTrialCommand`/`JoinTrialCommand`
  (`trial/service/trial/dto/`), `SubmitStatementCommand`
  (`trial/service/statement/dto/`) (spec.md FR-012)
- [X] T038 [US3] Review finding (post-implementation): remove
  `@JsonIgnore` from `Statement.trial` and `TrialMember.trial` — it
  guarded against accidentally serializing a lazy Hibernate proxy if an
  entity were ever returned directly from a controller, but entities
  are never returned directly in this codebase (every response maps
  through a dedicated DTO), so the guard had nothing to protect against
  (spec.md FR-013)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup / Foundational**: N/A, no tasks.
- **User Story 1 (Phase 3)**: No dependency on other stories — can
  start immediately.
- **User Story 2 (Phase 4)**: No dependency on other stories — can run
  in parallel with Phase 3.
- **User Story 4 (Phase 5)**: Depends on User Story 1 (T006) — the
  content it stops duplicating must already be carried by
  `STATEMENTS_REVEALED`.
- **User Story 5 (Phase 6)**: No dependency on other stories — can run
  in parallel with Phases 3–5.
- **User Story 3 (Phase 7)**: Depends on Phases 3–6 all being complete
  (T001–T014) — it relocates files those phases already finalized in
  place.
- **Polish (Phase 8)**: Depends on Phase 7.

### Parallel Opportunities

- Phases 3, 4, and 6 (User Stories 1, 2, 5) can be worked in parallel —
  disjoint files.
- Within Phase 7, every `[P]`-marked task (the per-entity/per-repository
  moves: T016/T017, T021, T022/T023, T025, T026/T027) can run in
  parallel with each other; T028 (the project-wide import sweep) must
  run last since it depends on every move being finished.

## Implementation Strategy

### Incremental Delivery

1. Phases 3, 4, 6 (US1, US2, US5) in any order or in parallel — each
   independently testable and independently valuable on its own.
2. Phase 5 (US4) once Phase 3 is done.
3. Phase 7 (US3) once Phases 3–6 are all done — the mechanical
   reorganization pass across everything.
4. Phase 8 — full regression, confirming SC-003 end to end.
