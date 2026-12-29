# Feature Specification: Chat Feature Structure Refactor (message/ + systemmessage/ + readstate/ → chat/)

**Feature Branch**: `006-message-structure-refactor`

**Created**: 2026-12-29

**Status**: Draft — living document, see Process Note below

**Input**: User description: "Refactor the message/ feature's code structure, continuing
005-code-structure-refactor's explicitly-deferred scope (its plan.md named message/,
platform/, and readstate/ as candidates for "a future amendment to this same spec" but
didn't touch them). Started as a message/-only pass, then grew during review: message/
(16 classes), systemmessage/ (2 classes), and readstate/ (7 classes) are really one
feature wearing three different package names — they are each part of the same chat
pipeline (produce a transcript entry or a nonce-eviction request or a read-ack, store
it, push it) and were only ever split because they were written at different times
(002-trial-message-store, 003-unread-tracking). They belong together under one `chat/`
package, organized by pipeline role (topology/processor, producer, listener, scheduler,
store/cache, record/model, service, web) rather than the `domain/web/service` convention
005 used for its REST+JPA modules — `chat/` has no JPA entity and only one controller,
so that convention doesn't fit. Also in scope: several classes across all three
packages still have hand-written constructors instead of Lombok's
@RequiredArgsConstructor, same inconsistency 005 already fixed elsewhere; and
platform/kafka/KafkaStreamsConfig.java declares topic/template beans that exist solely
for this pipeline and a bridge bean that can be eliminated, both of which belong with
chat/ instead of platform/kafka/. This is an open-ended, review-driven structural
refactor like 005 was — no new user-facing behavior, folder reorganization + Lombok
convergence + config relocation, with additional findings expected to be added as the
code gets reviewed (same living-spec pattern as 005's Process Note)."

## Process Note

Same situation as `005-code-structure-refactor`: this spec was not scoped upfront
from a fixed requirement — it exists to track an open-ended, in-progress manual code
review, now spanning `message/`, `systemmessage/`, and `readstate/` (unifying into
`chat/`) plus the `platform/kafka/` config that belongs with them. **Treat this spec
as a living document, not a frozen snapshot:**

- When a new in-scope finding comes up (internal structure only, no new user-facing
  behavior), add it as a new User Story (if substantial) or FR (if small) directly to
  this file, then propagate the change into `plan.md`/`tasks.md` so all three stay in
  sync.
- Do not spin up a new spec number for additional structural-cleanup items that
  belong to this same effort.
- If a finding would change externally observable behavior, flag it for discussion
  before folding it in — don't silently expand scope.
- If you are a Claude session picking this up without the prior conversation's
  context: this note *is* the instruction — there is no separate authority telling
  you to keep this spec open, this file is it.

## User Scenarios & Testing *(mandatory)*

<!--
  This feature has no end-user actor — its "users" are whoever next reads, reviews,
  or extends this codebase. Stories below are framed as maintainer journeys, not
  product features, but still follow the same priority/independent-test discipline
  (005-code-structure-refactor precedent).
-->

### User Story 1 - message/, systemmessage/, and readstate/ merge into one chat/ package, organized by pipeline role (Priority: P1)

A maintainer today has to know that chat is spread across three packages —
`message/` (16 classes: Kafka Streams processors, the topology wiring them,
outbox/nonce-eviction producers, request/event records, a seq cache, a restore-time
exception), `systemmessage/` (2 classes: the service other features call to append a
system message, and its type enum), and `readstate/` (7 classes: read-ack cache,
flush scheduler, STOMP session listeners, a WebSocket controller) — with no single
name tying them together, even though they're all the same pipeline: produce a
transcript entry, a nonce-eviction request, or a read-ack; store it; push it. They
only live apart because they were written in different features
(002-trial-message-store, 003-unread-tracking). A maintainer should be able to open
one `chat/` package and tell at a glance which classes are "the pipeline wiring,"
which "produce into it," which "react to session/connection events," which are
"plain data carried through it," and which is "the stable call-in surface other
features use" — without that grouping being forced into `domain/web/service`, which
doesn't fit a Kafka Streams + WebSocket pipeline with no JPA entity and only one
controller.

**Why this priority**: The most consequential legibility improvement — three
packages sharing one pipeline, named as if they were unrelated, is a more confusing
state than any single flat package 005 touched.

**Independent Test**: List `message/`, `systemmessage/`, and `readstate/`'s contents
before and after; confirm none of the three packages exist anymore, every class
lives under `chat/` in a subfolder reflecting its actual pipeline role, and nothing
is left at `chat/`'s own root except perhaps a top-level entry point. Testable
without User Story 2.

**Acceptance Scenarios**:

1. **Given** the codebase after this story, **When** listing top-level packages,
   **Then** `message/`, `systemmessage/`, and `readstate/` no longer exist — every
   class that was in them now lives under `chat/`.
2. **Given** `chat/` after this story, **When** listing its contents, **Then**
   classes are grouped into subfolders by pipeline role (e.g. topology/processor,
   producer, listener, scheduler, store/cache, record/model, service, web), not by
   which of the three original packages they came from.
3. **Given** any class that moves, **When** reading its new location, **Then** the
   grouping is discoverable from the folder name alone, without having to read the
   class's own source to understand why it's there.

---

### User Story 2 - Every chat/ class uses Lombok constructor injection (Priority: P2)

A maintainer reading `NonceEvictionRequestProducer`, `NonceEvictionProcessor`,
`OutboxRelayProcessor`, `TranscriptReader`, `TranscriptTopology`,
`TranscriptProcessor` (from former `message/`), or `LastSeqUpdateListener`,
`ReadAckController`, `ReadSeqFlushScheduler`, `TrialDisconnectListener` (from former
`readstate/`) finds a hand-written constructor assigning final fields one by one —
the exact pattern `005-code-structure-refactor` already replaced with Lombok's
`@RequiredArgsConstructor` everywhere else in this codebase (`auth/`, `trial/`,
`statement/`, `member/`, and already-converged `systemmessage/SystemMessageService`).

**Why this priority**: Purely cosmetic/consistency work, same tier 005 gave its own
Lombok convergence story — nothing breaks if skipped, but leaving it undone means
`chat/` is the one remaining place a maintainer sees the old, inconsistent style.

**Independent Test**: Diff each of the ten classes' constructors before and after;
confirm each is now `@RequiredArgsConstructor`-generated with no change to which
dependencies are injected. Testable independently of User Story 1.

**Acceptance Scenarios**:

1. **Given** the ten classes named above, **When** reading their source after this
   story, **Then** none contains a hand-written constructor for dependency
   injection — all use `@RequiredArgsConstructor`.
2. **Given** any class in `chat/` that takes zero constructor dependencies (e.g.
   `ReadSeqCache`, `SessionTrialMemberRegistry`) or is a plain record, **When**
   reviewed, **Then** it's left as-is rather than mechanically forced onto
   `@RequiredArgsConstructor` for its own sake.

---

### User Story 3 - WebSocket session-enforcement classes move from platform/ to auth/ (Priority: P2)

Three of `platform/websocket/`'s four classes —
`SingleSessionWebSocketHandlerDecoratorFactory`, `HttpSessionIdHandshakeInterceptor`,
and `HttpSessionDestructionListener` — exist solely to enforce `004-auth`'s
single-session-per-member rule: each one's own doc comment cites
"004-auth FR-012", "FR-013", or "research.md §6, §4" as the reason it exists.
None of them have anything to do with chat. They only live under
`platform/websocket/` today because that's where the WebSocket endpoint config
happened to be when they were written. `WebSocketConfig.java`, the fourth class in
that package, is different — it configures the actual `/ws` STOMP endpoint and
`/topic`+`/queue` brokers, genuinely shared infrastructure used by both auth's
session-replaced notifications and the chat pipeline — and stays exactly where it is.

**Why this priority**: Same tier as User Story 2 — a package-ownership correction
with no behavior change, not load-bearing for `chat/`'s own pipeline, but folded
into this same effort because it surfaced during this review (per the Process Note)
and the project owner wants it tracked here rather than as a separate spec.

**Independent Test**: Move the three classes into `auth/websocket/service/`
(exact depth/naming may be refined during planning), update their imports and
any references to them, and confirm `WebSocketConfig.java` keeps the exact same
wiring/behavior (its two `import` lines for the moved types are the only
permitted change, since the types they name now live in a different package —
unavoidable once those types move, not a behavior change) and every existing
auth/WebSocket test still passes. Testable independently of User Story 1 and
User Story 2 — this touches `platform/` and `auth/`, not `chat/`.

**Acceptance Scenarios**:

1. **Given** `platform/websocket/` after this story, **When** listing its
   contents, **Then** only `WebSocketConfig.java` remains there.
2. **Given** `auth/websocket/service/` after this story, **When** listing its
   contents, **Then** it contains `SingleSessionWebSocketHandlerDecoratorFactory`,
   `HttpSessionIdHandshakeInterceptor`, and `HttpSessionDestructionListener`, each
   with unchanged behavior.
3. **Given** `WebSocketConfig.java`, **When** read after this story, **Then**
   its endpoint registration, broker configuration, and decorator-factory wiring
   are unchanged — the only diff is its two imports now pointing at
   `auth.websocket.service` instead of its own former package.

---

### User Story 4 - chat-only Kafka config moves out of platform/kafka/ into chat/ (Priority: P2)

`platform/kafka/KafkaStreamsConfig.java` declares four `NewTopic` beans
(`transcriptEntriesRequestedTopic`, `transcriptEntriesRecordedTopic`,
`outboxCdcTopic`, `nonceEvictionRequestedTopic`) and a `transcriptKafkaTemplate`
bean, but every one of them exists solely for the chat pipeline (transcript +
nonce-eviction topics) — `trial/` and `auth/` never touch Kafka directly; they go
through the outbox pattern (`SystemMessageService`, moving into `chat/` via User
Story 1) and never reference these beans or know Kafka Streams is involved. The
`outbox_event` table itself is genuinely platform-level (`trial/`'s
`StatementService` also writes to it), but the CDC-into-Kafka topic declaration and
consumption of that table is 100% chat's concern — `OUTBOX_CDC_TOPIC`'s only
consumer anywhere in this codebase is `TranscriptTopology`'s own sub-topology.
Separately, `KafkaStreamsConfig` also has a `topology(TranscriptTopology
transcriptTopologyBuilder)` bean that does nothing but call `.build()` — a bridge
method that can be eliminated by moving `@Bean public Topology topology()` onto
`TranscriptTopology` itself (a plain `@Component`, which Spring processes in "lite"
`@Bean` mode same as a `@Configuration` class), removing `platform/kafka/`'s import
of `TranscriptTopology` entirely.

The four `NewTopic` beans and the `transcriptKafkaTemplate` bean move into
**`chat/config/kafka/`** — a cross-cutting location within `chat/` rather than
nested under `chat/transcript/` or `chat/nonce/` specifically, since the topic set
spans both sub-pipelines (transcript's own two topics plus the outbox CDC topic feed
both transcript and, via `NonceEvictionRequestProducer`, the nonce sub-pipeline).

**Why this priority**: Same tier as User Story 3 — a package-ownership correction
with no behavior change, surfaced during this review, tracked here per the Process
Note rather than as a separate spec.

**Independent Test**: Move the four `NewTopic` beans and the `transcriptKafkaTemplate`
bean into `chat/config/kafka/`; replace `KafkaStreamsConfig`'s `topology` bridge bean
with a `@Bean` method on `TranscriptTopology` itself; confirm `platform/kafka/`
retains only the generic `kafkaStreams` bean and `startKafkaStreams` listener (which
take whatever `Topology` bean exists, with no reference to `TranscriptTopology` or
any topic name), and every existing test exercising the outbox→CDC→Kafka Streams
pipeline still passes unmodified. Testable independently of User Stories 1-3.

**Acceptance Scenarios**:

1. **Given** `platform/kafka/KafkaStreamsConfig.java` after this story,
   **When** read, **Then** it contains only the `kafkaStreams` bean and
   `startKafkaStreams` listener, with no import of `TranscriptTopology` and
   no `NewTopic`/`KafkaTemplate` beans.
2. **Given** the four `NewTopic` beans and `transcriptKafkaTemplate`,
   **When** read after this story, **Then** they live in `chat/config/kafka/`
   with unchanged topic names, partition counts, and serializer configuration.
3. **Given** `TranscriptTopology`, **When** read after this story,
   **Then** it exposes its own `Topology` as a `@Bean` method and
   `KafkaStreamsConfig`'s former bridge `topology(...)` bean no longer
   exists anywhere.

---

### User Story 5 - Each chat/ sub-package is itself organized by role, not flat (Priority: P2)

User Story 1 stopped one level too early: it split `message/`,
`systemmessage/`, and `readstate/` into `chat/transcript/`, `chat/nonce/`,
and `chat/readstate/`, but left every class flat *within* each of those —
`chat/transcript/` alone still has 14 classes side by side, mixing Kafka
Streams wiring (`TranscriptTopology`, `TranscriptProcessor`,
`OutboxRelayProcessor`), the stable call-in service surface
(`SystemMessageService`, `TranscriptReader`), the stored/pushed data shape
(`TranscriptEntry`, `ChatMessageEntry`, `SystemMessageEntry`,
`TranscriptKey`, `SystemMessageType`), and the incoming wire shape
(`ChatMessageRequested`, `SystemMessageRequested`) — the exact same
flat-dumping-ground problem User Story 1 exists to fix, just one directory
deeper. `chat/nonce/`'s `NonceKey` (data) and `NonceEvictionRequested`
(incoming wire shape) sit flat alongside its two behavior classes; same
for `chat/readstate/`'s `ReadSeqKey`.

**Why this priority**: Same tier as the other structural-correction
stories here — a legibility fix with no behavior change, found during
continued review of User Story 1's own output (per the Process Note).

**Independent Test**: List each of `chat/transcript/`, `chat/nonce/`,
`chat/readstate/`'s contents before and after; confirm every plain data
record moves into a `model/` or `dto/` subfolder (model/ for the
stored/pushed shape — `TranscriptEntry`/`ChatMessageEntry`/
`SystemMessageEntry`/`TranscriptKey`/`SystemMessageType` in `transcript/`,
`NonceKey` in `nonce/`, `ReadSeqKey` in `readstate/`; dto/ for the
incoming wire shape — `ChatMessageRequested`/`SystemMessageRequested` in
`transcript/`, `NonceEvictionRequested` in `nonce/`), `chat/transcript/`'s
Kafka Streams wiring moves into `topology/` and its service surface into
`service/`, and `chat/readstate/`'s three listeners
(`LastSeqUpdateListener`, `SessionTrialMemberRegistry`,
`TrialDisconnectListener`) move into `listener/`. Classes that are the
only representative of their role in a given sub-package (`chat/nonce/`'s
processor and producer; `chat/readstate/`'s cache, scheduler, and
controller) stay at that sub-package's own root rather than each getting
a single-file folder of its own. Testable independently of User Stories
2-4, after User Story 1.

**Acceptance Scenarios**:

1. **Given** `chat/transcript/` after this story, **When** listing its
   contents, **Then** it has `topology/`, `service/`, `model/`, and
   `dto/` subfolders, with nothing but those four left at its own root.
2. **Given** `chat/nonce/` after this story, **When** listing its
   contents, **Then** `NonceEvictionProcessor.java` and
   `NonceEvictionRequestProducer.java` remain at its root,
   `model/NonceKey.java` and `dto/NonceEvictionRequested.java` exist.
3. **Given** `chat/readstate/` after this story, **When** listing its
   contents, **Then** `ReadSeqCache.java`, `ReadSeqFlushScheduler.java`,
   and `ReadAckController.java` remain at its root, `listener/` contains
   the three listener classes, and `model/ReadSeqKey.java` exists.

---

### Edge Cases

- What happens to classes whose role doesn't cleanly fit an obvious category (e.g.
  `SeqCache`, `StoreRestoringException`, `SessionTrialMemberRegistry` — which is
  both a store and an `@EventListener`)? Resolved during planning by looking at
  what each class actually does and who actually calls it, not forced into a
  category that doesn't fit just for the sake of leaving nothing at the root.
- What happens if a future finding (per the Process Note) turns out to actually
  change observable behavior, not just structure? Flagged for discussion before
  being folded into this spec, same discipline 005 used for its own observable
  changes (which were each explicitly called out, never silently absorbed).

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: Every class currently in `message/`, `systemmessage/`, and
  `readstate/` MUST be merged into one `chat/` package, reorganized into a
  subfolder that reflects its actual pipeline role (what the class *is for*, not
  an arbitrary bucket or which of the three original packages it came from) — the
  exact subfolder names and groupings are determined during planning, informed by
  this pipeline's actual shape (Kafka Streams processors/topology, producers,
  session/connection listeners, a scheduler, stores/caches, plain request/event
  records, and the one service-like call-in surface other features use), not
  assumed in advance to match the `domain/web/service` convention 005 used for its
  REST+JPA modules, since `chat/` has no JPA entity and only one controller for
  that convention to apply to.
- **FR-002**: Every class in `chat/` that has one or more constructor-injected
  dependencies MUST use Lombok's `@RequiredArgsConstructor` instead of a
  hand-written constructor, matching the convention already established in
  `auth/`, `trial/`, `statement/`, `member/`, and `systemmessage/SystemMessageService`
  by 005-code-structure-refactor. A class with no meaningful constructor logic to
  generate (e.g. a plain record, or a zero-dependency class like `ReadSeqCache`)
  is not a candidate — same reasoning 005 used for entity factory constructors
  that derive values beyond field assignment.
- **FR-003**: This refactor MUST NOT change any externally observable behavior —
  same Kafka topics, same topology semantics (what gets produced, consumed,
  stored, and pushed, and in what order), same WebSocket delivery behavior, same
  read-ack/flush/nonce-eviction timing and semantics, same
  outbox→CDC→Kafka Streams pipeline. This is a reorganization of where code lives,
  how its constructors are written, and which package Kafka config lives in — not
  what the code does.
- **FR-004**: `SingleSessionWebSocketHandlerDecoratorFactory`,
  `HttpSessionIdHandshakeInterceptor`, and `HttpSessionDestructionListener` MUST
  move out of `platform/websocket/` into `auth/websocket/service/` (exact
  package depth/naming confirmed during planning), reflecting that they exist to
  enforce `004-auth`'s single-session rule, not any chat concern.
  `WebSocketConfig.java` MUST NOT move or change in this pass — it remains in
  `platform/websocket/` as genuinely shared infrastructure.
- **FR-005**: The four `NewTopic` beans (`transcriptEntriesRequestedTopic`,
  `transcriptEntriesRecordedTopic`, `outboxCdcTopic`,
  `nonceEvictionRequestedTopic`) and the `transcriptKafkaTemplate` bean
  currently in `platform/kafka/KafkaStreamsConfig.java` MUST move into
  `chat/config/kafka/`, since none of them are referenced outside the chat
  pipeline. `KafkaStreamsConfig`'s `topology(...)` bridge bean MUST be
  eliminated by exposing `TranscriptTopology`'s own `Topology` as a `@Bean`
  method on `TranscriptTopology` itself. `platform/kafka/` MUST retain only
  the `kafkaStreams` bean and `startKafkaStreams` listener — generic
  machinery that runs whatever `Topology` bean exists without knowing which
  feature built it.
- **FR-006**: Within each of `chat/transcript/`, `chat/nonce/`, and
  `chat/readstate/`, every plain data record MUST move into a `model/`
  subfolder (the stored/pushed shape) or a `dto/` subfolder (the incoming
  wire shape) — never left flat alongside behavior classes. `chat/transcript/`
  MUST additionally split its Kafka Streams wiring into `topology/` and its
  call-in surface into `service/`; `chat/readstate/` MUST group its three
  listener classes into `listener/`. A sub-package's behavior class with no
  sibling of the same role (e.g. `chat/nonce/`'s processor/producer,
  `chat/readstate/`'s cache/scheduler/controller) stays at that
  sub-package's own root rather than getting a single-file folder.

### Key Entities

- **chat/transcript/** — the core message pipeline (chat messages and system
  messages, treated uniformly as transcript entries):
  - *topology/* (Processor API wiring, gains Lombok constructor injection
    (FR-002) where applicable): `TranscriptTopology`, `TranscriptProcessor`,
    `OutboxRelayProcessor`, `SeqCache` (the processor's own private cache
    helper, tightly coupled to it).
  - *service/* (the stable call-in surface other features use, same role a
    service layer plays elsewhere — the one place that name still fits):
    `SystemMessageService` (from former `systemmessage/`), `TranscriptReader`,
    `StoreRestoringException` (thrown/caught only around `TranscriptReader`).
  - *model/* (the stored/pushed data shape): `TranscriptKey`, `TranscriptEntry`,
    `ChatMessageEntry`, `SystemMessageEntry`, `SystemMessageType` (from former
    `systemmessage/`).
  - *dto/* (the incoming wire shape): `ChatMessageRequested`,
    `SystemMessageRequested`.
- **chat/nonce/** — nonce-eviction sub-pipeline, triggered by read-ack flushes:
  - *root* (one representative each, no sibling to group with):
    `NonceEvictionProcessor`, `NonceEvictionRequestProducer` (gains Lombok
    constructor injection).
  - *model/*: `NonceKey`.
  - *dto/*: `NonceEvictionRequested`.
- **chat/readstate/** — read-tracking sub-pipeline (from former `readstate/`):
  - *root* (one representative each): `ReadSeqCache` (zero constructor deps —
    not a Lombok candidate), `ReadSeqFlushScheduler` (gains Lombok constructor
    injection), `ReadAckController` (gains Lombok constructor injection; the
    one controller in `chat/`).
  - *listener/*: `LastSeqUpdateListener`, `TrialDisconnectListener` (both gain
    Lombok constructor injection), `SessionTrialMemberRegistry` (zero
    constructor deps, also doubles as a store — see Edge Cases for exact
    placement).
  - *model/*: `ReadSeqKey`.
- **Kafka config** (`chat/config/kafka/`, now in scope via User Story 4): the
  four `NewTopic` beans and `transcriptKafkaTemplate` move from
  `platform/kafka/KafkaStreamsConfig.java` into this cross-cutting location;
  the `topology(...)` bridge bean is eliminated in favor of a `@Bean` method on
  `TranscriptTopology` itself. `platform/kafka/`'s `kafkaStreams` bean and
  `startKafkaStreams` listener are explicitly excluded from this move —
  generic infrastructure that stays.
- **WebSocket session-enforcement classes** (now in scope via User Story 3):
  `SingleSessionWebSocketHandlerDecoratorFactory`,
  `HttpSessionIdHandshakeInterceptor`, `HttpSessionDestructionListener` — move
  from `platform/websocket/` to `auth/websocket/service/`; not part of
  `chat/`'s own reorganization, tracked here because it's the same kind of
  package-ownership finding. `WebSocketConfig.java` is explicitly excluded from
  this move and stays in `platform/websocket/`.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: `message/`, `systemmessage/`, and `readstate/` no longer exist as
  packages — every class that was in them now lives under `chat/` in a subfolder
  reflecting its pipeline role, with nothing left at `chat/`'s own root except
  perhaps a top-level entry point (verifiable by directory listing).
- **SC-002**: None of `NonceEvictionRequestProducer`, `NonceEvictionProcessor`,
  `OutboxRelayProcessor`, `TranscriptReader`, `TranscriptTopology`,
  `TranscriptProcessor`, `LastSeqUpdateListener`, `ReadAckController`,
  `ReadSeqFlushScheduler`, or `TrialDisconnectListener` contains a hand-written
  constructor for dependency injection (verifiable by reading each class's
  source).
- **SC-003**: The full existing automated test suite (at minimum `chat/`'s own
  tests, plus anything exercising the outbox→CDC→Kafka Streams pipeline or
  read-ack/flush/nonce-eviction behavior) passes without modification to any
  test's assertions — only import-path/constructor-shape changes required by the
  refactor itself are permitted, same bar 005's SC-003 set.
- **SC-004**: `platform/websocket/` contains only `WebSocketConfig.java`;
  `SingleSessionWebSocketHandlerDecoratorFactory`,
  `HttpSessionIdHandshakeInterceptor`, and `HttpSessionDestructionListener` live
  under `auth/websocket/service/` with identical behavior, verified by every
  existing auth/WebSocket test (session-replaced kick, handshake session-id
  capture, HTTP-session-death cleanup) passing unmodified.
- **SC-005**: `platform/kafka/KafkaStreamsConfig.java` contains only the
  `kafkaStreams` bean and `startKafkaStreams` listener, with no import of
  `TranscriptTopology` and no `NewTopic`/`KafkaTemplate` beans; the four
  `NewTopic` beans and `transcriptKafkaTemplate` live in `chat/config/kafka/`
  with unchanged topic names and partition counts; every test exercising the
  outbox→CDC→Kafka Streams pipeline passes unmodified.
- **SC-006**: `chat/transcript/` contains only `topology/`, `service/`,
  `model/`, and `dto/` subfolders at its root; `chat/nonce/` and
  `chat/readstate/` have no plain data record sitting at their own root
  (verifiable by directory listing); `chat/readstate/`'s three listener
  classes live under `listener/`.

## Assumptions

- This is an internal consistency/maintainability pass — no new user-facing
  capability is introduced, same framing as 005.
- `readstate/` — out of scope in this spec's earlier draft — is now fully in
  scope: review determined it's the same pipeline as `message/` and
  `systemmessage/`, just split across packages by when it was written
  (002-trial-message-store vs. 003-unread-tracking), not by any real
  architectural boundary. All three merge into `chat/`.
- `platform/` otherwise remains **out of scope** for this spec, with two narrow,
  deliberate exceptions: User Story 3 pulls three specific classes out of
  `platform/websocket/` into `auth/websocket/service/` because they were found,
  during this review, to actually belong to `004-auth`, not to `platform/`
  broadly or to this spec's own chat subject matter; User Story 4 pulls the
  chat-only Kafka topic/template beans out of `platform/kafka/KafkaStreamsConfig.java`
  into `chat/config/kafka/` for the same reason — found, during this review, to
  belong to chat, not `platform/` broadly. This is not `platform/` as a whole
  coming into scope — `platform/security/`, `platform/web/`,
  `platform/websocket/`'s own `WebSocketConfig.java`, and `platform/kafka/`'s own
  `kafkaStreams`/`startKafkaStreams` (generic Topology-runner infrastructure)
  remain untouched and are separate efforts if and when they're taken up (same
  scope-per-effort discipline already established for this project).
- `domain/web/service` is **not** assumed to be the right convention for
  `chat/` — it was designed for 005's REST+JPA modules (controller + entity +
  repository), and `chat/` has neither a JPA entity nor more than one controller.
  The actual convention is a planning-time decision informed by what this
  pipeline's classes actually are (pipeline role: topology/processor, producer,
  listener, scheduler, store/cache, record/model, service, web), not a foregone
  conclusion carried over from 005 just because 005 used that name.
- The project owner expects this refactor effort to potentially grow further
  (more findings as `chat/` gets reviewed) before it's done, same pattern as
  005 — additional items that stay "internal structure only" are expected to be
  added to this same spec/plan rather than spawning a new spec number.
