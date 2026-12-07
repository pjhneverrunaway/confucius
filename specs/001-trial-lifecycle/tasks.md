---

description: "Task list for Trial Lifecycle implementation"
---

# Tasks: Trial Lifecycle

**Input**: Design documents from `/specs/001-trial-lifecycle/`

**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/api.md, quickstart.md

**Tests**: Not included — not explicitly requested in spec.md, and no TDD approach was requested. `quickstart.md` validation (Polish phase) is the acceptance mechanism for this feature.

**Organization**: Tasks are grouped by user story (spec.md priorities) so each can be implemented and tested independently.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no unmet dependency)
- **[Story]**: Which user story this task belongs to (US1–US4)
- All paths are under the existing single Gradle project, package
  `com.pjh.confucius` (plan.md Project Structure)

---

## Phase 1: Setup

**Purpose**: Project skeleton and dependencies — no entities yet.

- [X] T001 Create the package skeleton under `src/main/java/com/pjh/confucius/`:
  `trial/`, `member/`, `statement/`, `systemmessage/`, `chat/`, `verdict/`,
  `platform/websocket/` (plan.md Project Structure)
- [X] T002 Add dependencies to `build.gradle`: `spring-boot-starter-web`,
  `spring-boot-starter-websocket`, `spring-boot-starter-data-jpa`, PostgreSQL
  JDBC driver — **no Liquibase dependency** (plan.md Technical Context;
  research.md §5)

**Checkpoint**: Project compiles with no entities yet.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core infrastructure every user story needs. No story work starts before this is done.

- [X] T003 Create the Liquibase master changelog skeleton at
  `src/main/resources/db/changelog/db.changelog-master.yaml`, ready to
  `include` per-feature changeset files (plan.md Project Structure;
  research.md §5 — Liquibase is only ever run via the `liquibase/liquibase`
  Docker image, never as an app dependency)
- [X] T004 [P] In `src/main/resources/application.yaml`, set
  `spring.jpa.hibernate.ddl-auto=validate` and configure the PostgreSQL
  datasource (research.md §5 — Liquibase is the sole schema owner;
  Hibernate only validates)
- [X] T005 Create `Trial` entity in `src/main/java/com/pjh/confucius/trial/Trial.java`
  with `issueTitle`, `inviteToken`, and `createdAt`, citing data-model.md
  `Trial.status` (enum `WAITING_FOR_SECOND_MEMBER`, `WAITING_FOR_READY`,
  `STATEMENTS_PENDING`, `REVEALED`, `JUDGED` — forward-only, no `CANCELLED`
  value per data-model.md's Cancel note) and `Trial.inviteToken` (unique)
- [X] T006 [P] Create `TrialMember` entity in
  `src/main/java/com/pjh/confucius/member/TrialMember.java`, citing
  data-model.md `TrialMember.role` (enum `CREATOR`, `INVITEE`) and
  `TrialMember.readyAt` (nullable until readiness confirmed)
- [X] T007 Write the Liquibase changeset for the `trial` and `trial_member`
  tables in `src/main/resources/db/changelog/001-trial-lifecycle/001-foundational-trial-tables.sql`
  (unique constraint on `trial.invite_token`; the "at most 2 `TrialMember`
  rows per `trialId`" rule from data-model.md's `TrialMember` constraint is
  enforced at the service layer, not the DB), and add its `include` to
  `db.changelog-master.yaml` (depends on: T003, T005, T006)
- [X] T008 Create `TrialRepository` in
  `src/main/java/com/pjh/confucius/trial/TrialRepository.java` (depends on: T005)
- [X] T009 [P] Create `TrialMemberRepository` in
  `src/main/java/com/pjh/confucius/member/TrialMemberRepository.java`
  (depends on: T006)
- [X] T010 Configure the STOMP WebSocket endpoint and message broker in
  `src/main/java/com/pjh/confucius/platform/websocket/WebSocketConfig.java`
  per contracts/api.md (`/ws` connect endpoint, `/topic` broker prefix for
  `/topic/trials/{trialId}` subscriptions, `/app` application-destination
  prefix) — infrastructure only, lives in `platform/`, not a business
  package (research.md §6)

**Checkpoint**: Foundation ready — user story implementation can begin.

---

## Phase 3: User Story 1 - Create Trial & Join (Priority: P1) 🎯 MVP

**Goal**: A member creates a trial and receives an invite link; the invited
member joins via that link, bringing the trial to exactly two members, with
a system message on each entry; the creator can cancel while still waiting
for the second member.

**Independent Test**: Create a trial, share the invite link, have a second
user join through it, and verify the trial has exactly two members with
join system-messages recorded (spec.md US1).

### Implementation for User Story 1

- [X] T011 [P] [US1] Create `SystemMessage` entity in
  `src/main/java/com/pjh/confucius/systemmessage/SystemMessage.java`, citing
  data-model.md `SystemMessage.seq` (per-`trialId` monotonic, DB-assigned,
  unique on `(trialId, seq)` — ordering must not rely on `id` or
  `createdAt`) and `SystemMessage.type` (enum `MEMBER_JOINED`,
  `MEMBER_READY`, `TRIAL_STARTED`, `VERDICT_REQUESTED`,
  `VERDICT_CONSENT_PENDING`, `VERDICT_PRODUCED`)
- [X] T012 [US1] Write the Liquibase changeset for the `system_message`
  table in `src/main/resources/db/changelog/001-trial-lifecycle/002-us1-system-message-table.sql`,
  including a unique index on `(trial_id, seq)` per data-model.md
  `SystemMessage.seq`, and add its `include` to `db.changelog-master.yaml`
  (depends on: T007, T011)
- [X] T013 [US1] Create `SystemMessageRepository` in
  `src/main/java/com/pjh/confucius/systemmessage/SystemMessageRepository.java`
  (depends on: T011)
- [X] T014 [US1] Create `SystemMessageService` in
  `src/main/java/com/pjh/confucius/systemmessage/SystemMessageService.java`:
  assigns the next `seq` per `trialId`, persists the message, and pushes it
  to `/topic/trials/{trialId}` (depends on: T013, T010)
- [X] T015 [US1] Implement `TrialService` create/join/cancel in
  `src/main/java/com/pjh/confucius/trial/TrialService.java`:
  `create()` persists the `Trial` (`status = WAITING_FOR_SECOND_MEMBER`) and
  the creator's `TrialMember` (`role = CREATOR`), emits `MEMBER_JOINED`;
  `join()` rejects (409) if a second `TrialMember` already exists per
  data-model.md's "at most 2" constraint, otherwise creates the invitee's
  `TrialMember` (`role = INVITEE`), moves `Trial.status` to
  `WAITING_FOR_READY`, and emits `MEMBER_JOINED`; `cancel()` hard-deletes the
  `Trial` row (cascading to its `TrialMember` and `SystemMessage` rows) only
  while `status = WAITING_FOR_SECOND_MEMBER`, per data-model.md's Trial
  Cancel note (depends on: T008, T009, T014)
- [X] T016 [US1] Implement `TrialController` in
  `src/main/java/com/pjh/confucius/trial/TrialController.java` with
  `POST /api/trials`, `POST /api/trials/{trialId}/join`,
  `POST /api/trials/{trialId}/cancel`, and `GET /api/trials/{trialId}`
  (status + members only, for now) per contracts/api.md (depends on: T015)

**Checkpoint**: User Story 1 is independently functional and testable
(quickstart.md steps 1, 2, 7).

---

## Phase 4: User Story 2 - Readiness Confirmation & Statement Submission (Priority: P1)

**Goal**: Once both seats are filled, both members confirm readiness, then
each submits a private statement; neither statement is visible until both
are submitted, at which point the trial reveals both simultaneously.

**Independent Test**: Given a trial already at two members (US1), have both
members press ready and submit statements, and verify both statements are
recorded as a distinct data type from chat messages, hidden until both
exist (spec.md US2).

### Implementation for User Story 2

- [X] T017 [P] [US2] Create `Statement` entity in
  `src/main/java/com/pjh/confucius/statement/Statement.java`, citing
  data-model.md's `Statement` constraint (exactly one `Statement` per
  `(trialId, memberId)`)
- [X] T018 [US2] Write the Liquibase changeset for the `statement` table in
  `src/main/resources/db/changelog/001-trial-lifecycle/003-us2-statement-table.sql`,
  with a unique constraint on `(trial_id, member_id)` per data-model.md's
  `Statement` constraint, and add its `include` to
  `db.changelog-master.yaml` (depends on: T012, T017)
- [X] T019 [US2] Create `StatementRepository` in
  `src/main/java/com/pjh/confucius/statement/StatementRepository.java`
  (depends on: T017)
- [X] T020 [US2] Implement `StatementService.submit()` in
  `src/main/java/com/pjh/confucius/statement/StatementService.java`:
  rejects (409) a second submission from the same member per
  data-model.md's `Statement` constraint; no read path returns either
  statement's content until both rows exist for the `trialId`
  (depends on: T019)
- [X] T021 [US2] Implement `TrialService.ready()` in
  `src/main/java/com/pjh/confucius/trial/TrialService.java`: records
  `TrialMember.readyAt` (data-model.md, nullable until confirmed), emits
  `MEMBER_READY`; once both members are ready, moves `Trial.status` to
  `STATEMENTS_PENDING` and emits `TRIAL_STARTED`
  (depends on: T015, T014)
- [X] T022 [US2] Wire the `STATEMENTS_PENDING` → `REVEALED` transition
  (data-model.md Trial State Machine) into `StatementService.submit()`:
  once both `Statement` rows exist for a `trialId`, move `Trial.status` to
  `REVEALED` and push both statements to `/topic/trials/{trialId}`
  (depends on: T020, T021, T010)
- [X] T023 [US2] Implement `TrialController`'s `ready` and `statements`
  endpoints, and extend `GET /api/trials/{trialId}` to include both
  statements only when `Trial.status = REVEALED`, per contracts/api.md
  (depends on: T022, T016)

**Checkpoint**: User Stories 1 and 2 both work independently
(quickstart.md steps 3, 4).

---

## Phase 5: User Story 3 - Verdict Request & AI Verdict (Priority: P1)

**Goal**: Either member can request a verdict; it requires the other
member's mutual consent before the full case history (both statements +
chat transcript) is sent to the AI judge, which returns a decision.

**Independent Test**: Given a trial with both statements submitted (US2),
one member requests a verdict, the other consents, and the request reaches
the `VerdictJudge` boundary correctly. Since `VerdictJudge` has no concrete
implementation in this feature (research.md §3), this verifies the
mutual-consent gate end-to-end rather than a real AI decision — matching
quickstart.md step 6.

### Implementation for User Story 3

- [ ] T024 [P] [US3] Create `ChatMessage` entity (schema only — no send
  endpoint yet, added in US4) in
  `src/main/java/com/pjh/confucius/chat/ChatMessage.java`, citing
  data-model.md `ChatMessage.seq` (per-`trialId` monotonic, unique on
  `(trialId, seq)`)
- [ ] T025 [P] [US3] Create `VerdictRequest` entity in
  `src/main/java/com/pjh/confucius/verdict/VerdictRequest.java`, citing
  data-model.md `VerdictRequest.consentStatus` (enum `PENDING`,
  `CONSENTED`, `DECLINED`) and its constraint (at most one `PENDING`
  request per trial at a time)
- [ ] T026 [P] [US3] Create `Verdict` entity in
  `src/main/java/com/pjh/confucius/verdict/Verdict.java`, citing
  data-model.md `Verdict.trialId` (unique — one verdict per trial)
- [ ] T027 [US3] Write the Liquibase changeset for `chat_message`,
  `verdict_request`, and `verdict` tables in
  `src/main/resources/db/changelog/001-trial-lifecycle/004-us3-chat-verdict-tables.sql`:
  unique index on `chat_message(trial_id, seq)` per data-model.md
  `ChatMessage.seq`, unique index on `verdict(trial_id)` per data-model.md
  `Verdict.trialId`, and the "at most one `PENDING` `VerdictRequest` per
  trial" rule from data-model.md enforced at the service layer (not a DB
  constraint, since `DECLINED` requests may coexist with a later new
  request) — and add its `include` to `db.changelog-master.yaml`
  (depends on: T018, T024, T025, T026)
- [ ] T028 [P] [US3] Create `ChatMessageRepository` in
  `src/main/java/com/pjh/confucius/chat/ChatMessageRepository.java`
  (depends on: T024)
- [ ] T029 [P] [US3] Create `VerdictRequestRepository` and
  `VerdictRepository` in
  `src/main/java/com/pjh/confucius/verdict/VerdictRequestRepository.java`
  and `src/main/java/com/pjh/confucius/verdict/VerdictRepository.java`
  (depends on: T025, T026)
- [ ] T030 [US3] Define the `VerdictJudge` port (interface only, no
  implementation) in
  `src/main/java/com/pjh/confucius/verdict/VerdictJudge.java`, accepting
  both `Statement`s and the full `ChatMessage` transcript and returning a
  decision + reasoning, per research.md §3 (depends on: T017, T024)
- [ ] T031 [US3] Implement `VerdictService` in
  `src/main/java/com/pjh/confucius/verdict/VerdictService.java`:
  `requestVerdict()` rejects (409) if the trial isn't `REVEALED` or a
  `PENDING` request already exists (data-model.md `VerdictRequest`
  constraint), emits `VERDICT_REQUESTED`/`VERDICT_CONSENT_PENDING`;
  `consent(ACCEPT)` calls `VerdictJudge` with both statements and the chat
  transcript, persists the `Verdict` and moves `Trial.status` to `JUDGED`
  on success, or surfaces an error with no automatic retry on judge
  failure/timeout (FR-018); `consent(DECLINE)` sets
  `VerdictRequest.consentStatus = DECLINED` and leaves `Trial.status`
  unchanged (depends on: T028, T029, T030, T014)
- [ ] T032 [US3] Implement `TrialController`'s verdict-request and consent
  endpoints, and extend `GET /api/trials/{trialId}` to include the verdict
  once produced, per contracts/api.md (depends on: T031, T023)

**Checkpoint**: User Stories 1–3 all work independently
(quickstart.md step 6).

---

## Phase 6: User Story 4 - Reveal & Free Argument (Priority: P2)

**Goal**: Once revealed, the two members exchange ordinary free-argument
chat messages about each other's statements.

**Independent Test**: Given a trial where both statements have been
submitted (US2), verify both members can exchange ordinary chat messages,
distinct from statements (spec.md US4).

### Implementation for User Story 4

- [ ] T033 [US4] Implement a `@MessageMapping` handler for
  `/app/trials/{trialId}/chat.send` in
  `src/main/java/com/pjh/confucius/chat/ChatController.java`: persists a
  `ChatMessage` (assigning the next `seq` per `trialId`, data-model.md
  `ChatMessage.seq`) and pushes it to `/topic/trials/{trialId}`; rejects
  (no-op + error frame) if `Trial.status` is not `REVEALED`, per
  contracts/api.md (depends on: T028, T010)
- [ ] T034 [US4] Extend `GET /api/trials/{trialId}` to include the chat
  transcript when `Trial.status = REVEALED`, per contracts/api.md
  (depends on: T033, T032)

**Checkpoint**: All four user stories are independently functional
(quickstart.md step 5).

---

## Phase 7: Polish & Cross-Cutting Concerns

- [ ] T035 [P] Run the full quickstart.md validation scenario end-to-end
  against a locally running instance, confirming all 7 steps behave as
  documented
- [X] T036 Replace raw `UUID trialId` FK columns with proper JPA
  `@ManyToOne` associations on `Statement` and `TrialMember`
  (`TrialMember` via `@MapsId("trialId")` on its composite
  `@EmbeddedId`, since `trial_id` is one physical column shared by both
  the PK component and the FK) — `SystemMessage` deliberately excluded,
  since its Postgres entity is slated for deletion once rewired onto
  002's Kafka Streams store. **Completed on the
  `002-trial-message-store` branch, not this one** — by this point 001's
  remaining work (US3/US4) already depends on 002's Kafka Streams code,
  so the two branches can no longer be developed independently; see
  002's eventual PR description for the full explanation (depends on:
  T005, T006, T011, T017)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies.
- **Foundational (Phase 2)**: Depends on Setup — blocks all user stories.
- **User Story 1 (Phase 3)**: Depends on Foundational only.
- **User Story 2 (Phase 4)**: Depends on Foundational + US1 (reuses
  `TrialService`, `SystemMessageService`).
- **User Story 3 (Phase 5)**: Depends on Foundational + US1 + US2 (reveal
  must exist before a verdict can be requested).
- **User Story 4 (Phase 6)**: Depends on Foundational + US2 (needs
  `REVEALED` state) + the `ChatMessage` schema established in US3 — but
  adds no new schema itself, only the send endpoint.
- **Polish (Phase 7)**: Depends on all four user stories.

Unlike a fully parallel-team feature, US2/US3/US4 each build directly on
the previous story's state machine progression (`WAITING_FOR_READY` →
`STATEMENTS_PENDING` → `REVEALED` → `JUDGED`), so sequential delivery in
priority order (P1 → P1 → P1 → P2) is the natural path here, not parallel
team assignment.

### Parallel Opportunities

- Within Foundational: T004, T006, T009 can run in parallel with their
  non-conflicting siblings.
- Within US1: T011 has no blocking dependency on anything but T010/T012+.
- Within US3: T024, T025, T026 (three independent entities) can run in
  parallel; T028, T029 (their repositories) likewise.

---

## Implementation Strategy

### MVP Scope

User Stories 1–3 (all P1) together form the MVP — a trial can be created,
joined, progressed through readiness and statements, revealed, and taken
to the `VerdictJudge` boundary. User Story 4 (free-argument chat, P2) is
the first incremental addition after the MVP, not part of it.

### Incremental Delivery

1. Setup + Foundational → foundation ready.
2. US1 → create/join/cancel testable on its own.
3. US2 → readiness + statements, reveal testable.
4. US3 → verdict request/consent testable up to the judge boundary (MVP complete).
5. US4 → free-argument chat testable.
6. Polish → full quickstart.md run-through.
