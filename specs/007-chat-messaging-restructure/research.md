# Research: Chat Package Flattening

All decisions below were settled through direct discussion with the project
owner before this document was written (not independent research into
unknowns) — this file is the technical-decision record Phase 0 expects,
cross-referencing spec.md's story-level rationale rather than duplicating it
verbatim.

## 1. Flatten transcript/readstate/nonce into one chat/model/ and chat/service/ (spec.md User Story 2 / FR-001)

**Decision**: Remove `transcript/`, `readstate/`, and `nonce/` as packages
entirely; every record moves into one `chat/model/`, every plain
business-logic class into one `chat/service/`.

**Rationale**: 006 already established that `message/`, `systemmessage/`,
and `readstate/` were one pipeline wearing three names only because of when
each was written (002, 003). This plan goes one level further: even after
merging under `chat/`, 006 kept `transcript/`, `nonce/`, and `readstate/` as
three parallel sub-trees, each with its own near-identical
`model/dto/service/...` shape. A maintainer still had to know *which*
sub-domain name a given concept was filed under before even reaching the
mechanism-grouping problem. Since all three sub-domains are the same chat
pipeline with no real boundary between them (confirmed again in this
review), there is no reason for three sets of `model/`/`service/` folders
instead of one each.

**Alternatives considered**: Keeping `transcript/`, `readstate/`, `nonce/`
as sub-domain wrappers and only reorganizing *within* each (the structure
006 shipped) — rejected directly by the project owner as unsatisfying on
review; the sub-domain boundary was judged to add navigation overhead
without adding real information, since nothing meaningfully separates
"transcript" business logic from "readstate" business logic at the
`service/` level.

## 2. Group Kafka-mechanism classes by what they are, not by sub-domain or by name suffix (spec.md User Story 1 / FR-002, FR-003)

**Decision**: `chat/messaging/kafka/{config,producer,consumer,streams/{config,processor}}`,
populated by mechanism regardless of which former sub-domain a class came
from.

**Rationale**: Before this plan, `LastSeqUpdateListener` (a genuine
`@KafkaListener`) sat in `readstate/listener/` next to
`SessionTrialMemberRegistry` and `TrialDisconnectListener` (plain Spring
`@EventListener`s reacting to WebSocket session events, with zero Kafka
dependency) — the only thing the three classes shared was that their class
names end in "Listener". Grouping by mechanism instead of by naming
coincidence means a maintainer who wants "every Kafka consumer" or "every
Spring session-event listener" can open exactly one folder for either,
with no need to read each file's annotations first to find out which
category it actually belongs to.

**Alternatives considered**: Keeping all three in one `listener/` folder
and relying on class-level Javadoc to clarify the distinction — rejected;
a folder boundary is a stronger, zero-reading-required signal than a
comment, and this project already treats folder structure as meaningful
documentation (005, 006 precedent).

## 3. dto/ folders scoped to the owning class, not nested inside it and not in one shared bucket (spec.md User Story 3 / FR-004, FR-005)

**Decision**: Extract `SystemMessagePush`/`ChatMessagePush` out of
`TranscriptProcessor` and `ReadAckRequest` out of `ReadAckController` into
standalone top-level classes, each placed in a `dto/` folder scoped to the
specific class whose wire contract it is
(`streams/processor/dto/`, `websocket/controller/dto/`) — not one shared
top-level `chat/dto/`.

**Rationale**: Two options were weighed in direct discussion. First,
nesting every wire-shape record (including the already-existing
`ChatMessageRequested`/`SystemMessageRequested`/`NonceEvictionRequested`)
as public inner classes inside the processor/controller that consumes
them — rejected, because the project owner's own lived experience with
this codebase's existing nested records (`TranscriptProcessor`'s
`SystemMessagePush`/`ChatMessagePush`, `ReadAckController`'s
`ReadAckRequest`) was that they're easy to miss during maintenance; a
reader has to already know to open that specific class and read past its
fields to find them. Second, one shared top-level `chat/dto/` — initially
proposed, then rejected as "neutral" in a way that obscures which class
actually owns a given shape; `trial/`'s existing convention
(`service/trial/dto/`, `service/statement/dto/`) already establishes that
this project scopes dto folders per feature/class, not one shared bucket,
so this plan follows that precedent instead of introducing a new one.

**Alternatives considered**: A single `chat/dto/` neutral folder (rejected,
§ above); nesting (rejected, § above); a `readstate`-style standalone
sub-domain for the WebSocket controller's dto (rejected once the
`readstate` sub-domain itself was flattened away per decision §1 — the
controller's dto folder is scoped to `websocket/controller/` instead, the
same pattern applied to the processor's dto folder).

## 4. SystemMessageRequested stays in the processor's dto/, despite being constructed outside messaging/kafka/ (spec.md Edge Cases)

**Decision**: `SystemMessageRequested` lives in
`streams/processor/dto/` alongside `ChatMessageRequested` and
`NonceEvictionRequested`, even though it is constructed by
`chat/service/SystemMessageService` (called from `trial/`'s
`TrialService`/`StatementService`), not by anything inside
`messaging/kafka/`.

**Rationale**: `SystemMessageRequested` is directly consumed inside
`TranscriptProcessor.processSystemMessageRequested()` — it is fundamentally
the wire contract the processor defines and deserializes, regardless of
which other module happens to construct instances of it to send. A caller
outside `messaging/kafka/` importing a type from the module that owns its
contract is the same pattern as importing any published request/response
type from the service that defines it; it does not imply the type itself
is "neutral" or that its ownership is ambiguous.

**Alternatives considered**: An earlier proposal in this same discussion —
nest `SystemMessageRequested` inside `TranscriptProcessor` itself as a
public inner class — was reconsidered and rejected specifically for this
type (while accepted in principle for mechanism-local types): it would
force `SystemMessageService`, an application-layer service outside
`messaging/kafka/` entirely, to depend on a concrete Kafka Streams
`Processor` implementation class just to reference a record type, which is
a tighter and more accidental coupling than importing a standalone
top-level dto class from a package-scoped `dto/` folder.

## 5. TranscriptProcessor's business logic stays inside TranscriptProcessor — no extraction to a separate service (spec.md FR-006)

**Decision**: Do not extract `processSystemMessageRequested`/
`processChatMessageRequested`'s seq-assignment and nonce dedup/repair logic
out of `TranscriptProcessor` into a new `TranscriptService`.

**Rationale**: This was explored in depth earlier in the same discussion.
The idea was technically workable — thread the `KeyValueStore` instances
and `SeqCache` through as explicit method parameters on a plain service
class, since `KeyValueStore` is only obtainable inside `Processor.init(context)`
and is never a Spring-managed bean that could be constructor-injected
behind an interface. The project owner ultimately rejected doing it anyway:
the actual goal of this whole refactor is readability/discoverability of
*where mechanism classes live*, not splitting business logic out of a
single already-cohesive class for its own sake. Moving the dedup/repair
branch to a second file would not make the pipeline easier to navigate — it
would just relocate logic that reads naturally as "what this processor
does" into a class whose only reason to exist is to receive store
references as parameters, adding a file and an unusual DI shape without a
discoverability payoff to justify it.

**Alternatives considered**: Extract to a `TranscriptService` with
`KeyValueStore`/`SeqCache` as explicit method parameters (workable, but
rejected — no readability payoff for this refactor's actual goal, see
Rationale); extract behind a repository interface/port (rejected much
earlier in the discussion and recorded in spec.md's Critical Architectural
Constraint — this codebase has no dependency-inversion goal at all).

## 6. Kafka Serde factory methods stay colocated on their record types (spec.md FR-007, Edge Cases)

**Decision**: `TranscriptKey.serde()`, `TranscriptEntry.serde(ObjectMapper)`,
and `NonceKey.serde()` remain static factory methods on their own record
types in `chat/model/`, keeping their `org.apache.kafka.common.serialization.Serde`
imports, rather than being extracted into a separate serde-factory class
under `messaging/kafka/`.

**Rationale**: Each has exactly one caller (`TranscriptTopology`). Extracting
them would only pay off if this codebase had an infrastructure-swap or
domain-purity goal — it explicitly does not (Critical Architectural
Constraint). Keeping a type's own serialization recipe next to its field
declaration is, if anything, more discoverable than forcing a reader to
jump to a second file to learn how a type is encoded for Kafka.

**Alternatives considered**: A `TranscriptSerdes`/`NonceSerdes`
factory class under `messaging/kafka/streams/config/` holding every
`serde()` method — considered and rejected in direct discussion once the
motivating goal (domain purity / dependency inversion) was itself rejected
as out of scope for this codebase (see decision §5 and spec.md's Critical
Architectural Constraint).
