# Phase 0 Research: Trial Message Store

## 1. Kafka Streams API choice: Processor API, not the DSL

**Decision**: Build the topology with the low-level Processor API
(`Topology.addProcessor`, `Processor<K, V, K, V>`), not the high-level DSL
(`KStream`/`KTable` operators).

**Rationale**: The core logic — look up a dedup key in one store, assign a
sequence from a cache-aside counter, conditionally write to a second
store, self-heal a specific partial-failure state, then forward — needs
direct, imperative access to multiple named state stores within one
record's processing. The DSL's `transformValues`/`process` operators
exist for exactly this, but at that point it's simpler to just use the
Processor API directly rather than wrap it in DSL syntax that adds no
value here.

**Alternatives considered**: DSL with `KTable` joins for dedup — rejected;
expressing "look up, conditionally write, repair a specific partial
state" as a declarative join is more contorted than just writing the
imperative logic directly.

## 2. Composite key encoding for ordered pagination

**Decision**: `TranscriptKey` = 16 bytes (`trialId` as raw UUID bytes) + 8
bytes (`seq` as big-endian `long`), concatenated — a fixed-width binary
key, not a string concatenation.

**Rationale**: RocksDB (and Kafka Streams' `KeyValueStore`) only offers
byte-lexicographic ordering. Big-endian fixed-width encoding is the
standard trick that makes byte order match numeric order, so
`store.range(trialIdKey(trialId, 0), trialIdKey(trialId, Long.MAX_VALUE))`
gives a correctly-ordered, efficiently-scannable per-trial page. String
concatenation (e.g. `trialId + ":" + seq`) would sort lexicographically by
character, not numerically, breaking pagination once seq exceeds a single
digit's width.

**Alternatives considered**: String keys — rejected for the ordering
reason above. A separate per-trial sub-store (one RocksDB column family or
store per trial) — rejected; Kafka Streams doesn't expose this, and it
doesn't scale to "however many trials exist" the way a single store with a
well-ordered composite key does.

## 3. Next-seq assignment: cache-aside, no separate durable store

**Decision**: A plain in-memory `HashMap<UUID, Long>` (not
`ConcurrentHashMap`) mapping `trialId -> currentMaxSeq`, populated lazily:
on a miss, read the current max seq for that trial directly from
`messageStore` via a `seekForPrev`-style range query (O(log n), not a full
scan), cache the result, then serve all subsequent requests for that
trialId from memory until the task restarts or migrates.

**Rationale**: Kafka Streams' `KeyValueStore` API exposes no atomic
increment primitive, but none is needed — a Kafka Streams task processes
one partition single-threaded, so a plain `get`-then-`put` (or here, a
plain map read-then-write) is already free of races; no concurrent-map or
engine-level atomicity is required. A separate RocksDB-backed counter
store was considered and rejected: it would just be a changelog-backed
cache of a value that's always re-derivable from `messageStore` itself,
adding a third store (and a third thing to reason about for consistency)
for no real benefit over deriving it directly. The in-memory map needs no
fault tolerance of its own — on any loss (crash, restart, task migration),
the next access for a given trialId just re-derives it from `messageStore`
once.

**Alternatives considered**: Dedicated `KeyValueStore`-backed counter —
rejected (redundant with `messageStore`, see above). Raw RocksDB
`MergeOperator`-based atomic increment — rejected; Kafka Streams'
`RocksDBStore` wrapper doesn't expose merge operators, and reaching for
them isn't justified when single-threaded task access already makes a
plain read-then-write safe.

## 4. Nonce-based chat resend dedup and self-healing repair

**Decision**: A second store, `nonceStore`, keyed by
`(trialId, memberId, nonce)` → the `seq` assigned to that send attempt.
On each incoming chat-message-request:

1. Look up the nonce. If absent: assign the next seq (§3), write the
   message to `messageStore`, write the nonce→seq mapping to
   `nonceStore`, forward.
2. If present and `messageStore` has an entry at that seq: treat as a pure
   delivery retry — forward the existing stored event again, write
   nothing.
3. If present but `messageStore` has **no** entry at that seq (the
   partial-failure case — see §5): repair by writing the message to
   `messageStore` at that already-assigned seq, then forward. This is not
   a new message and does not consume a new seq.

**Rationale**: This makes correctness self-healing at the data level,
rather than resting entirely on trusting Kafka Streams' internal commit
machinery (see §5) — if that machinery has any gap (misconfiguration, a
version change, a bug), the next retry still converges to the correct
state instead of silently losing or duplicating a message.

**Alternatives considered**: Relying solely on Kafka Streams' task-commit
ordering, with no application-level repair branch — rejected after review
(an external review correctly identified that "processor throws → task
won't commit" is exception-handler-configuration-dependent, not automatic;
see §6). The repair branch makes the guarantee hold regardless of that
configuration detail.

## 5. Why a cross-store RocksDB transaction isn't needed

**Decision**: Treat Kafka Streams' task-commit ordering as a secondary,
supporting argument — not the primary correctness mechanism (that's §4's
repair logic) — and do not pursue a custom `StateStore` with native RocksDB
column families + `WriteBatch` for a "real" cross-store transaction.

**Rationale**: Verified against Kafka Streams' actual commit path (not
just general architecture docs): `StreamTask.prepareCommit()` flushes
*all* of a task's state-store caches together (`stateMgr.flushCache()`)
before flushing the record collector/producer, which in turn must
complete before the consumer offset commits
([StreamTask internals](https://jaceklaskowski.gitbooks.io/mastering-kafka-streams/content/kafka-streams-internals-StreamTask.html),
[apache/kafka StreamTask.java](https://github.com/apache/kafka/blob/trunk/streams/src/main/java/org/apache/kafka/streams/processor/internals/StreamTask.java)).
So under default exception handling (§6), `messageStore` and `nonceStore`
changes for one task's commit interval become durable together or not at
all — this is real and documented, just not the only thing the design
leans on, per §4.

**Alternatives considered**: A custom `StateStore` wrapping a single raw
RocksDB handle with native column families, using `WriteBatch` for a true
atomic multi-CF write (this is effectively what
[KIP-844 "Transactional State Stores"](https://www.mail-archive.com/dev@kafka.apache.org/msg137838.html)
is trying to add at the framework level) — rejected for this feature: it
requires hand-rolling changelog production and restoration (`
StateRestoreCallback`), a materially larger undertaking, for a guarantee
the §4 repair logic already provides more cheaply.

## 6. Exception handling policy

**Decision**: Rely on Kafka Streams' default `ProcessingExceptionHandler`
(Kafka 3.9+: `LogAndFailProcessingExceptionHandler`) — an uncaught
exception during `process()` fails the task (no commit, no skip-ahead).
Application code in `TranscriptProcessor` MUST NOT catch an exception
thrown by a state-store write and continue; any failure notification
logic (e.g. telling the sender their message failed) must happen in a
`catch` block that re-throws the original exception afterward.

**Rationale**: Confirmed this is the actual default (not just a general
assumption) —
[KIP-1033 discussion](https://lists.apache.org/thread/1nhhsrogmmv15o7mk9nj4kvkb5k2bx9s)
and [its implementation guide](https://oso.sh/blog/kafka-streams-processing-exception-handler-kip-1033-guide/)
confirm `LogAndFailProcessingExceptionHandler` is the default since 3.9,
preserving pre-KIP-1033 "any unhandled exception terminates processing"
behavior. The opt-in alternative (`LogAndContinueProcessingExceptionHandler`)
or application code swallowing an exception around a store write would
both break the §4/§5 safety story — must not be used here.

**Alternatives considered**: `LogAndContinueProcessingExceptionHandler` —
rejected; it would let a task commit the next record while silently
leaving a previous record's partial write to be caught only if a
resend happens later, which is a weaker guarantee than this feature wants
as its default posture.

## 7. Testing strategy

**Decision**: Two complementary layers, per spec.md's FR-008/SC-004 and
Clarifications:

- **Deterministic test** (ships with this feature): `TopologyTestDriver`
  (Kafka Streams' in-process test harness, no broker needed) — pre-seed
  `nonceStore` with a nonce→seq mapping and leave `messageStore` empty at
  that key, drive a resend record through the topology, assert the
  repair-write happens and exactly one message exists afterward.
- **Integration tests** (ships with this feature): Testcontainers-Kafka —
  a real broker, exercising the full topology for ordering (US1),
  restart-survival (US2, including the "fails clearly while restoring"
  behavior), and the fresh-send + simple-duplicate-resend paths of US3.
  Extends 001-trial-lifecycle's research.md §5 "always test against the
  real thing" pattern from Postgres+Liquibase to Kafka.
- **True process-kill fault-injection test** (explicitly deferred, tracked
  follow-up): validating that the "nonce seen, message missing" partial
  state actually arises the way assumed, under this codebase's real
  Kafka/RocksDB versions — not required before this feature ships, per
  spec.md Assumptions.

**Rationale**: `TopologyTestDriver` is the standard, fast, deterministic
way to test Processor logic in isolation — exactly suited to proving the
FR-008 repair branch without needing a real crash. Testcontainers-Kafka
matches the project's established "no embedded/in-memory substitute"
philosophy (spec.md Clarifications) for everything else.

## 8. Read-side behavior while restoring

**Decision**: `TranscriptReader.readHistory(trialId)` checks the local
`KafkaStreams` instance's state before querying the store; if it's not
`RUNNING` (i.e. still `REBALANCING`/restoring), it fails immediately with
a dedicated, retryable exception rather than blocking or querying a
possibly-incomplete store. (Kafka Streams' own `store()` lookup already
throws an `InvalidStateStoreException` in some not-ready states; this is
wrapped into one clear, documented, retryable failure mode per FR-004.)

**Rationale**: Directly implements spec.md's Clarification: fail clearly
during restoration, caller decides whether/when to retry — no blocking
wait, no partial/stale data.

## 9. Integration contract with 001-trial-lifecycle

**Decision**: A Kafka input topic (named in data-model.md/contracts),
keyed by `trialId`, carries two record shapes: a system-message-request
(no nonce — server-generated, not subject to client resend) and a
chat-message-request (has `memberId`, `content`, `nonce`). This feature's
topology consumes it, and forwards each successfully-recorded event to a
downstream topic/mechanism that 001's WebSocket push (and, later, the
separate unread-count feature) consumes.
001-trial-lifecycle's `SystemMessageService` changes from "write Postgres
+ push directly" to "produce to this input topic"; its read path
(`GET /api/trials/{id}`) changes from querying
`SystemMessageRepository`/`StatementRepository`-style Postgres reads (for
message history specifically) to calling `TranscriptReader`.
ChatMessage's send endpoint (001's deferred User Story 4) is implemented
directly against this same input topic — it never has a Postgres-backed
form.

**Rationale**: Keeps 001 and 002 cleanly separated (001 doesn't know about
Kafka Streams internals, RocksDB, or the dedup/sequencing logic; it just
produces requests and reads ordered history) while making the actual
rewiring of 001's existing `SystemMessageService` tractable as a small,
well-defined follow-up change once this feature exists.

**Alternatives considered**: Having 001's services call into 002's
`TranscriptProcessor`/stores directly (in-process, no topic) — rejected;
it would collapse the two features' boundaries and make it impossible to
later move this processing to its own deployable unit without a rewrite,
for no benefit at this project's scale (producing to a local Kafka topic
is not meaningfully more complex than a direct call).

## 10. Local dev dependency

**Decision**: A running Kafka broker (via Docker) is a required local
dependency for running the app at all, the same way Postgres+Liquibase
already are. No embedded/in-memory broker substitute.

**Rationale**: Directly from spec.md's Clarifications — extends 001's
"always test against the real thing" philosophy to Kafka.

## 11. Scope boundaries confirmed out of this feature

- **Multi-instance routing** (Interactive Query, `connect-info` endpoint,
  `activeHost` resolution, per `wiki/Chat Routing System Design.md`) —
  deferred; this feature is single-instance only.
- **Unread-message-count tracking** (`Trial.last_seq` / `TrialMember.
  read_seq` Postgres columns, fed by this feature's downstream forward) —
  its own later feature, since it also amends 001-trial-lifecycle's
  Postgres schema.
- **CDC-style replay of this event history into Postgres** for durable
  analytics/history — distinct, separate concern, per
  001-trial-lifecycle's research.md §7 "Transactional Outbox +
  Debezium/Kafka Connect CDC" item.

## Outstanding NEEDS CLARIFICATION

None remaining.
