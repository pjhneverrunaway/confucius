# Feature Specification: Trial Message Store

**Feature Branch**: `002-trial-message-store`

**Created**: 2026-12-03

**Status**: Draft

**Input**: User description: "Kafka Streams + RocksDB storage for trial
messages: replace direct-Postgres persistence of SystemMessage and
ChatMessage with a Kafka Streams application that writes to a local
RocksDB state store, keyed by trialId. This is the storage-swap piece only
(per wiki/Chat Routing System Design.md), scoped to a single server
instance for now — no Interactive Query, no connect-info endpoint, no
multi-instance activeHost routing yet (that's a later feature once there's
actually more than one instance). Trial, TrialMember, Statement,
VerdictRequest, and Verdict stay in Postgres exactly as 001-trial-lifecycle
already built them — this feature only concerns the two high-frequency,
real-time event types (system messages and chat messages). Builds on top
of 001-trial-lifecycle: SystemMessage already exists there backed by
Postgres (SystemMessageService, SystemMessageRepository) and will need to
be rewired onto this feature's store once it exists; ChatMessage was
deferred in 001-trial-lifecycle specifically so it could be built against
this feature instead of Postgres from the start."

## Clarifications

### Session 2026-12-03

- Q: When the server restarts and the local RocksDB store is still
  rebuilding from the Kafka changelog, how should a read for that trial's
  history behave in the meantime? → A: Fail clearly with a retryable
  error during restoration; caller decides whether/when to retry
  (consistent with FR-005), no blocking wait.
- Q: Should a running Kafka broker (via Docker) become a required local
  dependency for running this app at all, including for automated tests,
  the same way Postgres+Liquibase already are? → A: Yes — Kafka (Docker)
  required for local dev; Testcontainers-Kafka for integration tests,
  same pattern as Postgres+Liquibase. No embedded/in-memory substitute.
- Q: Should a client be able to safely resend a chat message (e.g. after a
  WebSocket delivery failure) without creating a duplicate? → A: Yes — via
  a client-supplied nonce scoped to (trial, member); a resend with an
  already-seen nonce must never create a second stored message, and this
  specific guarantee (no state where the message is stored but the nonce
  isn't, or vice versa, even across a crash) must be proven by a dedicated
  fault-injection ("chaos") test, not just relied on by citation — this is
  the correctness-critical part of the whole feature.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Durable, ordered event storage without a database round-trip (Priority: P1)

A trial-scoped event — a system message (member joined, member ready,
etc.) or, once 001-trial-lifecycle's free-argument chat is built against
this feature, a chat message — needs to be written and made available to
both members in real time, without the write path depending on a
relational database commit. The event is recorded in the exact order it
occurred for that trial, and remains available for as long as the trial is
active.

**Why this priority**: this is the entire reason this feature exists —
replacing SystemMessage/ChatMessage's current direct-Postgres write path
(001-trial-lifecycle) with something that doesn't pay a relational-database
round-trip per message, while never losing or reordering anything.

**Independent Test**: Produce several events for the same trial in quick
succession from both members concurrently (interleaved system messages and
chat messages); confirm the retrieved order matches actual send order and
nothing is missing, with no write to the relational database on that path.

**Acceptance Scenarios**:

1. **Given** a trial with two active members, **When** one member's action
   produces a trial-scoped event, **Then** that event is durably recorded
   and retrievable immediately, without a synchronous write to the
   relational trial database.
2. **Given** both members produce events for the same trial in rapid
   succession, **When** the events are retrieved, **Then** they appear in
   the exact order they were produced, with no gaps or duplicates.

---

### User Story 2 - History survives a server restart (Priority: P2)

If the server process hosting a trial's events restarts (deploy, crash,
scheduled restart), the trial's message history already recorded before
the restart is not lost — it's available again once the server comes back
up, without replaying anything from the relational database.

**Why this priority**: the value of moving messages out of the relational
database collapses if a routine restart wipes everything — this is what
makes the swap safe to rely on, not just faster.

**Independent Test**: Record a trial's message history, restart the server
process, then request that trial's full history again and confirm it is
identical to before the restart.

**Acceptance Scenarios**:

1. **Given** a trial with recorded message history, **When** the server
   process restarts, **Then** the trial's full message history is
   available again after restart, with no data loss and no change in
   order.
2. **Given** the server has just restarted and is still rebuilding its
   local store from the Kafka changelog, **When** a read for that trial's
   history is attempted, **Then** it fails clearly with a retryable error
   rather than blocking or returning incomplete data — the caller decides
   whether/when to retry.

---

### User Story 3 - Safe client resend via nonce (Priority: P2)

A member sends a chat message tagged with a client-generated nonce. If the
WebSocket round-trip fails (the client never confirms delivery) and the
client resends the identical content with the same nonce, the system
recognizes it as the same send attempt — it does not store a second copy,
and the member still ends up receiving the (already-recorded) message.

**Why this priority**: moving off a relational database already buys
per-message durability (User Story 1), but a flaky real-time connection is
exactly the scenario this store needs to handle gracefully — without this,
members would see duplicate chat messages every time their WebSocket
briefly drops.

**Independent Test**: Send a chat message with a given nonce, simulate the
client never getting a delivery confirmation, resend the identical content
with the same nonce, and confirm only one message is ever recorded for
that trial — not two.

**Acceptance Scenarios**:

1. **Given** a member sends a chat message with a nonce for the first
   time, **When** it's recorded, **Then** exactly one message is stored,
   and that nonce is marked as seen for that member in that trial.
2. **Given** a member resends a chat message with a nonce already seen for
   that trial and member, **When** it's processed, **Then** no new message
   is stored — the system treats it purely as a delivery retry, not a new
   message.

---

### Edge Cases

- What happens when the underlying message transport is temporarily
  unavailable at write time? The write fails clearly and visibly to the
  caller — it is never silently dropped, and nothing here retries
  automatically on the caller's behalf (consistent with
  001-trial-lifecycle's "surface the error, let the caller decide"
  posture for its own failure cases).
- What happens to a read request for a trial whose local store is still
  restoring from the Kafka changelog after a restart? It fails clearly
  with a retryable error — it does not block until restoration finishes
  and does not serve partial/stale data (see Clarifications).
- What happens to SystemMessage rows already written to the relational
  database by 001-trial-lifecycle before this feature existed? Out of
  scope — this feature defines the storage substrate going forward; no
  retroactive migration/backfill of historical rows is addressed here.
- What happens if two events for the same trial are produced at the exact
  same wall-clock instant from different members? Order is still
  deterministic and total — assigned by the store itself, never inferred
  from wall-clock timestamps.
- What happens if the server crashes partway through recording a chat
  message and marking its nonce as seen, before either is durably
  committed? The system self-heals on the next attempt: if the nonce is
  found but the corresponding message is missing, the message is
  (re-)written using the seq already associated with that nonce, rather
  than treated as a pure duplicate or as an error.
- What happens if a nonce is found AND its message already exists? The
  request is a pure delivery retry — the existing message is
  re-delivered to the caller, nothing is written again.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST durably persist every trial-scoped event (system
  message or chat message) before considering it successfully recorded.
- **FR-002**: System MUST preserve the exact per-trial creation order of
  all persisted events, retrievable as a single ordered sequence.
- **FR-003**: System MUST make a trial's full event history available for
  synchronous, local reads — without a network round-trip to the
  relational datastore used elsewhere in this project.
- **FR-004**: System MUST retain a trial's full event history across a
  server process restart, without relying on the relational datastore to
  reconstruct it. While the local store is still restoring from the Kafka
  changelog after a restart, a read for that trial MUST fail clearly with
  a retryable error rather than block or return partial/stale data.
- **FR-005**: System MUST fail clearly (not silently drop) an attempt to
  record an event when the underlying storage/transport is unavailable, so
  the caller can decide how to handle it.
- **FR-006**: System MUST NOT require every trial-scoped event write to
  block on a relational-database transaction — that synchronous dependency
  is exactly what this feature removes.
- **FR-007**: System MUST deduplicate chat messages by a client-supplied
  nonce scoped to (trial, member) — a resend with an already-seen nonce
  for that trial and member MUST NOT create a second stored message.
- **FR-008**: System MUST guarantee that, for any single incoming
  chat-message-with-nonce request, "the message is stored" and "the nonce
  is marked seen" become true together, with no permanently-stranded
  partial state — if a later attempt finds the nonce marked seen but the
  message missing, it MUST repair by writing the message rather than
  treating it as a no-op duplicate or an error. This guarantee MUST be
  verified by an automated test: a deterministic test that pre-seeds
  exactly this partial state (nonce recorded, message absent) and asserts
  the repair happens is required now; a true process-kill fault-injection
  test that validates the partial state actually arises the way assumed
  is a tracked follow-up, not required before this feature ships.

### Key Entities *(include if feature involves data)*

- **Trial Transcript**: the ordered sequence of all SystemMessage and
  ChatMessage records for one trial, keyed by trialId — named after
  001-trial-lifecycle's existing "chat transcript" term rather than
  generic "event" vocabulary, since a system message and a chat message
  are different shapes with different rules (only chat messages need
  nonce dedup), not one interchangeable envelope type. Both message types
  already exist conceptually in 001-trial-lifecycle; this feature only
  changes where/how that stream is written and read, not what a system
  message or chat message means.
- **Seen Nonce Record**: tracks which (trialId, memberId, nonce)
  combinations have already produced a stored chat message, so a resend
  can be recognized and short-circuited instead of duplicated (FR-007,
  FR-008).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Zero message loss and zero reordering across 100% of
  produced events for a trial, even when events are produced faster than
  a relational database could have committed them one at a time.
- **SC-002**: Reading a trial's full event history completes with no
  observable network round-trip to the relational database.
- **SC-003**: 100% of a trial's event history recorded before a server
  restart is present, and in the same order, immediately after the server
  comes back up.
- **SC-004**: Zero duplicate stored messages and zero permanently-missing
  messages across any number of same-nonce resends, including from the
  specific partial state where the nonce is marked seen but the message
  is missing — verified now by a deterministic test that pre-seeds that
  exact state; verified later, as a tracked follow-up, by a true
  process-kill fault-injection test.

## Assumptions

- Per the project's Learning-Value-Driven Technical Choices principle
  (constitution.md Principle II), the concrete mechanism is a deliberate
  choice already made outside this spec (Kafka Streams with a local
  RocksDB-backed state store, per `wiki/Chat Routing System Design.md`) —
  this spec describes the externally observable guarantees that mechanism
  must provide, not a requirement to evaluate alternatives.
- Scoped to a single running server instance for now — no multi-instance
  routing, server discovery, or cross-instance delivery (that remains a
  separate, later feature, per 001-trial-lifecycle's research.md §7).
- `Trial`, `TrialMember`, `Statement`, `VerdictRequest`, and `Verdict`
  remain in Postgres exactly as 001-trial-lifecycle already built them;
  this feature only concerns the two high-frequency real-time event types
  (system messages, chat messages).
- 001-trial-lifecycle's already-built `SystemMessage` persistence
  (Postgres-backed) will be rewired onto this feature's store once it
  exists; `ChatMessage`'s send/persist/push implementation
  (001-trial-lifecycle's deferred User Story 4) will be built directly
  against this feature instead of Postgres.
- Eventually loading this event history into Postgres on a schedule (for
  durable analytics/history) is a distinct, separate concern (CDC-style),
  not addressed by this feature — see 001-trial-lifecycle's research.md §7
  "Transactional Outbox + Debezium/Kafka Connect CDC" item.
- A running Kafka broker (via Docker) is a required local dependency for
  running this app at all, the same way Postgres+Liquibase already are —
  no embedded/in-memory substitute. Integration tests run against a real
  broker via Testcontainers, extending 001-trial-lifecycle's research.md
  §5 pattern (always test against the real thing) to Kafka.
- FR-008/SC-004's primary safety net is application-level repair logic
  (detect "nonce seen, message missing" and rewrite the message using the
  already-assigned seq), not reliance on Kafka Streams' task-commit
  ordering alone — the latter is a real, documented mechanism (all of a
  task's state-store cache writes flush together, before the
  producer/changelog flush, before the consumer offset commit) but is a
  secondary backing argument, not the thing being tested directly.
- The true process-kill fault-injection test (validating that the
  "nonce seen, message missing" partial state actually arises the way
  assumed, under this codebase's real Kafka/RocksDB versions and
  configuration) is a deliberately deferred, tracked follow-up — not
  required before this feature ships, per an explicit decision to trust
  the deterministic test + repair logic for now and close the gap later.
- The per-trial next-seq counter is not a separate durable store — it's
  an in-memory cache-aside layer (plain `HashMap`, not `ConcurrentHashMap`,
  since a Kafka Streams task processes one partition single-threaded) in
  front of the message store's own last-seq lookup (an O(log n)
  `seekForPrev`-style range query), which remains the sole source of
  truth; the cache is always safely rebuildable and never needs its own
  fault tolerance.
- Default Kafka Streams processing-exception handling (Kafka 3.9+'s
  `LogAndFailProcessingExceptionHandler`, which fails the task rather
  than skipping the record) MUST be preserved, and application code MUST
  NOT catch-and-swallow an exception thrown by a state-store write — both
  are load-bearing for FR-008.
- Unread-message-count tracking (a `Trial.last_seq` / `TrialMember.read_seq`
  Postgres schema addition, fed by events this feature forwards
  downstream via `context.forward()`) is explicitly out of scope for this
  feature — it depends on this feature's output but is its own,
  separate, later spec-kit feature, since it also amends
  001-trial-lifecycle's existing Postgres schema.
