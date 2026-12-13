# Research: Unread Tracking

## §1. Where does the real-time WebSocket push move to?

**Decision**: Directly inside `TranscriptProcessor.process()`, immediately
after `messageStore.put()` — not a separate `@KafkaListener` on the output
topic.

**Rationale**: Same-server locality already guarantees that the one
instance running this exact `TranscriptProcessor` task is the same
instance holding both members' WebSocket sessions in memory. A
`SimpMessagingTemplate` call here is a local method call on an
already-loaded Spring bean, sending to an already-open session in the
*same JVM* — there is no second system, no network hop, and critically,
no need for Kafka's own durability/replay guarantees, since the push is
inherently best-effort and RocksDB is already the source of truth
regardless of whether it succeeds. Routing it through
`context.forward()` to a separate consumer instead would reintroduce
exactly the produce→poll→consume round trip same-server locality exists
to avoid — paying real latency for a hop that serves no purpose here
(unlike `last_seq`, which genuinely needs to leave this JVM to reach
Postgres).

This is categorically different from the reason `last_seq`'s Postgres
write (§4) stays *out* of `TranscriptProcessor`: a relational database
write is a call to an external system with its own transaction/commit
protocol that doesn't coordinate with Kafka Streams' own consistency
model — a real cross-system atomicity risk. A same-JVM WebSocket send has
no such protocol to conflict with; it either succeeds or throws, nothing
more.

The risk of an uncaught exception here reaching Kafka 3.9+'s default
`LogAndFailProcessingExceptionHandler` (which 002's FR-008 repair logic
depends on staying in place) is real but solved far more simply: wrap the
push call itself in a try/catch inside `process()`, logging and
discarding any exception from it, rather than relocating the whole
operation to a different component. The push stays synchronous and
immediate; the task's exception-handling guarantee stays intact.

This matches `wiki/Chat Routing System Design.md`'s existing "Core
strategy" sequence diagram, which already draws the push as the very
next step after `store.put(...)`, on the same owning instance — this
feature fills in the piece that diagram assumed but was never actually
built. (An earlier draft of this research document got this wrong once
already, proposing the separate-listener approach the diagram never
called for — corrected here.)

**Alternatives considered**:
- A separate `@KafkaListener` on the output topic — rejected: reintroduces
  latency this architecture exists to avoid, for an operation that needs
  none of what a second Kafka hop would provide.
- A Kafka Connect sink / separate microservice — rejected as needless
  infrastructure for a same-JVM, same-instance operation.

## §2. Does a push failure ever affect the recorded entry, `context.forward()`, or `last_seq`?

**Decision**: No. The push is attempted after `messageStore.put()` but
is independent of (and ordered before) `context.forward()`; any
exception it raises is caught and logged inside `process()`, never
propagated.

**Rationale**: `messageStore.put()` has already durably happened by the
time the push is attempted — a push failure can't un-happen that. Letting
a push exception escape `process()` would needlessly fail the Streams
task (see §1) and also skip `context.forward()` for that record,
delaying `last_seq`'s own update for no reason connected to whether the
push itself worked. Catching it locally keeps those three steps properly
decoupled: store (must succeed), forward (must succeed, feeds `last_seq`),
push (best-effort, failure is invisible to everything else). If the push
fails, the member simply sees the event as unread next time they check —
correct behavior, not a bug.

## §3. Wire shape of the pushed payload — does it match what the frontend already expects?

**Decision**: `TranscriptProcessor` reshapes the `SystemMessageEntry`/
`ChatMessageEntry` it just built back into the same field shape
`SystemMessageService` used to push directly (`trialId`, `seq`, `type`,
`payload`, `createdAt`), not the raw polymorphic `TranscriptEntry` JSON
(which carries an `entryType` discriminator for Jackson's
sealed-interface serialization — an internal storage concern, not a wire
contract).

**Rationale**: Nothing about this feature should be a breaking change to
whatever already consumes `/topic/trials/{trialId}` — the storage
mechanism changed, the wire contract didn't.

## §4. How is `Trial.last_seq` written?

**Decision**: A dedicated `@KafkaListener` (`LastSeqUpdateListener`) on
the already-existing `transcript-entries-recorded` output topic — its
only job is the idempotent `last_seq = GREATEST(last_seq, incoming_seq)`
update. It does not push to WebSocket (see §1) — that already happened
synchronously inside `TranscriptProcessor` before this listener ever
sees the record.

**Rationale**: Unlike the WebSocket push, this genuinely needs to leave
the JVM and reach an external system (Postgres) with its own transaction
semantics — exactly the risk `TranscriptProcessor` itself must stay
isolated from (§1). A separate listener is the right place for it. The
idempotent, order-independent write means Kafka's at-least-once
redelivery needs no separate dedup bookkeeping — replays simply become
no-ops once applied once.

## §5. How is `TrialMember.read_seq` kept current without a DB write per client "I've seen this" signal?

**Decision**: An in-memory `ConcurrentHashMap<ReadSeqKey, Long>`
(`ReadSeqCache`), updated synchronously (just a map write, no DB) when a
client reports having seen up to some seq over STOMP, flushed to
Postgres every **15 seconds** (`@Scheduled(fixedRate = 15000)` on
`ReadSeqFlushScheduler`) and also, separately, on WebSocket disconnect.

**Rationale**: Read-acknowledgment signals are expected to be frequent
(every scroll/view), while the actual persisted value only needs to be
accurate when nobody is actively connected to look at it live — the
frontend clears its own "unread" indicator from real-time WebSocket state
while connected, without needing to re-query the backend. The DB only
needs to reflect the truth once the member is no longer live, which is
exactly what periodic + disconnect flushing provides. Both flush paths
use the same `GREATEST()`-based idempotent update as `last_seq`, so a
flush racing a newer in-memory update (or a redundant flush) is always
safe.

15 seconds is a deliberately round, "clearly not per-scroll, clearly not
minutes" choice: frequent enough that the unread badge (and §10's nonce
cleanup, which piggybacks on this same cadence rather than getting its
own schedule) stay reasonably fresh for anyone else looking at a trial
list, infrequent enough that it's obviously not a DB write per
read-acknowledgment. Not derived from a specific measured requirement —
there isn't one at this project's scale — and freely adjustable later if
that ever changes.

## §6. What does "disconnect" trigger, exactly?

**Decision**: Spring's own `SessionDisconnectEvent` (published for every
STOMP session teardown), consumed via a plain `@EventListener`, not a
custom `ChannelInterceptor`.

**Rationale**: Spring already publishes this event for every STOMP
session ending, for any reason — no custom interceptor plumbing needed.
Critically, this flush is **defensive, not semantic**: `disconnect` is a
network-layer event only (the frontend auto-reconnects), never a signal
that the member "stopped reading" that trial. The flush here just
persists whatever the cache already holds sooner than the next scheduled
tick would — it does not compute or finalize anything new, and the
member's `read_seq` is simply left wherever it was; they haven't seen
anything produced during the gap (correctly), and will catch up for real
once 001-trial-lifecycle's eventual chat history read path re-fetches the
full transcript on reconnect.

## §7. Does a member's own produced event count as unread for them?

**Decision**: No special-case server-side exemption. A member's own
produced event is acknowledged through the exact same mechanism as any
other event: their own client receives it back over
`/topic/trials/{trialId}` (same-server locality pushes it to *every*
member of the trial, including the sender — see
`wiki/Chat Routing System Design.md`'s "Core strategy" diagram and the
existing nonce-based resend flow, where the sender's own client waits for
that same push to confirm the send succeeded before rendering the
message as sent), and the client's own read-acknowledgment call
(contracts/unread-tracking-api.md's `/app/trials/{trialId}/read`) fires
at that point — same as for a message the other member sent.

**Rationale (corrected from an earlier draft of this document)**: An
earlier version of this decision had the server infer the acting member
from the entry's payload and advance their `ReadSeqCache` automatically,
on the theory that "you wrote it, so obviously you've read it." That's
wrong, and inconsistent with this feature's own definition of "read"
everywhere else: this project's actual send-confirmation flow already
requires the *sender's own* client to receive the push back before it
even knows the send succeeded — "read" should mean "actually received
confirmation," not "the server assumed you must have." If the push
specifically failed to reach the sender (any reason — the exact case the
nonce/resend mechanism exists for), a server-side auto-exemption would
have already marked them as having read something they genuinely never
saw confirmed. Treating the sender identically to every other recipient
removes that inconsistency and removes the server-side "find the acting
member in this payload" logic entirely — one mechanism, no special case.

This also means spec.md's FR-007 is satisfied by frontend behavior (the
client acknowledges its own echoed-back message the same way it
acknowledges anyone else's), not by a backend inference rule — FR-007's
wording is revised accordingly (removes "without requiring a separate
explicit acknowledgment action," which was describing the now-rejected
mechanism).

## §8. Kafka topic partition count

**Decision**: Raise `transcript-entries-requested` and
`transcript-entries-recorded` from 1 partition to 6, now — and create
the new `nonce-eviction-requested` topic (§10) with 6 partitions from
the start, keyed by `trialId` the same way.

**Rationale**: Neither existing topic carries any production data yet —
this is the only safe window to change partition count. Kafka's default
partitioner is `hash(key) % numPartitions`; resizing a topic that already
has live keyed data risks a given `trialId`'s future events landing on a
*different* partition than its past events, breaking the per-trial
ordering this entire design depends on. Raising it now changes nothing
about correctness (a given `trialId` always hashes to the same partition
regardless of partition count) and sets up headroom for this project's
already-stated eventual multi-instance future
(`wiki/Chat Routing System Design.md`), without requiring any
multi-instance work in this feature itself — a single instance with
`num.stream.threads=1` simply owns all 6 partitions' tasks today, same as
it owns the 1 it has now. All three must match in both partition count
and keying scheme — `NonceEvictionProcessor` (§10) only lands in the
same task as `TranscriptProcessor` for a given `trialId`, and can only
therefore share `nonceStore` with it, if their respective source topics
are properly co-partitioned.

**Alternatives considered**: Leaving it at 1 and resizing later —
rejected per the ordering-safety argument above; later is strictly worse
than now. A much larger number (e.g. 50) — rejected as arbitrary
over-provisioning with no present justification; 6 is a deliberately
modest, round, "clearly more than 1" choice, not derived from a specific
target instance count (none has been decided yet).

## §9. Does `SystemMessageService`'s caller-facing API change?

**Decision**: No. `append(UUID trialId, SystemMessage.Type type, Map<String, Object> payload)`
keeps the same signature and still returns something describing what was
recorded (shape may need to adjust now that there's no JPA entity to
return — e.g. a plain record instead of the `SystemMessage` entity) — only
its internals change, from `save()` to `producer.publish(...)`.

**Rationale**: `TrialService` and `StatementService` call this from
inside their own `@Transactional` methods; keeping the call site
unchanged means those callers don't need to change at all, only
`SystemMessageService`'s implementation and whatever small return type it
now uses.

## §10. `nonceStore` grows forever — how is it cleaned up?

**Decision**: A new, dedicated `NonceEvictionProcessor`, added to the
*same* `Topology` as `TranscriptProcessor`, sharing `nonceStore` via
`connectProcessorAndStateStores` — not any change to `TranscriptProcessor`
itself. It's driven by a new topic, `nonce-eviction-requested` (keyed by
`trialId`, same partition count as the other two transcript topics for
co-partitioning), carrying `NonceEvictionRequested(trialId, memberId,
upToSeq)`. `readstate/ReadSeqFlushScheduler` and
`readstate/TrialDisconnectListener` each produce one of these whenever a
flush actually advances a member's persisted `read_seq`.
`NonceEvictionProcessor.process()` scans that member's nonce entries in
`nonceStore` and deletes every one with a stored seq `<= upToSeq`.

**Rationale**: Once a member's `read_seq` has genuinely advanced past a
given seq — meaning, under §7's corrected model, their client actually
received and acknowledged that message — their client's own
send-timeout/resend logic for that nonce has already resolved (a resend
only ever fires *before* confirmation arrives). The nonce can never be
legitimately resent again, so it's safe to evict. Kafka Streams state
stores can only be mutated from the processing thread of the task that
owns them — not from an arbitrary external `@Scheduled` method — so the
eviction trigger has to travel through the topology as its own event,
landing on a processor that's connected to the same store. Multiple
processor nodes sharing one state store, fed by separate but
co-partitioned source topics, is a standard, supported Kafka Streams
Processor API pattern — this keeps `TranscriptProcessor` itself
completely unchanged, isolating all of this feature's added complexity
into one new, single-purpose class.

The scan is scoped to just this `(trialId, memberId)`, not the whole
store, using a bounded `nonceStore.range(from, to)` — not `.all()`.
`NonceKey.toBytes()` already encodes `(trialId, memberId)` as a fixed
32-byte prefix before the variable-length nonce, so
`from = new NonceKey(trialId, memberId, "")` (serializes to exactly
that 32-byte prefix, an inclusive lower bound — any real key with this
prefix plus a nonce suffix compares greater) and
`to = new NonceKey(trialId, new UUID(memberId.getMostSignificantBits(), memberId.getLeastSignificantBits() + 1), "")`
(the same prefix with `memberId`'s low bits incremented by one, an
exclusive upper bound no real key with the original `memberId` can ever
reach, regardless of nonce suffix) together bound exactly this member's
entries via ordinary byte-lexicographic RocksDB range semantics — the
same technique `TranscriptKey.rangeStart`/`rangeEnd` already uses for
`messageStore`, just adapted for a variable-length (not fixed-width)
suffix. Still not seq-indexed within that range — deletion still checks
each entry's stored seq against `upToSeq` one at a time — but the range
itself is now bounded to a handful of entries, not every nonce on the
task's partition. A `(trialId, memberId, seq) -> nonce` reverse-index
store was considered and rejected as premature optimization for a cost
that doesn't materialize at this scale; revisit only if real measurement
ever shows otherwise.

**Alternatives considered and rejected**:
- **Move `nonceStore` to a plain in-memory cache** (outside Kafka
  Streams), reconciling against already-confirmed `read_seq` ranges on
  recovery — rejected. This doesn't substitute for `nonceStore`'s actual
  job: protecting an *in-flight* send (sent, maybe stored, not yet
  confirmed) across a server crash. By definition, an unconfirmed
  message hasn't advanced `read_seq` yet, so no amount of reconciling
  against `read_seq` after a restart can recover protection for exactly
  the message that was in flight when the crash happened — that's the
  one scenario 002's FR-008 was built to cover. Losing `nonceStore`'s own
  durability would silently reintroduce the duplicate-message bug 002
  exists to prevent, for every in-flight send that happens to be live
  during a restart.
- **A `(seq) -> nonce` reverse-index state store** — not rejected
  outright, but deferred: would turn the eviction scan from "all of this
  member's unevicted nonces" into "just the newly-read range," at the
  cost of a second shared state store and the consistency bookkeeping
  that comes with it. Not justified at this project's current scale (see
  above); a reasonable revisit if nonce volume per flush interval ever
  becomes large enough to matter.

## §11. `TrialDisconnectListener` needs to know *which* trial+member
disconnected — `SessionDisconnectEvent` only carries a session ID

**Decision**: A small `readstate/SessionTrialMemberRegistry`
(`ConcurrentHashMap<String sessionId, ReadSeqKey>`), populated by a
`@EventListener(SessionSubscribeEvent.class)` that reads `trialId` and
`memberId` from the STOMP `SUBSCRIBE` frame's native headers when a
client subscribes to `/topic/trials/{trialId}` (the client already knows
both values at that point — they're required to have joined the trial to
subscribe at all). `TrialDisconnectListener` looks up (and removes) the
entry for the disconnecting session's ID; if there's no entry (the
session disconnected before ever subscribing), there's nothing to flush.

**Rationale**: `SessionDisconnectEvent.getSessionId()` is the only
identifying information Spring gives us for free; everything else has to
be captured at an earlier point in that same session's lifecycle and
looked up by session ID later. Piggybacking on the subscribe frame (which
already has to happen for the client to receive anything over
`/topic/trials/{trialId}` at all) avoids inventing a separate
handshake step just for this.

## §12. `SystemMessageRequestProducer`'s direct Kafka produce is a dual-write bug — fixed with a transactional outbox + Debezium CDC

**Decision**: `SystemMessageService.append()` no longer calls Kafka at
all. It inserts an `OutboxEvent` row (`id`, `trialId`, `payload`,
`createdAt`) in the *same* `@Transactional` method as the triggering
business change (e.g. `TrialService.join()`'s `TrialMember` insert and
`Trial.status` update) — one Postgres transaction, one system, genuinely
atomic. A Debezium PostgreSQL source connector (running in a new Kafka
Connect worker, `docker-compose.yml`'s `connect` service) tails
Postgres's WAL (`wal_level=logical`, a `docker-compose.yml` change) for
inserts on `outbox_event`, emitting its standard CDC envelope
(`{before, after, source, op, ts_ms}`) into `confucius.public.outbox_event`
— *not* using Debezium's built-in Outbox Event Router SMT. A new
`OutboxRelayProcessor` (another sub-topology inside the same
`TranscriptTopology`/`KafkaStreams` instance) consumes that raw envelope,
parses it directly, extracts `after.trialId` and `after.payload`, and
forwards a record keyed by that `trialId` into
`transcript-entries-requested` — `TranscriptProcessor` itself needs no
changes at all; what lands there is byte-for-byte the same JSON it
already expects.

**Rationale — the actual bug**: `KafkaTemplate.send()` is fire-and-forget
by default (returns a `Future` immediately, doesn't block for the
broker's ack). Calling it from inside a `@Transactional` method means: if
the send fails on a background thread *after* the method already
returned, the DB transaction commits anyway — the business change
(e.g. a successful join) persists, but the corresponding system message
(the one the frontend's "ready" button rendering depends on) silently
never exists anywhere, with no retry and no way to even detect it
happened. This is the classic dual-write problem: two independent
systems (Postgres, Kafka), no shared commit protocol, written to
sequentially instead of atomically. The outbox pattern resolves it by
making the *write* side single-system (just Postgres), and pushing all
of the "did this actually reach Kafka" reliability concern onto a
separately-operated relay (Debezium) that's specifically designed to
never lose a change once it's in the WAL — a crash or restart just
resumes from its last committed replication-slot position, never
skipping or duplicating.

**Why not Debezium's own Outbox Event Router SMT** (seriously
considered, not just skipped): Kafka Connect + the Debezium Postgres
connector are required infrastructure either way — there's no way to do
Postgres logical-replication CDC without them. Using the built-in SMT
wouldn't remove any infrastructure; it would only move the
envelope-unwrapping/re-keying logic from our own code into a Kafka
Connect configuration block. Per this project's Learning-Value-Driven
Technical Choices principle, and since we already have an established,
working Processor-API pattern for exactly this "consume, transform,
re-key, forward" shape (`TranscriptProcessor`, `NonceEvictionProcessor`),
writing `OutboxRelayProcessor` ourselves is both more consistent with how
this project is built and more instructive than configuring someone
else's black-box transform.

**Why `NonceEvictionRequestProducer` deliberately does NOT get the same
treatment**: it has the identical dual-write shape (Postgres write, then
a direct Kafka produce), but losing one is self-healing — see §10:
`ReadSeqFlushScheduler`/`TrialDisconnectListener`'s next successful flush
always produces a `NonceEvictionRequested` covering "everything up to
the *current* `read_seq`," which is a superset of whatever a previously
lost request would have covered. A lost system message has no such
later catch-up; a lost nonce-eviction request just means slightly
delayed cleanup. Different consequences, different treatment —
documented here explicitly so it doesn't read as an inconsistency later.

**Trade-off accepted**: this adds two extra Kafka hops versus a direct
produce (Debezium → raw topic → `OutboxRelayProcessor` → the real input
topic), so slightly more latency before a system message is visible.
Acceptable given this project's correctness-over-latency priority at its
current scale (same posture as the rest of 002/003); not something this
feature optimizes further.

**Replication slot provisioning**: Debezium's Postgres connector is
configured to auto-create its replication slot and publication on first
connect (the dev-only `confucius` Postgres user already has sufficient
privileges in this project's docker-compose setup) — a deliberate choice
to avoid a separate manual SQL provisioning step, consistent with this
project's existing simplicity-first dev posture. Worth revisiting if a
more locked-down database user is ever introduced.

**Connect worker config detail to get right**: `value.converter.schemas.enable=false`
(plain/schemaless JSON, via Kafka Connect's `JsonConverter`) — otherwise
Debezium's envelope would arrive double-wrapped
(`{"schema": {...}, "payload": {before, after, source, op, ts_ms}}`),
complicating `OutboxRelayProcessor`'s parsing for no benefit here (no
schema registry is in use in this project).

**Single-broker cluster detail that actually blocked T004l for a whole
session**: the dev `kafka` service has only one broker, but Kafka's
`offsets.topic.replication.factor` default is 3. That mismatch makes
`__consumer_offsets`'s auto-creation fail with `INVALID_REPLICATION_FACTOR`
every time anything tries to join *any* consumer group — including
Kafka Connect's own group-membership protocol, which is why registering
the connector kept timing out with "ensuring membership in the cluster"
regardless of Connect-specific config. Not a Connect bug at all. Fixed
by setting `KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR: 1` (and the matching
`KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR`/`_MIN_ISR`) on the
`kafka` service in `docker-compose.yml`.

**The CDC topic needs its own partition-count decision, deliberately
different from the default key**: `TranscriptTopology.OUTBOX_CDC_TOPIC`
is a Kafka Streams source topic exactly like the other two, so
`KafkaStreamsConfig` needs an explicit `NewTopic` bean for it too (it
would otherwise only come into existence lazily, the first time Debezium
produces to it — which can't happen before the first `outbox_event` row
exists, which can't happen before this app starts, which can't happen
before that topic exists: a startup deadlock). Debezium's *default* key
for a CDC message is the source row's own primary key (`outbox_event.id`
here) — fine for a 1-partition topic, but if given more partitions for
throughput headroom, two outbox rows for the *same trial* could hash to
different partitions and be relayed out of order, since Kafka only
orders within a partition. Fixed by setting
`debezium/outbox-connector.json`'s `message.key.columns` to
`public.outbox_event:trial_id`, overriding the key to just `trial_id`
before any partitioning decision happens — verified empirically (not
just by reasoning about it) by inserting several rows across two
trials directly via `psql` and consuming with
`kafka-console-consumer --print-partition`: every row for a given trial
landed on the same partition, regardless of which specific outbox row
produced it. This mirrors the same co-partitioning guarantee
`transcript-entries-requested`/`transcript-entries-recorded` already
get from being keyed by `trialId` directly, so `OUTBOX_CDC_TOPIC` also
uses 6 partitions, not 1 — `OutboxRelayProcessor` itself needs no
changes, since it already discarded the incoming key entirely and reads
`trialId` from the envelope's `after` object instead.
