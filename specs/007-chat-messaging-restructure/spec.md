# Feature Specification: Chat Package Flattening (transcript/ + readstate/ + nonce/ → mechanism-grouped top-level folders)

**Feature Branch**: `007-chat-messaging-restructure`

**Created**: 2026-12-29

**Status**: Draft — living document, see Process Note below

**Input**: User description: "Continuation of 006-message-structure-refactor. The merge
unified message/systemmessage/readstate under chat/, but the result
(transcript/{model,dto,service,topology}, readstate/{model,listener,...},
nonce/{model,dto}) is still hard to navigate: Kafka processors, consumers, producers,
Spring event listeners, and plain business logic are mixed together or nested inside
sub-domain folders that don't map to how a reader actually looks for things (e.g.
readstate/listener/ mixes a genuine @KafkaListener with two unrelated Spring
@EventListener classes, just because all three end in 'Listener'). Flatten chat/ into
top-level folders grouped by actual communication mechanism instead, matching the
granularity trial/ already uses (service/trial/dto, service/statement/dto — per-feature
dto folders, not one shared bucket). No behavior change anywhere — pure package
reorganization, plus pulling a few records (SystemMessagePush/ChatMessagePush,
ReadAckRequest) out of being nested inside the classes that use them."

## Process Note

Same living-document pattern as `005-code-structure-refactor` and
`006-message-structure-refactor`: this spec exists to track an open-ended,
review-driven structural refactor, not a fixed requirement scoped upfront.

- When a new in-scope finding comes up (internal structure only, no new user-facing
  behavior), add it as a new User Story (if substantial) or FR (if small) directly to
  this file, then propagate into `plan.md`/`tasks.md`.
- Do not spin up a new spec number for additional structural-cleanup items inside
  `chat/` that belong to this same effort.
- If a finding would change externally observable behavior, flag it for discussion
  before folding it in.
- If you are a Claude session picking this up without the prior conversation's
  context: read the **Critical Architectural Constraint** section below before
  touching anything in `chat/`. It is not a default assumption — it is a decision
  record from a direct conversation with the project owner, written down specifically
  so it does not get re-litigated or "fixed" in a future review.

## Critical Architectural Constraint *(read before planning — non-negotiable)*

This project is explicitly **not** hexagonal architecture and **not** clean
architecture. It is a layered architecture with a rich domain, and that choice is
permanent for this codebase — not a temporary or unfinished state to eventually
migrate away from.

- Read [`wiki/Chat Routing System Design.md`](../../wiki/Chat%20Routing%20System%20Design.md)
  before planning. It documents why this service pins both members of a trial to the
  same server instance (Kafka Streams partition ownership, resolved via Interactive
  Query) and why RocksDB — as a Kafka Streams state store — was deliberately chosen
  over a relational engine. The deciding factor was **not** primarily raw append
  speed: it was that Kafka Streams' `num.standby.replicas` failover and
  changelog-based state recovery are a single built-in mechanism tied to the same
  partition-ownership protocol that already drives same-server locality, versus
  hand-building and operating a separate Postgres HA stack (Patroni + etcd + HAProxy +
  PgBouncer) with no automatic link to Kafka's own partition reassignment. This was a
  deliberate, thoroughly-considered, documented tradeoff, not a shortcut.
- Because this service's correctness depends entirely on Kafka Streams' own state
  store and automatic replication/failover behavior, the underlying infrastructure
  (Kafka Streams + RocksDB) will never be swapped out. There is therefore **no
  dependency-inversion goal anywhere in `chat/`**: no repository ports, no
  infrastructure-swappability abstractions. Service classes depend directly on
  concrete infrastructure types (`KeyValueStore`, `KafkaStreams`, `ProcessorContext`)
  exactly the way `trial/`'s services depend directly on Spring Data `JpaRepository`
  with no port/interface in front of it — `trial/` has no intention of migrating off
  JPA either, and its domain/service classes are annotated directly rather than
  abstracted behind an interface. `chat/`'s relationship to Kafka Streams is the same
  kind of permanent, embraced framework dependency.
- This folder restructure is organized purely for **readability and discoverability**
  — grouping classes by actual mechanism so a reader can find "all the Kafka
  processors" or "all the producers" in one place — not for architectural purity,
  swappability, or testability-via-mocking.
- **A future code review or architecture critique that flags "service depends
  directly on infrastructure" or "no repository abstraction" inside `chat/` is a
  known, accepted, and deliberate tradeoff, not a defect to fix.** This decision
  record exists precisely so that point doesn't need to be re-raised or relitigated.

## User Scenarios & Testing *(mandatory)*

<!--
  This feature has no end-user actor — its "users" are whoever next reads, reviews,
  or extends this codebase. Stories below are framed as maintainer journeys, not
  product features, following the same precedent as 005/006.
-->

### User Story 1 - Kafka mechanism classes (processor/producer/consumer/config) are grouped by what they are, not by which feature wrote them (Priority: P1)

A maintainer today has to know that `TranscriptProcessor` and `NonceEvictionProcessor`
(both Kafka Streams `Processor` implementations) live under `transcript/topology/`,
while `NonceEvictionRequestProducer` (a `KafkaTemplate` producer) lives under
`nonce/`, and `LastSeqUpdateListener` (a genuine `@KafkaListener` consumer) lives
under `readstate/listener/` — sharing that folder with `SessionTrialMemberRegistry`
and `TrialDisconnectListener`, which are plain Spring `@EventListener`s for WebSocket
session lifecycle (`SessionSubscribeEvent`/`SessionDisconnectEvent`) and have nothing
to do with Kafka at all. The "Listener" suffix is the only thing those three classes
share. A maintainer should be able to open `chat/messaging/kafka/` and immediately see
every processor in `streams/processor/`, every producer in `producer/`, every consumer
in `consumer/`, and every topic/bean config in `config/` — regardless of which prior
feature (002, 003) originally wrote each class.

**Why this priority**: This is the core legibility problem motivating the whole
refactor — mechanism classes are currently grouped by original feature, not by what
they actually are, and "Listener" is used for two unrelated Spring concepts.

**Independent Test**: Open `chat/messaging/kafka/`; every processor, producer,
consumer, and config class is visible at the expected mechanism-named subfolder with
no cross-mechanism class sharing a folder.

**Acceptance Scenarios**:

1. **Given** `chat/messaging/kafka/streams/processor/`, **When** a maintainer lists
   its contents, **Then** they see `TranscriptProcessor`, `NonceEvictionProcessor`,
   `OutboxRelayProcessor`, and `SeqCache` — every Kafka Streams `Processor`
   implementation plus the task-local cache only `TranscriptProcessor` uses — and
   nothing else.
2. **Given** `chat/messaging/kafka/consumer/`, **When** a maintainer lists its
   contents, **Then** they see only genuine `@KafkaListener` classes
   (`LastSeqUpdateListener`), with no Spring `@EventListener` class present.
3. **Given** `chat/event/`, **When** a maintainer lists its contents, **Then** they
   see `SessionTrialMemberRegistry` and `TrialDisconnectListener` — Spring
   `@EventListener` classes for WebSocket session lifecycle — with no Kafka import
   anywhere in either file.

---

### User Story 2 - chat/ is flattened to top-level model/service/websocket/event/messaging folders, with no transcript/readstate/nonce sub-domain wrapper (Priority: P1)

A maintainer today has to additionally know which of three sub-domain names
(`transcript/`, `readstate/`, `nonce/`) a given concept was filed under before they
even get to the mechanism-grouping problem above — three parallel
`model/dto/service/...` trees that mostly exist because of when each piece was
written (002-trial-message-store, 003-unread-tracking), not because of any real
boundary between them; they're all one chat pipeline. `chat/` should have exactly one
`model/` and one `service/` folder, not three sets of near-identical subfolder names
nested one level deeper.

**Why this priority**: Equally foundational to Story 1 — without this flattening, the
mechanism-grouping from Story 1 would still be duplicated three times over per
sub-domain.

**Independent Test**: Search for any directory literally named `transcript/`,
`readstate/`, or `nonce/` under `chat/`; none exist. Every record (`TranscriptEntry`,
`ChatMessageEntry`, `SystemMessageEntry`, `SystemMessageType`, `TranscriptKey`,
`NonceKey`, `ReadSeqKey`) lives in one `chat/model/`; every plain business-logic
service (`SystemMessageService`, `TranscriptReader`, `ReadSeqCache`,
`ReadSeqFlushScheduler`) lives in one `chat/service/`.

**Acceptance Scenarios**:

1. **Given** the `chat/` package tree, **When** a maintainer searches for directories
   named `transcript`, `readstate`, or `nonce`, **Then** none are found.
2. **Given** `chat/model/`, **When** a maintainer lists its contents, **Then** every
   plain data record used anywhere in `chat/` (entries, keys, the system-message type
   enum) is present in this one folder.
3. **Given** `chat/service/`, **When** a maintainer lists its contents, **Then**
   `SystemMessageService`, `TranscriptReader`, `ReadSeqCache`, and
   `ReadSeqFlushScheduler` are all present, with `StoreRestoringException` under
   `chat/service/exception/`.

---

### User Story 3 - Wire-contract records are extracted from being nested inside the classes that consume/produce them, into a dto/ folder scoped to that specific class (Priority: P2)

Today, `TranscriptProcessor` privately nests `SystemMessagePush` and
`ChatMessagePush` (the shape pushed to WebSocket subscribers), and
`ReadAckController` privately nests `ReadAckRequest` (the shape a STOMP client
sends). Both are invisible unless a maintainer already knows to open that specific
class and read past its fields to find the nested record — the exact "hidden,
hard-to-discover" problem the project owner flagged from direct experience with this
code. Each of these record types, plus the existing wire-shape records
(`ChatMessageRequested`, `SystemMessageRequested`, `NonceEvictionRequested`), should
be a top-level class in a `dto/` folder scoped to the specific class whose contract it
is — mirroring `trial/`'s existing convention of per-feature dto folders
(`service/trial/dto/`, `service/statement/dto/`) rather than one shared top-level dto
bucket that doesn't signal which class actually owns the shape.

**Why this priority**: A real discoverability fix, but narrower in blast radius than
Stories 1-2 — it only touches a handful of record types, not the whole tree.

**Independent Test**: Grep for `record SystemMessagePush`, `record ChatMessagePush`,
and `record ReadAckRequest` nested inside another class; none are found nested — each
is its own top-level file under the relevant `dto/` folder.

**Acceptance Scenarios**:

1. **Given** `chat/messaging/kafka/streams/processor/dto/`, **When** a maintainer
   lists its contents, **Then** they see `ChatMessageRequested`,
   `SystemMessageRequested`, `NonceEvictionRequested`, `SystemMessagePush`, and
   `ChatMessagePush` as standalone top-level classes.
2. **Given** `TranscriptProcessor.java`, **When** a maintainer reads it, **Then** it
   contains no nested record declarations — only imports of the now-extracted types.
3. **Given** `chat/websocket/controller/dto/`, **When** a maintainer lists its
   contents, **Then** they see `ReadAckRequest` as a standalone top-level class, and
   `ReadAckController.java` contains no nested record declaration.

---

### Edge Cases

- `SeqCache`'s placement under `streams/processor/` (not a shared top-level location)
  is deliberate: it is used only by `TranscriptProcessor`, and its core safety
  invariant — a plain `HashMap`, not `ConcurrentHashMap` — depends specifically on
  Kafka Streams' guarantee that one task processes one partition single-threaded.
  That invariant is a Kafka-Streams-execution-model fact, not a general-purpose
  caching utility, so it stays physically next to its sole caller rather than in a
  neutral cache location.
- `SystemMessageRequested` is consumed inside `TranscriptProcessor` (via
  `processSystemMessageRequested`) but constructed by `SystemMessageService`, which
  sits in `chat/service/` — outside `messaging/kafka/` entirely, and is called from
  other domains (`TrialService`, `StatementService`). It still belongs in
  `streams/processor/dto/`, not a neutral shared location: it is fundamentally the
  wire contract the processor defines and consumes, and `SystemMessageService`
  importing it from there is the same pattern as any caller importing a published
  request/contract type from the module that owns it.
- `ChatMessageRequested` currently has exactly one real caller
  (`TranscriptProcessor`, as a deserialization target) — there is no production
  code yet that constructs and sends it (the member-facing "send a chat message"
  endpoint does not exist yet; only tests drive Kafka directly with raw JSON matching
  its shape). If/when that endpoint is built, it will need to import
  `ChatMessageRequested` from `streams/processor/dto/` the same way
  `SystemMessageService` already does for `SystemMessageRequested` — this is a known,
  accepted forward-reference, not a defect.
- `TranscriptKey.serde()`, `TranscriptEntry.serde(ObjectMapper)`, and
  `NonceKey.serde()` stay as static factory methods on their own record types in
  `chat/model/`, keeping their Kafka `Serde`/`Serdes` imports, rather than being
  extracted to a separate serde-factory class. Each has exactly one caller
  (`TranscriptTopology`), and per the Critical Architectural Constraint above there
  is no infrastructure-swap goal that would justify the extra indirection — this is
  intentional, not an oversight to clean up later.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: `transcript/`, `readstate/`, and `nonce/` MUST NOT exist as packages
  under `chat/` after this refactor. Every class currently in them MUST move to one
  of: `chat/model/`, `chat/service/` (with `chat/service/exception/` for
  `StoreRestoringException`), `chat/websocket/controller/` (with
  `chat/websocket/controller/dto/`), `chat/event/`, or `chat/messaging/kafka/...`.
- **FR-002**: `chat/messaging/kafka/` MUST be organized by communication mechanism:
  `config/` (topic/template bean declarations: `ChatKafkaConfig`), `producer/`
  (`NonceEvictionRequestProducer`), `consumer/` (genuine `@KafkaListener` classes
  only: `LastSeqUpdateListener`), and `streams/` (Kafka Streams-specific, split
  further into `config/` for `TranscriptTopology` and `processor/` for every
  `Processor` API implementation plus `SeqCache`).
- **FR-003**: `LastSeqUpdateListener` MUST move out of the old `readstate/listener/`
  folder into `chat/messaging/kafka/consumer/`. `SessionTrialMemberRegistry` and
  `TrialDisconnectListener` — Spring `@EventListener` classes with no Kafka
  dependency — MUST move into a new `chat/event/` folder instead, so no folder mixes
  a Kafka consumer with unrelated Spring event listeners just because their class
  names both end in "Listener".
- **FR-004**: `ReadAckController` MUST move to `chat/websocket/controller/`. Its
  currently-nested `ReadAckRequest` record MUST be extracted into
  `chat/websocket/controller/dto/ReadAckRequest.java` as a standalone top-level
  class.
- **FR-005**: `TranscriptProcessor`'s currently-nested `SystemMessagePush` and
  `ChatMessagePush` records MUST be extracted into standalone top-level classes
  under `chat/messaging/kafka/streams/processor/dto/`, alongside the existing
  `ChatMessageRequested`, `SystemMessageRequested`, and `NonceEvictionRequested`
  (moved from their current `transcript/dto/`/`nonce/dto/` locations into this same
  folder).
- **FR-006**: This refactor MUST NOT change any externally observable behavior —
  same Kafka topics, same topology semantics (what gets produced, consumed, stored,
  and pushed, and in what order), same WebSocket delivery behavior, same
  read-ack/flush/nonce-eviction timing and semantics, same outbox→CDC→Kafka Streams
  pipeline, same STOMP request/response wire shapes. `TranscriptProcessor`'s internal
  logic (seq assignment, the three-way nonce dedup/repair branch) MUST remain inside
  `TranscriptProcessor` itself — explicitly not extracted into a separate service
  class, per direct discussion with the project owner (threading `KeyValueStore`
  instances through a separate service as method parameters was considered and
  rejected as unnecessary ceremony for a codebase with no dependency-inversion goal).
- **FR-007**: No repository interface/port MUST be introduced for the Kafka Streams
  state stores (`messageStore`, `nonceStore`) anywhere in this refactor. `KeyValueStore`
  remains a direct dependency obtained via `Processor.init(context)`, exactly as
  today. `TranscriptKey.serde()`, `TranscriptEntry.serde()`, and `NonceKey.serde()`
  MUST remain colocated with their record types in `chat/model/`, keeping their
  Kafka `Serde` imports — see Critical Architectural Constraint and Edge Cases above.
- **FR-008**: Every test file under `src/test/java/com/pjh/confucius/chat/` MUST be
  relocated to mirror the new main source layout (e.g. tests currently under
  `chat/transcript/topology/` and `chat/nonce/` move to mirror wherever their
  subject class now lives), with no change to any test's assertions beyond
  import-path/nested-class-reference updates required by the move itself.
- **FR-009**: Import paths in `trial/service/trial/TrialService` and
  `trial/service/statement/StatementService` (both call
  `SystemMessageService.append(...)`) MUST be updated to the new
  `chat/service/SystemMessageService` and `chat/model/SystemMessageType` locations,
  with no other change to either class.
- **FR-010**: `SessionTrialMemberRegistry` MUST be renamed to
  `SessionSubscriptionListener` — found during post-implementation review to
  be the only class in `chat/event/` whose name didn't read as a listener,
  despite being one (an `@EventListener` on `SessionSubscribeEvent`, exactly
  like its sibling `TrialDisconnectListener` is on `SessionDisconnectEvent`).
  No behavior change — rename only.
- **FR-011**: `ReadSeqCache.recordRead`/`.get` MUST take a `ReadSeqKey`
  directly instead of two raw `UUID` parameters that get re-wrapped into a
  `ReadSeqKey` internally — found during post-implementation review:
  `TrialDisconnectListener` already holds a `ReadSeqKey` (from
  `SessionSubscriptionListener.remove()`) and was decomposing it into
  `trialId`/`memberId` only to have `ReadSeqCache.get` immediately
  reconstruct the same key, pure ceremony with no benefit. `ReadAckController`
  (which starts from two raw UUIDs, not an existing key) constructs a
  `ReadSeqKey` at the call site instead. No behavior change — call-site
  simplification only.

### Key Entities

- **chat/model/** — every plain stored/pushed data shape, flattened from the three
  former sub-domains: `TranscriptEntry`, `TranscriptKey`, `ChatMessageEntry`,
  `SystemMessageEntry`, `SystemMessageType`, `NonceKey`, `ReadSeqKey`.
- **chat/service/** — the stable call-in surface other features use plus
  readstate's business logic: `SystemMessageService`, `TranscriptReader`,
  `ReadSeqCache`, `ReadSeqFlushScheduler`; `exception/StoreRestoringException`.
- **chat/websocket/controller/** — the one STOMP controller in `chat/`:
  `ReadAckController`; `dto/ReadAckRequest`.
- **chat/event/** — Spring `@EventListener` classes reacting to WebSocket session
  lifecycle, explicitly not Kafka: `SessionTrialMemberRegistry`,
  `TrialDisconnectListener`.
- **chat/messaging/kafka/** — every Kafka-mechanism class, grouped by what it is:
  - *config/*: `ChatKafkaConfig` (topic/template beans).
  - *producer/*: `NonceEvictionRequestProducer`.
  - *consumer/*: `LastSeqUpdateListener` (the one genuine `@KafkaListener`).
  - *streams/config/*: `TranscriptTopology` (topology builder).
  - *streams/processor/*: `TranscriptProcessor`, `NonceEvictionProcessor`,
    `OutboxRelayProcessor`, `SeqCache`.
  - *streams/processor/dto/*: `ChatMessageRequested`, `SystemMessageRequested`,
    `NonceEvictionRequested`, `SystemMessagePush`, `ChatMessagePush`.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: No directory named `transcript`, `readstate`, or `nonce` exists
  anywhere under `chat/` (verifiable by directory search).
- **SC-002**: `chat/messaging/kafka/consumer/` contains only genuine
  `@KafkaListener`-annotated classes; `chat/event/` contains only Spring
  `@EventListener`-annotated classes with zero Kafka imports (verifiable by reading
  each class's annotations and imports).
- **SC-003**: Zero record types are declared nested inside another class anywhere
  under `chat/` (verifiable by grepping for `record ` indented inside a class body
  across the package).
- **SC-004**: The full existing automated test suite covering `chat/` (including
  the outbox→CDC→Kafka Streams pipeline and read-ack/flush/nonce-eviction behavior)
  passes without any change to test assertions — only import-path and
  relocated-nested-class-reference updates required by the move itself are
  permitted, same bar 005/006 set.
- **SC-005**: `TranscriptProcessor.java`'s business logic (seq assignment, the
  nonce dedup/repair branch) is unchanged line-for-line in substance — only its
  imports change to reflect moved types.
- **SC-006**: `trial/service/trial/TrialService.java` and
  `trial/service/statement/StatementService.java` compile against the new
  `chat/service/SystemMessageService` location with no behavior change.

## Assumptions

- This is an internal consistency/maintainability pass — no new user-facing
  capability is introduced, same framing as 005/006.
- The "send a chat message" member-facing endpoint does not exist yet in
  production code; `ChatMessageRequested` is currently exercised only by tests
  driving Kafka directly. Building that endpoint is explicitly out of scope here.
- `trial/`, `auth/`, and `outbox/` are out of scope beyond the import-path fixes
  named in FR-009 — no restructuring of those packages is part of this feature.
- The project owner has explicitly instructed that no dependency-inversion /
  repository-port / infrastructure-swappability work be introduced anywhere in this
  refactor (see Critical Architectural Constraint) — this is a permanent project
  stance, not a scope boundary unique to this one feature.
