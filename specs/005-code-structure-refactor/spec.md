# Feature Specification: Code Structure Refactor

**Feature Branch**: `005-code-structure-refactor`

**Created**: 2026-12-24

**Status**: Draft — living document, see Process Note below

**Input**: User description: "Comprehensive, module-spanning refactor pass (no new user-facing behavior) covering: (1) inline SystemMessageRequestProducer into SystemMessageService, removing the redundant producer class; (2) route StatementService.submit() through the transactional outbox (SystemMessageService.append) instead of a direct SimpMessagingTemplate push, matching the pattern already used by TrialService.join()/create(); (3) move max-quorum ('at most 2 members') validation out of TrialService and into a Trial domain method (Trial.assertCanAcceptNewMember); (4) convert hand-written constructors to Lombok @RequiredArgsConstructor across trial/statement services and controllers, continuing the pattern already established in the auth module; (5) apply the auth module's folder layering convention (controller/service/dto split) to other modules where it's currently missing."

## Process Note

Unlike 001–004, this spec was not scoped upfront from a fixed
requirement — it exists to track an open-ended, in-progress manual code
review (the project owner reviewing the codebase and amending it
personally, flagging items back to Claude as they're found). **Treat this
spec as a living document, not a frozen snapshot:**

- When a new in-scope finding comes up (internal structure only, no new
  user-facing behavior beyond FR-006's one documented exception), add it
  as a new User Story (if substantial) or FR (if small) directly to this
  file, then propagate the change into `plan.md`/`tasks.md` so all three
  stay in sync.
- Do not spin up a new spec number for additional structural-cleanup
  items that belong to this same effort.
- If a finding would change externally observable behavior beyond what's
  already documented here, flag it for discussion before folding it in —
  don't silently expand FR-006's scope.
- If you are a Claude session picking this up without the prior
  conversation's context: this note *is* the instruction — there is no
  separate authority telling you to keep this spec open, this file is it.

## User Scenarios & Testing *(mandatory)*

<!--
  This feature has no end-user actor — its "users" are whoever next reads,
  reviews, or extends this codebase (the project owner doing a code review
  pass, or a future Claude Code session picking up where this one left
  off). Stories below are framed as maintainer journeys, not product
  features, but still follow the same priority/independent-test discipline.
-->

### User Story 1 - Every system message flows through one outbox path (Priority: P1)

A maintainer reading `StatementService` or `TrialService` should find both
publishing their system messages (member joined, statement submitted,
statements revealed, etc.) the same way: write to the transactional
outbox inside the same `@Transactional` method that made the underlying
change, with no component pushing directly to WebSocket subscribers and
no second class duplicating the outbox-write responsibility already owned
by `SystemMessageService`.

**Why this priority**: `StatementService.submit()` currently pushes to
`SimpMessagingTemplate` from inside its `@Transactional` method body,
before the surrounding transaction commits — violating this project's own
"store first, then send" principle (a client could theoretically see a
WebSocket push for a statement-reveal that a concurrent crash then rolls
back). Fixing this is a correctness improvement, not just tidiness, so it
outranks the purely cosmetic items below. `SystemMessageRequestProducer`
being a redundant pass-through with no second implementation and no
second caller is the direct cause of the inconsistency this story fixes.

**Independent Test**: Submit both members' statements for a trial and
confirm the resulting `STATEMENT_SUBMITTED`/`STATEMENTS_REVEALED` events
reach WebSocket subscribers only after the statement rows and the
`Trial.status = REVEALED` transition are durably committed to Postgres —
verifiable by killing the process between the outbox-row insert and the
Debezium relay and confirming no push was ever sent for an uncommitted
change. Testable without any involvement from User Story 2 or 3.

**Acceptance Scenarios**:

1. **Given** a trial where only one member has submitted a statement,
   **When** that member submits, **Then** a `STATEMENT_SUBMITTED` outbox
   event is recorded in the same transaction as the `Statement` insert,
   and no direct WebSocket send happens anywhere in `StatementService`.
2. **Given** a trial where one member has already submitted,
   **When** the second member submits their statement, **Then** `Trial.status`
   moves to `REVEALED` and a `STATEMENTS_REVEALED` outbox event carrying
   both statements' content is recorded in that same transaction.
3. **Given** the codebase after this refactor, **When** searching for
   classes that write an `OutboxEvent` row, **Then** exactly one class
   (`SystemMessageService`) is found — `SystemMessageRequestProducer` no
   longer exists.

**Known test-coverage gap (documented, not fixed by this story)**: As of
this spec's writing, no automated test exercises
`StatementService.submit()` at all — there is no `statement/` test
package, and no `trial/`-package test references `StatementService` or
`StatementRepository`. This means SC-003 ("full existing test suite
passes") passing after this story lands proves nothing broke
*elsewhere*; it does not prove this story's outbox-ordering logic is
itself correct — only `quickstart.md` steps 1–2 (manual verification)
actually check that. Writing new automated coverage for
`StatementService` is real, valuable work, but it's a test-authorship
task, not a structural refactor — deliberately not added to this
spec's scope. Proceeding without it is an accepted, informed risk: this
refactor only reorders *when* an already-written outbox call happens
(same `SystemMessageService.append(...)` call `TrialService` already
uses safely), it does not introduce new logic, so the blast radius of
an undetected mistake here is small and recoverable.

---

### User Story 2 - Trial enforces its own membership limit (Priority: P2)

A maintainer reading `Trial.java` should be able to find the "a trial
seats at most two members" rule on the `Trial` entity itself, not
re-derive it from a size check buried in `TrialService.join()`.

**Why this priority**: This is a pure domain-encapsulation improvement
with no observable behavior change (the check already fires at the exact
same point, under the exact same lock) — lower stakes than fixing the
outbox-ordering bug in User Story 1, but still independently valuable:
anyone adding a third seat-count rule in the future has a single place to
put it.

**Independent Test**: Attempt to join a trial that already has two
members and confirm the conflict is raised; inspect `TrialService.join()`
and confirm it delegates the check to a `Trial` method rather than
inlining the comparison itself. Testable without User Story 1 or 3.

**Acceptance Scenarios**:

1. **Given** a trial that already has two members, **When** a third
   member attempts to join, **Then** the join is rejected with the same
   conflict response as before this refactor.
2. **Given** the refactored `TrialService.join()`, **When** reading its
   source, **Then** the membership-count comparison appears only inside a
   `Trial` method, not inside `TrialService`.

---

### User Story 3 - Every module follows one layered package convention (Priority: P3)

A maintainer moving between modules should find the same shape
everywhere: a `domain/` folder holding the JPA entity together with its
Spring Data repository (not separated — see rationale below), a `web/`
folder holding the controller and its request/response DTOs, and a
`service/` folder holding business logic, its own `dto/` for
service-to-controller result objects that never touch the wire
directly, and its own `exception/` for domain exceptions. Every service
and controller uses Lombok-generated constructor injection
(`@RequiredArgsConstructor`) instead of a hand-written one.

**Revised on further review — the `statement` module merges into
`trial`, and `domain/`/`service/`/`web/dto/` split further by feature**:
`Statement` has no existence outside the `Trial` aggregate it belongs
to, so the standalone `statement/` top-level package is removed
entirely and folded into `trial/`. Once two features (`trial`,
`statement`) share one module, dumping all of `trial/domain/`'s
entities into one flat folder stops matching this story's own goal of
making a module's shape legible at a glance — so `domain/`, `service/`,
and `web/dto/` each gain a second layer of per-feature subfolders:

```
trial/
  domain/{trial,trialmember,statement}/
  service/{trial,statement}/    (+ trial/'s own exception/, statement/'s own dto/)
  web/TrialController.java      (stays un-nested — it genuinely serves both features
                                  through one REST resource, not two independent ones)
  web/dto/{trial,statement}/
```

`TrialMember` has no dedicated service or controller of its own (it's
managed entirely through `TrialService`), so it only gets a `domain/`
subfolder, not `service/`/`web/` ones. `TrialConflictException`/
`TrialNotFoundException` stay as one shared pair under
`trial/service/trial/exception/`, not duplicated per feature —
`StatementService` already reused them before this split and continues
to via a plain cross-feature import, since they originate from
`Trial`'s own domain logic (the aggregate root's existence/seating
rules), not from `Statement`'s.

**Why `domain/` holds the repository, not just the entity**: This
project is permanently committed to Spring Data JPA — there is no
intention of ever swapping it for a different persistence mechanism,
and the entity classes are already "contaminated" by JPA annotations
rather than persistence-ignorant POJOs. A Spring Data repository
interface (`extends JpaRepository<Trial, UUID>`) is a JPA artifact to
the same degree the `@Entity` class is, not a swappable port behind
which some other implementation could live. Filing them in separate
folders would imply a layering purity (infrastructure vs. domain) that
doesn't exist and was never intended — co-locating them in `domain/`
honestly reflects that philosophy. Going further than this (introducing
repository-interface abstractions, splitting every service method into
its own use-case class for testability, adding a mapper layer to own
translation between layers) is explicitly rejected: this is a small,
handy web service, not an enterprise system, and that much ceremony
would add ongoing cost with no payoff this project will ever collect.

**Why `service/dto/` is distinct from `web/dto/`**: `web/dto/` holds
request/response wire shapes — the things a client actually sends or
receives as JSON, which is why validation annotations
(`@NotBlank`/`@Email`/etc.) belong there. `service/dto/` holds the
service layer's own result objects (e.g. `StatementView`,
`StatementSubmissionResult`) — they are DTOs in the general sense (pure
data, no behavior, crossing the service→controller boundary) but never
touch the wire directly; a controller may reshape them into its own
`web/dto/` response type. Naming both "dto" but keeping them in separate
folders makes that distinction visible instead of either stretching
`web/dto/`'s meaning or avoiding the word "DTO" for the service-layer
ones.

**Why entity factory constructors stay hand-written**: An entity's
no-arg constructor (`protected Trial() {}`, required by JPA, doing
nothing) becomes Lombok's `@NoArgsConstructor(access = AccessLevel.PROTECTED)`.
Its *other*, private constructor behind a static factory (e.g.
`Trial.create(...)`) is not a candidate — it performs real logic beyond
field assignment (e.g. `Trial`'s sets `status = WAITING_FOR_SECOND_MEMBER`
and `createdAt = Instant.now()` as derived defaults, not copied
arguments), which no Lombok-generated constructor can replicate. Lombok
applies to anything this refactor touches or moves, not only the three
originally-named classes — but only where a generated constructor would
actually match what the hand-written one does.

**Why this priority**: Purely cosmetic/consistency work with the lowest
urgency among the stories so far — nothing breaks if it's skipped, but
leaving it undone means new code keeps copying whichever of the
inconsistent styles happens to be nearby.

**Independent Test**: Diff `TrialService`/`TrialController`/
`StatementService`'s constructors before and after; confirm each is now
a Lombok-generated `@RequiredArgsConstructor` instead of a hand-written
one, with no change to which dependencies are injected. Separately,
confirm `auth/controller/` has been renamed to `auth/web/` (including
its `dto/` subfolder) so `auth` matches the same convention it
originated, rather than leaving it on the old name once `web/` is
established elsewhere. Testable independently of User Story 1, 2, and 4.

**Acceptance Scenarios**:

1. **Given** `TrialService`, `TrialController`, and `StatementService`,
   **When** reading their source, **Then** none contains a hand-written
   constructor for dependency injection — all use `@RequiredArgsConstructor`.
2. **Given** `Trial`, `Statement`, and any other entity this refactor
   moves, **When** reading their source, **Then** the no-arg JPA
   constructor is Lombok-generated (`@NoArgsConstructor(access = AccessLevel.PROTECTED)`),
   while any private constructor behind a static factory remains
   hand-written.
3. **Given** the codebase after this story, **When** inspecting
   `src/main/java/com/pjh/confucius/`, **Then** there is no standalone
   `statement/` top-level package — it is merged into `trial/`, split
   by feature as `trial/domain/{trial,trialmember,statement}/`,
   `trial/service/{trial,statement}/` (+ `trial/`'s own `exception/`,
   `statement/`'s own `dto/`), and `trial/web/dto/{trial,statement}/`,
   with `TrialController` itself staying un-nested directly under
   `trial/web/`.
4. **Given** the `auth` module, **When** inspecting its package layout,
   **Then** `auth/controller/` and `auth/controller/dto/` no longer
   exist — they are `auth/web/` and `auth/web/dto/`.

---

### User Story 4 - Statement content isn't fetched twice (Priority: P2)

A maintainer reading `TrialController.get()` should not find a
Postgres-backed `statements` field that duplicates content already
carried by the `STATEMENTS_REVEALED` system message (User Story 1) —
once a reveal is recorded as a transcript entry, re-querying
`StatementRepository` for the same content is redundant. The same
duplication exists one endpoint over: `POST /api/trials/{trialId}/statements`'s
response echoed the same statement content back in `SubmitStatementResponse`,
even though no consumer builds UI state from a POST response body
instead of the transcript feed it already has to subscribe to for every
other system message. Both removals follow one rule: statement content
reaches a client exactly once, over the WebSocket transcript, never
duplicated into a REST response.

On further review this same rule doesn't stop at statement content:
`TrialController.get()`'s entire remaining response — `status`,
`members`, `unreadCount` — is just as derivable from the same
WebSocket transcript feed (`MEMBER_JOINED`/`MEMBER_READY`/
`TRIAL_STARTED`/`STATEMENTS_REVEALED` already carry every one of those
transitions as they happen). A client was never going to maintain a
REST-polled copy of trial state alongside a WebSocket-pushed one for
the same data, so `GET /api/trials/{trialId}` is removed entirely, not
just trimmed — there is no state-fetch endpoint left on `trial/web/`
at all.

**Why this priority**: Same tier as User Story 2 — a real duplication to
remove, but not a correctness bug like User Story 1's push-before-commit
issue. Depends on User Story 1 landing first (the content only exists in
the transcript once `STATEMENTS_REVEALED` carries it).

**Independent Test**: Remove `statements` from `TrialStateResponse` and
`TrialController.get()`'s body; confirm no other code path still needs
`StatementRepository` injected into `TrialController`, and the existing
test suite (minus any assertion that specifically checked this field,
which must be removed as part of this story) still passes.

**Acceptance Scenarios**:

1. **Given** `trial/web/TrialController.java` after this story, **When**
   reading its source, **Then** there is no `GET /api/trials/{trialId}`
   endpoint, no `get()` method, and no `TrialMemberRepository`
   dependency.
2. **Given** the `trial/web/dto/` package, **When** inspecting its
   contents, **Then** neither `TrialStateResponse` nor `MemberView`
   exist.
3. **Given** `TrialService`, **When** inspecting its methods, **Then**
   `findOrThrow(UUID)` no longer exists (its only caller was the
   removed `get()`).
4. **Given** `POST /api/trials/{trialId}/statements` after this story,
   **When** reading `TrialController.submitStatement()`, **Then** it
   returns `ResponseEntity<Void>` (same pattern as `join`/`cancel`/
   `ready`) — no `SubmitStatementResponse`, no `revealed`/`statements`
   fields; success/failure is conveyed by HTTP status alone.

**Accepted gap (documented, not fixed by this story — widened on
review)**: There is currently no REST endpoint exposing transcript/
message history or current trial state at all —
`TranscriptReader.readHistory(trialId)` exists and already reads full
ordered history from the `messageStore`, but no controller calls it.
Removing `GET /api/trials/{trialId}` means a client has no REST
fallback for status, membership, unread-count, or statement content —
only the live WebSocket push delivers any of it from here on. Also
removed along with the endpoint: the 404 authorization check that
previously rejected an authenticated member who wasn't actually part of
the requested trial (there is no longer a single-trial read endpoint
for that check to guard). This is accepted deliberately for now because
no frontend exists yet (001's backend-only scope — see
`project_trial_lifecycle_postgres_is_fundamentals_mvp` in memory), so
nothing currently depends on any of these paths. Building a `GET`
history/state endpoint backed by `TranscriptReader` (or pushing initial
state over WebSocket on subscribe) is real, separate future work —
raise it as its own feature when a frontend needs it, rather than
silently folding it into this refactor.

---

### User Story 5 - TrialMember lives with the aggregate it belongs to (Priority: P2)

`TrialMember`, `TrialMemberId`, and `TrialMemberRepository` currently
live in the `member` package, alongside the real `Member` account
entity. A maintainer reading the codebase should instead find them
under `trial/domain/` — `TrialMember` is a member of the `Trial`
aggregate (confirmed independently in this project's earlier DDD
discussion: `Trial` is the aggregate root, locking `Trial` already
gates every `TrialMember` mutation, and `TrialMember` has no lifecycle
of its own outside a `Trial`), not a concern of the `member` package,
which should hold only the standalone `Member` account entity
introduced by `004-auth`.

**Why this priority**: Same tier as User Story 2 and 4 — a real,
reasoned correction (the current placement actively misleads a reader
about which aggregate `TrialMember` belongs to), but not a correctness
bug; nothing breaks if this lands in a different order relative to the
other stories, since it's a package-boundary move with no behavior
change.

**Independent Test**: Move `TrialMember.java`, `TrialMemberId.java`, and
`TrialMemberRepository.java` from `member/` to `trial/domain/`; update
every import across the codebase; confirm the full test suite still
passes with no assertion changes (only import-path changes).

**Acceptance Scenarios**:

1. **Given** the `member` package after this story, **When** listing its
   contents, **Then** it contains only `Member.java` and
   `MemberRepository.java` (both moved into `member/domain/` per User
   Story 3's convention).
2. **Given** the `trial` package after this story, **When** listing
   `trial/domain/`, **Then** it contains `Trial.java`,
   `TrialRepository.java`, `TrialMember.java`, `TrialMemberId.java`, and
   `TrialMemberRepository.java`.
3. **Given** every class that previously imported
   `com.pjh.confucius.member.TrialMember` (or `TrialMemberId`/
   `TrialMemberRepository`), **When** reading its import statement after
   this story, **Then** it imports from `com.pjh.confucius.trial.domain`
   instead, and the project compiles and all tests pass.

---

### Edge Cases

- What happens if the outbox-row insert for `STATEMENTS_REVEALED`
  succeeds but the `Trial.status = REVEALED` update is rolled back by a
  later error in the same transaction? Both must roll back together — the
  outbox write and the status change live in the same `@Transactional`
  method, so Postgres's own atomicity already guarantees this; no new
  code is needed to preserve it, only verified by this refactor's test
  pass.
- What happens to a WebSocket subscriber already connected while
  `StatementService` is migrated? Nothing changes from its perspective —
  it still receives a `STATEMENTS_REVEALED`-shaped push via
  `TranscriptProcessor`, just arriving through the same outbox→Debezium→
  Kafka Streams path every other system message already uses instead of a
  bespoke `RevealedEvent` WebSocket payload.
- What happens if a future module's folder restructuring (User Story 3)
  breaks an existing test's import path? Treated as a defect in that
  story's own change, caught by running the full test suite before
  considering that module's restructuring done — not a reason to skip
  updating the test.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: All trial/statement system messages (including statement
  submission and statement reveal) MUST be published through the single
  transactional outbox mechanism `SystemMessageService` already provides
  to `TrialService`, with no application service pushing directly to a
  WebSocket destination.
- **FR-002**: The codebase MUST contain exactly one component responsible
  for writing a system-message outbox row; `SystemMessageRequestProducer`
  MUST be removed and its responsibility absorbed into
  `SystemMessageService`.
- **FR-003**: The "a trial seats at most two members" rule MUST be
  enforced by a method defined on the `Trial` entity, not by
  service-layer code inspecting a collection's size directly.
- **FR-004**: Every service and controller class touched by this
  refactor (at minimum `TrialService`, `TrialController`,
  `StatementService`, and `AuthController`/`AuthService` if their
  folder location changes) MUST use Lombok-generated constructor
  injection (`@RequiredArgsConstructor`) instead of a hand-written
  constructor. Every entity class touched by this refactor (at minimum
  `Trial`, `Statement`, `TrialMember`) MUST replace its trivial no-arg
  JPA constructor with Lombok's `@NoArgsConstructor(access = AccessLevel.PROTECTED)`;
  a private constructor behind a static factory method that performs
  logic beyond plain field assignment (e.g. applying a derived default)
  MUST remain hand-written, not Lombok-generated.
- **FR-005**: Every module touched by this refactor MUST adopt a
  three-folder layout: `domain/` (the JPA entity together with its
  Spring Data repository — deliberately not separated; see User Story
  3's rationale), `web/` (the controller and its request/response
  `dto/`), and `service/` (business logic, its own `dto/` for
  service-to-controller result objects that never touch the wire
  directly, and `exception/` for domain exceptions). The `auth` module
  MUST be renamed from `controller/` to `web/` to match this convention
  consistently, since `web/` — not `controller/` — is the convention
  going forward. Revised on further review: the standalone `statement`
  module MUST merge into `trial` (a `Statement` has no existence outside
  the `Trial` aggregate), and `trial`'s `domain/`, `service/`, and
  `web/dto/` MUST each split further into per-feature subfolders
  (`{trial,trialmember,statement}` under `domain/`, `{trial,statement}`
  under `service/` and `web/dto/`) now that one module spans two
  features — see User Story 3's revised description for the exact
  layout and the rationale for which parts do and don't get this second
  split (`TrialController` itself; the shared `TrialConflictException`/
  `TrialNotFoundException` pair).
- **FR-006**: This refactor MUST NOT change any externally observable API
  contract — request/response shapes, URLs, status codes, or the
  persisted database schema — except for the timing correction in FR-001
  (system-message delivery moving from before to after the triggering
  change is durably committed, per User Story 1), the response-body
  removal and endpoint removal in FR-007/FR-010, the error-body
  standardization in FR-009, and the column-width/key-shape changes in
  FR-014.
- **FR-007**: `TrialController.submitStatement()` MUST NOT return
  statement content in its response body — it returns
  `ResponseEntity<Void>`, same as `join`/`cancel`/`ready`, since the
  `STATEMENTS_REVEALED` transcript entry (User Story 1) is every
  client's one source for that content, never a POST response body.
- **FR-010**: `TrialController` MUST NOT have a `GET /api/trials/{trialId}`
  (or any other) state-fetch endpoint — `status`, `members`, and
  `unreadCount` are all derivable from the same WebSocket transcript
  feed every other piece of trial state comes from, so a REST-polled
  copy is never needed alongside it. `TrialService.findOrThrow(UUID)`,
  `TrialStateResponse`, and `MemberView` are removed as dead code once
  nothing calls them (User Story 4's accepted gap, widened).
- **FR-009**: `TrialNotFoundException` and `TrialConflictException` MUST
  extend `platform/web/ApiException` and be handled by the existing
  `GlobalExceptionHandler`, not by per-controller `@ExceptionHandler`
  methods in `TrialController` — the same mechanism `auth`'s domain
  exceptions already use (User Story 3's "one layered convention"
  extends to error handling, not just package layout). Status codes are
  unchanged (404, 409); the response body changes from empty to
  `ErrorResponse` (`{"error": "TRIAL_NOT_FOUND"}` /
  `{"error": "TRIAL_CONFLICT"}`).
- **FR-008**: `TrialMember`, `TrialMemberId`, and `TrialMemberRepository`
  MUST move from the `member` package into `trial/domain/`, since
  `TrialMember` belongs to the `Trial` aggregate, not to the `Member`
  account entity's module (User Story 5). Every import referencing their
  old package path MUST be updated; no behavior change is permitted as
  part of this move.
- **FR-011**: Every request DTO in `trial/web/dto/` MUST carry Bean
  Validation annotations matching the same convention already
  established in `auth/web/dto/` (`@NotBlank`, `@Size` where the
  persisted column has a length limit), and every controller method
  accepting one MUST mark it `@Valid` — a module-layout refactor that
  converges every module onto one package convention (User Story 3)
  but leaves one module's DTOs unvalidated isn't actually converged.
  `issueTitle` gets `@Size(max = 50)`, `nickname` gets
  `@Size(max = 16)` (both revised on further review — see FR-014 —
  from the original `@Size(max = 255)` matching the columns' original,
  unreasoned `VARCHAR(255)` default); `content` gets no `@Size`,
  matching its unbounded `TEXT` column.
- **FR-012**: Any service method with 3+ parameters, or with two or
  more parameters of the same type that could be silently swapped at a
  call site with nothing to catch it at compile time, MUST take a
  single `*Command` record (under that service's own `service/.../dto/`
  subfolder) instead of positional primitives. This is threshold-based,
  not blanket: a single-parameter or type-unambiguous method (e.g.
  `TrialService.cancel(UUID trialId)`, `TrialService.ready(UUID trialId, UUID memberId)`)
  keeps plain primitives — wrapping those too would be ceremony with no
  corresponding safety or readability gain, the same category of
  over-engineering this project has already rejected elsewhere (no
  per-method use-case classes). `TrialService.create()`/`join()` and
  `StatementService.submit()` meet the threshold today
  (`CreateTrialCommand`, `JoinTrialCommand`, `SubmitStatementCommand`).
- **FR-013**: `Statement.trial` and `TrialMember.trial`'s `@JsonIgnore`
  MUST be removed — it existed only as a guard against accidentally
  serializing a lazy Hibernate proxy if an entity were ever returned
  directly from a controller, but entities are never returned directly
  in this codebase (every response maps through a dedicated DTO), so
  the guard has nothing to protect against.
- **FR-014**: `trial.issue_title` MUST narrow from `VARCHAR(255)` to
  `VARCHAR(50)`, and `trial_member.nickname` MUST narrow from
  `VARCHAR(255)` to `VARCHAR(16)` — both were the generic default from
  `001-trial-lifecycle`'s foundational migration, never a reasoned
  limit (`005-code-structure-refactor/001-narrow-issue-title-and-nickname.sql`).
  `statement` MUST gain a `(trial_id, member_id)` composite primary key
  in place of its original surrogate `id` column and the now-redundant
  `uk_statement_trial_member` unique constraint, matching
  `trial_member`'s existing key shape — nothing ever read `statement.id`
  (no FK targeted it, no code called `getId()`/`findById` on it), and
  the composite key already enforced the same uniqueness
  (`005-code-structure-refactor/002-statement-composite-key.sql`). Both
  changesets MUST be reflected in `CURRENT_SCHEMA.sql` per the
  constitution's Database Schema Reference requirement.

### Key Entities

- **Trial**: Gains a domain method enforcing the two-member seating
  limit (previously a `TrialService`-side check).
- **SystemMessageService**: Becomes the sole component that writes a
  system-message outbox row; absorbs `SystemMessageRequestProducer`'s
  logic directly.
- **StatementService**: Loses its direct `SimpMessagingTemplate`
  dependency; publishes `STATEMENT_SUBMITTED`/`STATEMENTS_REVEALED`
  exclusively via `SystemMessageService.append(...)`; `submit()` returns
  `void` — nothing downstream of the outbox write ever consumed its
  former `StatementSubmissionResult` return value.
- **Module folder convention**: `domain/` (entity + repository together,
  deliberately not split — this project is permanently committed to
  JPA), `web/` (controller + wire-facing `dto/`), `service/` (business
  logic + its own non-wire `dto/` + `exception/`). Renamed from the
  original `controller/`-based convention (`auth` itself is renamed to
  match), treated as the pattern every module converges toward as this
  refactor effort continues. Revised further: `statement` merges into
  `trial` (no existence outside the `Trial` aggregate), and `trial`'s
  `domain/`, `service/`, and `web/dto/` each split by feature
  (`{trial,trialmember,statement}`/`{trial,statement}`/`{trial,statement}`
  respectively) now that one module spans two features (FR-005).
- **CreateTrialCommand / JoinTrialCommand / SubmitStatementCommand**:
  New service-layer command records replacing positional primitive
  parameters on `TrialService.create()`/`join()` and
  `StatementService.submit()`, closing a same-type-parameter swap risk
  (FR-012).
- **Statement / TrialMember**: Lose `@JsonIgnore` on their `trial`
  association — never exercised, since nothing in this codebase returns
  an entity directly from a controller (FR-013). `statement` additionally
  gains a `(trial_id, member_id)` composite primary key in place of its
  unused surrogate `id` (FR-014).
- **TrialController**: Loses `get()` (`GET /api/trials/{trialId}`)
  entirely, and with it its `TrialMemberRepository` dependency — status,
  members, and unread-count are all derivable from the WebSocket
  transcript feed, so no state-fetch endpoint is needed alongside it
  (FR-010); `submitStatement()` loses its `SubmitStatementResponse` body
  for the same reason (FR-007); loses its two `@ExceptionHandler`
  methods now that its exceptions map generically via
  `ApiException`/`GlobalExceptionHandler` (FR-009).
- **TrialService**: Loses `findOrThrow(UUID)` — its only caller was the
  removed `get()` (FR-010).
- **TrialNotFoundException / TrialConflictException**: Extend
  `platform/web/ApiException` instead of plain `RuntimeException`,
  joining `auth`'s domain exceptions under the one existing
  error-mapping mechanism (FR-009).
- **TrialMember**: Relocates from `member/` to `trial/domain/`, since it
  is a member of the `Trial` aggregate, not the `Member` account entity
  (User Story 5).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Exactly one class in the codebase is responsible for
  writing a system-message outbox row (verifiable by searching for
  `OutboxEvent` construction sites).
- **SC-002**: No application service holds a direct `SimpMessagingTemplate`
  dependency for trial/statement system messages — all such messages
  reach WebSocket subscribers via the existing outbox → CDC → Kafka
  Streams path.
- **SC-003**: The full existing automated test suite (trial, statement,
  auth, systemmessage, and message packages, at minimum) passes without
  modification to any test's assertions — only import/constructor-shape
  changes required by the refactor itself are permitted.
- **SC-004**: Zero changes to any HTTP status code or database column as
  a result of this refactor; request/response JSON shapes are unchanged
  except for the documented removals (FR-007) and error-body
  standardization (FR-009).
- **SC-005**: Every module touched by User Story 3 has its code split
  into `domain/`, `web/` (+ `dto/`), and `service/` (+ `dto/`,
  `exception/`) subpackages, including `auth` itself renamed from
  `controller/` to `web/`, verifiable by directory listing. There is no
  standalone `statement/` top-level package — `trial/domain/`,
  `trial/service/`, and `trial/web/dto/` each further split into
  `{trial,trialmember,statement}`/`{trial,statement}`/`{trial,statement}`
  subfolders respectively, with `TrialController` itself staying
  un-nested directly under `trial/web/`.
- **SC-006**: `TrialController` has no `GET /api/trials/{trialId}`
  endpoint and no `TrialMemberRepository` dependency; `TrialService` has
  no `findOrThrow(UUID)` method; `submitStatement()` returns
  `ResponseEntity<Void>`; none of `TrialStateResponse`, `MemberView`,
  `SubmitStatementResponse`, or `StatementSubmissionResult` exist in the
  codebase (verifiable by reading `trial/web/` and `trial/service/`).
- **SC-007**: `TrialMember`, `TrialMemberId`, and `TrialMemberRepository`
  are found under `trial/domain/trialmember/`, not `member/`, and the
  `member` package contains only `Member`-related code (verifiable by
  directory listing).
- **SC-008**: `TrialController` has zero `@ExceptionHandler` methods;
  `TrialNotFoundException`/`TrialConflictException` extend `ApiException`
  and are mapped exclusively by `GlobalExceptionHandler`, same as every
  `auth` domain exception (verifiable by reading the class hierarchies
  and `TrialController`'s source).
- **SC-009**: Every record in `trial/web/dto/` that is a `@RequestBody`
  target carries at least one Bean Validation annotation, and every
  `TrialController` method accepting one is marked `@Valid` (verifiable
  by reading `trial/web/dto/` and `TrialController`'s method
  signatures). `issueTitle` is `@Size(max = 50)`, `nickname` is
  `@Size(max = 16)`.
- **SC-010**: `TrialService.create()`/`join()` and
  `StatementService.submit()` each take a single `*Command` record
  parameter, not positional primitives; `TrialService.cancel()`/`ready()`
  still take plain primitives (verifiable by reading their method
  signatures).
- **SC-011**: Neither `Statement.trial` nor `TrialMember.trial` carries
  `@JsonIgnore` (verifiable by reading both classes); `statement`'s
  primary key is `(trial_id, member_id)`, with no `id` column and no
  `uk_statement_trial_member` constraint, matching `CURRENT_SCHEMA.sql`.

## Assumptions

- This is an internal consistency/maintainability pass — no new
  user-facing capability is introduced, and nothing here is gated behind
  a user story priority in the sense of "ship P1, consider shipping P2."
  All stories currently listed are intended to land together in one
  pass.
- The `domain/` + `web/` + `service/` layering (entity co-located with
  its Spring Data repository, deliberately not split into separate
  infrastructure/domain layers) is adopted as the project's canonical
  convention going forward, replacing the original `controller/`-named
  convention `auth` introduced — `auth` itself is renamed to match, not
  left on the old name as a historical exception.
- This project deliberately stops at `domain/web/service` layering and
  does not introduce repository-interface abstractions, per-method
  use-case classes, or a mapper layer — those add ongoing ceremony this
  small, single-maintainer web service will never recoup the cost of
  (same reasoning that led to reverting the `DomainException`/
  `ApiException` split earlier in this project).
- The project owner expects this refactor effort to grow further (more
  modules, more consistency items) before it's done; additional items
  that stay within "internal structure only, no new user-facing
  behavior" are expected to be added to this same spec/plan rather than
  spawning a new spec number. An item that turns out to change observable
  behavior beyond FR-006's one documented exception should be raised for
  discussion before being folded in here.
- `005-code-structure-refactor` branches from `004-auth` (not `main`),
  since `004-auth` has not yet merged and this refactor touches code
  `004-auth` itself introduced (e.g. the `auth` module's layering is the
  pattern being extended). It will need rebasing if `004-auth` changes
  further before merging.
