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
3. **Given** the `trial` and `statement` modules, **When** inspecting
   their package layout, **Then** each has `domain/` (entity +
   repository together), `web/` (controller + `dto/`), and `service/`
   (business logic + its own `dto/` for non-wire result objects, +
   `exception/` for domain exceptions).
4. **Given** the `auth` module, **When** inspecting its package layout,
   **Then** `auth/controller/` and `auth/controller/dto/` no longer
   exist — they are `auth/web/` and `auth/web/dto/`.

---

### User Story 4 - Statement content isn't fetched twice (Priority: P2)

A maintainer reading `TrialController.get()` should not find a
Postgres-backed `statements` field that duplicates content already
carried by the `STATEMENTS_REVEALED` system message (User Story 1) —
once a reveal is recorded as a transcript entry, re-querying
`StatementRepository` for the same content is redundant.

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

1. **Given** `TrialController.get()` after this story, **When** reading
   its source, **Then** it no longer queries `StatementRepository` or
   returns a `statements` field.
2. **Given** `TrialStateResponse`, **When** inspecting its fields,
   **Then** `statements` is removed, and `StatementRepository` is no
   longer a `TrialController` dependency (if nothing else in the
   controller still needs it).

**Accepted gap (documented, not fixed by this story)**: There is
currently no REST endpoint exposing transcript/message history —
`TranscriptReader.readHistory(trialId)` exists and already reads full
ordered history (chat + system messages, including a past
`STATEMENTS_REVEALED` entry) from the `messageStore`, but no controller
calls it; it's exercised only by tests. Removing `statements` here means
a client reconnecting after a reveal (e.g. page refresh) has no REST
fallback — only the live WebSocket push delivers the content. This is
accepted deliberately for now because no frontend exists yet (001's
backend-only scope — see `project_trial_lifecycle_postgres_is_fundamentals_mvp`
in memory), so nothing currently depends on that fallback. Building a
`GET` history endpoint backed by `TranscriptReader` is real, separate
future work — raise it as its own feature when a frontend needs it,
rather than silently folding it into this refactor.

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
  going forward.
- **FR-006**: This refactor MUST NOT change any externally observable API
  contract — request/response shapes, URLs, status codes, or the
  persisted database schema — except for the timing correction in FR-001
  (system-message delivery moving from before to after the triggering
  change is durably committed, per User Story 1), and the field removal
  in FR-007.
- **FR-007**: `TrialController.get()` MUST NOT independently query
  `StatementRepository` to build a `statements` field once that content
  is already carried by the transcript via `STATEMENTS_REVEALED`
  (User Story 1) — this removal MUST land no earlier than User Story 1,
  and does not require building a replacement transcript-history
  endpoint (see User Story 4's accepted gap).
- **FR-008**: `TrialMember`, `TrialMemberId`, and `TrialMemberRepository`
  MUST move from the `member` package into `trial/domain/`, since
  `TrialMember` belongs to the `Trial` aggregate, not to the `Member`
  account entity's module (User Story 5). Every import referencing their
  old package path MUST be updated; no behavior change is permitted as
  part of this move.

### Key Entities

- **Trial**: Gains a domain method enforcing the two-member seating
  limit (previously a `TrialService`-side check).
- **SystemMessageService**: Becomes the sole component that writes a
  system-message outbox row; absorbs `SystemMessageRequestProducer`'s
  logic directly.
- **StatementService**: Loses its direct `SimpMessagingTemplate`
  dependency; publishes `STATEMENT_SUBMITTED`/`STATEMENTS_REVEALED`
  exclusively via `SystemMessageService.append(...)`.
- **Module folder convention**: `domain/` (entity + repository together,
  deliberately not split — this project is permanently committed to
  JPA), `web/` (controller + wire-facing `dto/`), `service/` (business
  logic + its own non-wire `dto/` + `exception/`). Renamed from the
  original `controller/`-based convention (`auth` itself is renamed to
  match), treated as the pattern every module converges toward as this
  refactor effort continues.
- **TrialController**: Loses its `StatementRepository` dependency and
  the `statements` field it fed, once that content is available via the
  transcript instead (User Story 4).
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
- **SC-004**: Zero changes to any request/response JSON shape, HTTP
  status code, or database column as a result of this refactor.
- **SC-005**: Every module touched by User Story 3 has its code split
  into `domain/`, `web/` (+ `dto/`), and `service/` (+ `dto/`,
  `exception/`) subpackages, including `auth` itself renamed from
  `controller/` to `web/`, verifiable by directory listing.
- **SC-006**: `TrialStateResponse` no longer has a `statements` field,
  and `TrialController` no longer depends on `StatementRepository`
  (verifiable by reading the controller's fields and constructor).
- **SC-007**: `TrialMember`, `TrialMemberId`, and `TrialMemberRepository`
  are found under `trial/domain/`, not `member/`, and the `member`
  package contains only `Member`-related code (verifiable by directory
  listing).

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
