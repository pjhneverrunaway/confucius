# Research: Chat Feature Structure Refactor

All decisions below were settled through direct discussion with the
project owner before this document was written (not independent research
into unknowns) — this file is the technical-decision record Phase 0
expects, cross-referencing spec.md's story-level rationale rather than
duplicating it verbatim.

## 1. Why message/, systemmessage/, and readstate/ are one feature, not three (spec.md User Story 1 / FR-001)

**Decision**: Merge all three into one `chat/` package.

**Rationale**: `trial/`'s `StatementService` and `TrialService` only ever
call `SystemMessageService.append(...)` — they never touch Kafka, a
`Topology`, or any cache directly. Everything downstream of that one call
(`SystemMessageService` → outbox row → Debezium CDC → `OutboxRelayProcessor`
→ `TranscriptProcessor` → `messageStore`/WebSocket push, plus the
read-ack/flush/nonce-eviction loop `ReadAckController` → `ReadSeqCache` →
`ReadSeqFlushScheduler` → `TrialMemberRepository`/`NonceEvictionRequestProducer`
→ `NonceEvictionProcessor`) is one pipeline that happens to have been built
in two different features (002-trial-message-store, then
003-unread-tracking added the read-tracking half). The three-way package
split records *when* the code was written, not what it *is* — exactly the
kind of misleading-by-history structure 005 already corrected once for
`statement/` merging into `trial/`.

**Alternatives considered**: Leaving `readstate/` and `systemmessage/`
standalone and only reorganizing `message/` internally (the spec's
original, narrower scope) — rejected on review: it would leave the
cross-package coupling that already exists today (`ReadSeqFlushScheduler`
imports `NonceEvictionRequestProducer` from `message/`;
`UnreadTrackingIT` imports across all three) undocumented by package
structure, the same "looks unrelated, isn't" problem this story exists to
fix.

## 2. Pipeline-role subfolders instead of domain/web/service (spec.md User Story 1 / FR-001)

**Decision**: `chat/transcript/`, `chat/nonce/`, `chat/readstate/`, each
internally grouped by pipeline role (topology/processor, producer,
listener, scheduler, store/cache, record/model, service, web) — not
005's `domain/`/`web/`/`service/` layering.

**Rationale**: 005's convention was built for REST+JPA modules
(`trial/`, `statement/`, `member/`, `auth/`) where every class is
unambiguously an entity+repository, a controller+wire-dto, or business
logic. `chat/` has zero JPA entities (its persistence is Kafka Streams
state stores and Postgres's pre-existing, platform-owned `outbox_event`
table) and exactly one controller (`ReadAckController`) — forcing
`domain/web/service` onto it would leave `domain/` empty and `service/`
holding a grab-bag of Kafka Streams `Processor` implementations that don't
behave like a service at all (no business method called by a controller;
each is instantiated per-partition by the Streams runtime and invoked via
`process(Record)`, not a normal method call). Pipeline-role naming is
honest about what each class actually does.

**Alternatives considered**: Force-fitting `domain/web/service` anyway for
cross-codebase uniformity — rejected; the project owner's own objection
("service is too abstract for them") during review is the entire reason
this spec exists, and 005's own FR-001-equivalent language already
anticipated this ("not assumed in advance... since message/ has no
controller and no JPA entity"). A single flat `chat/` with no
subpackaging at all — rejected, since it's exactly the 16-classes-with-
no-indication-of-role problem User Story 1 exists to fix, just merged
into one bigger flat folder instead of three smaller ones.

## 3. "chat" as package-grouping vocabulary vs. Principle I (spec.md plan.md Constitution Check)

**Decision**: Keep `chat/` as the top-level package name. Do not rename
any class or sub-concept to use the word "chat" — `transcript/` and its
`Transcript*` classes keep their existing, courtroom-metaphor-aligned
names.

**Rationale**: Principle I's "no generic chat terminology" rule targets
*domain concepts* (what gets named `Trial`, `Statement`, `Verdict`) — it
has never in this codebase's history blocked infrastructure/grouping
vocabulary that isn't itself a modeled entity (`seq`, `nonce`, `outbox`,
and 005's own `domain`/`web`/`service` all predate this decision as
precedent). `chat/` names a package boundary, not a class a user or the
AI judge ever reasons about. The actual domain-facing term one layer down
— `transcript/` — already is the correct legal-metaphor word, and this
plan doesn't touch it.

**Alternatives considered**: Renaming the top package to `transcript/`
instead of `chat/`, nesting `readstate/` and `nonce/` underneath it —
considered and declined: `readstate/` and `nonce/` are not sub-concepts
*of* the transcript; they're siblings in the same pipeline (an unread
count is not a transcript property, it's a per-member read-tracking fact
about one). Naming the whole thing `transcript/` would misrepresent that
relationship the same way the current three-way split misrepresents the
opposite one.

## 4. Lombok convergence scope (spec.md User Story 2 / FR-002)

**Decision**: `@RequiredArgsConstructor` on all ten classes with
hand-written multi/single-field constructors
(`NonceEvictionRequestProducer`, `NonceEvictionProcessor`,
`OutboxRelayProcessor`, `TranscriptReader`, `TranscriptTopology`,
`TranscriptProcessor`, `LastSeqUpdateListener`, `ReadAckController`,
`ReadSeqFlushScheduler`, `TrialDisconnectListener`). `ReadSeqCache` and
`SessionTrialMemberRegistry` (zero constructor dependencies — both build
their one field, a `ConcurrentHashMap`, inline) are left untouched, same
as 005's own carve-out for classes with no meaningful constructor logic to
generate.

**Rationale**: Directly extends 005's existing convention
(`@RequiredArgsConstructor` already on `SystemMessageService`,
`TrialService`, `StatementService`, `AuthService`, etc.) to the one
remaining inconsistent corner of the codebase. None of these ten classes'
constructors derive anything beyond plain field assignment (unlike 005's
entity factory constructors, which stayed hand-written for that reason) —
a safe, mechanical substitution.

**Alternatives considered**: None — this is the same judgment 005 already
made, just applied to classes 005 didn't happen to touch.

## 5. Kafka config relocation and bridge-bean elimination (spec.md User Story 4 / FR-005)

**Decision**: Move the four `NewTopic` beans and `transcriptKafkaTemplate`
from `platform/kafka/KafkaStreamsConfig.java` into a new
`chat/config/kafka/ChatKafkaConfig.java`. Delete `KafkaStreamsConfig`'s
`topology(TranscriptTopology transcriptTopologyBuilder)` bean; add
`@Bean public Topology topology() { return build(); }` directly onto
`TranscriptTopology` instead.

**Rationale**: None of these five beans are referenced outside the chat
pipeline — `platform/kafka/`'s only remaining job after this move is
running *whatever* `Topology` bean exists, with zero knowledge of which
feature built it. The `topology(...)` bridge method was pure
indirection: `TranscriptTopology` already has a public `build()` method
returning exactly what that bridge bean needs, and Spring processes
`@Bean` methods on any `@Component` ("lite" mode), not only
`@Configuration` classes, so no new class or annotation is needed to put
the `@Bean` method directly on `TranscriptTopology`.

`ChatKafkaConfig` lives at `chat/config/kafka/` — a cross-cutting
location inside `chat/`, not nested under `transcript/` or `nonce/`
specifically — because its topic set spans both: `nonceEvictionRequestedTopic`
belongs to the `nonce/` sub-pipeline, while the other three belong to
`transcript/`'s.

**Alternatives considered**: Leaving `outboxCdcTopic` in `platform/kafka/`
on the theory that the underlying `outbox_event` table is genuinely
platform-level (`trial/`'s `StatementService` writes to it too) —
considered and rejected: the *table* being shared doesn't make the *Kafka
topic CDC'ing it* shared; `OUTBOX_CDC_TOPIC`'s only consumer anywhere in
this codebase is `TranscriptTopology`'s own sub-topology, so the
topic-existence guarantee belongs with the thing that actually reads it.
Moving the bridge bean's logic into `KafkaStreamsConfig` itself as a
private helper instead of eliminating it — rejected, since the bean
would still exist for no reason once `TranscriptTopology` can expose its
own `Topology` bean directly.

## 6. WebSocket session-enforcement relocation (spec.md User Story 3 / FR-004)

**Decision**: Move `SingleSessionWebSocketHandlerDecoratorFactory`,
`HttpSessionIdHandshakeInterceptor`, and `HttpSessionDestructionListener`
from `platform/websocket/` to `auth/websocket/service/`.
`WebSocketConfig.java` stays in `platform/websocket/` unchanged.

**Rationale**: Each of the three classes' own doc comments already cite
`004-auth`'s FR-012/FR-013 as the reason they exist — they enforce the
single-session-per-member rule, not anything about chat. They only ended
up in `platform/websocket/` because that's where the WebSocket endpoint
config happened to live when they were written, not because of any real
ownership by `platform/`. `WebSocketConfig.java` is different: both
auth's session-replaced notifications and the chat pipeline's pushes ride
the same STOMP broker it configures, so it's genuinely shared and stays
put.

**Alternatives considered**: Moving `WebSocketConfig.java` too, into
either `auth/` or `chat/` — rejected both ways, since it would make one
feature look like it owns infrastructure the other equally depends on.

## 7. model/ vs. dto/ split within each chat/ sub-package (spec.md User Story 5 / FR-006)

**Decision**: Within `chat/transcript/`, `chat/nonce/`, and
`chat/readstate/`, split plain data into `model/` (the stored/pushed
shape — `TranscriptEntry`/`ChatMessageEntry`/`SystemMessageEntry`/
`TranscriptKey`/`SystemMessageType` in `transcript/`, `NonceKey` in
`nonce/`, `ReadSeqKey` in `readstate/`) and `dto/` (the incoming wire
shape — `ChatMessageRequested`/`SystemMessageRequested` in `transcript/`,
`NonceEvictionRequested` in `nonce/`), rather than one merged `model/`
folder for both. `chat/transcript/` additionally splits its behavior
classes into `topology/` (Kafka Streams wiring) and `service/` (call-in
surface); `chat/readstate/`'s three listeners group into `listener/`. A
sub-package's sole representative of a role (`chat/nonce/`'s
processor/producer; `chat/readstate/`'s cache/scheduler/controller) stays
at that sub-package's root rather than each getting a single-file folder.

**Rationale**: User Story 1 only split by sub-pipeline
(`transcript/nonce/readstate`), leaving every class flat *within* each —
`chat/transcript/` alone still had 14 classes side by side, the exact
problem User Story 1 existed to fix, one directory shallower. `model/`
and `dto/` read as genuinely different things even though both are
plain records: a `model/` type is what this pipeline stores and pushes
out (`TranscriptEntry` and its implementations, keys); a `dto/` type is
what arrives from outside it (the `*Requested` records read off Kafka,
analogous to a wire-facing DTO even though nothing here is REST). Folding
both into one `model/` folder would erase that distinction a reader
benefits from. Splitting every single-file role into its own folder,
conversely, was rejected as over-fragmentation — a folder containing
exactly one file doesn't improve legibility over leaving that file at its
parent's root, so only roles with 2+ files in a given sub-package (or an
established cross-cutting convention, like grouping all of
`chat/readstate/`'s listeners) get their own subfolder.

**Alternatives considered**: One merged `model/` folder for all plain
data regardless of stored-vs-incoming distinction — considered (simpler
rule, fewer folders) and rejected per project owner's explicit
preference for the sharper split. Giving every role its own folder
unconditionally (e.g. `chat/nonce/processor/`, `chat/nonce/producer/`
for a 4-file package) — rejected as disproportionate for sub-packages
this small.
