# Chat Routing System Design

Message routing and failover strategy for the 1:1 single-session chat service.

## Context & Strategy

This service's chat is strictly 1:1 — the business rule is **a user can be connected to only one chat room at a time**.

### Why broker-based routing doesn't fit here

In a typical multi-room chat system, users connect to whichever server happens to be available, so the backend needs an explicit mechanism to get a message from the sender's server to every other server that might be holding a relevant recipient's socket — a WebSocket connection only exists in the memory of the one server process that accepted it. Two standard approaches solve this:

**Option 1 — Broker-based fanout (most common)**

Every server subscribes to a shared broker (Redis Pub/Sub, Kafka, or a STOMP-native broker like RabbitMQ, e.g. via Spring's `enableStompBrokerRelay`). Whichever server receives a message just publishes it once; every other server gets the same publish and re-dispatches it to whichever locally-held sessions are actually subscribed to that room.

```mermaid
sequenceDiagram
    participant A as User A (on Server 1)
    participant S1 as Server 1
    participant Broker as Broker (Redis Pub/Sub / Kafka / RabbitMQ)
    participant S2 as Server 2
    participant B as User B (on Server 2)

    A->>S1: send message (room R)
    S1->>Broker: publish(room:R, message)
    Broker->>S1: fanout to all subscribers
    Broker->>S2: fanout to all subscribers
    S2->>S2: check local sessions subscribed to room R
    S2->>B: deliver (found B locally)
```

Every server in the fleet receives every published message, whether or not it's holding any member of that room — the broker has no idea who's actually relevant.

**Option 2 — Registry-based targeted routing**

A registry (usually Redis) maps each room to the server(s) actually holding its members: `room:{id}:servers → [server ids]`. The sender's server looks up only the relevant server(s) and sends directly to them instead of broadcasting to the whole fleet.

```mermaid
sequenceDiagram
    participant A as User A (on Server 1)
    participant S1 as Server 1
    participant Reg as Registry (room R -> [Server 1, Server 2])
    participant S2 as Server 2
    participant B as User B (on Server 2)

    A->>S1: send message (room R)
    S1->>Reg: lookup servers holding room R
    Reg-->>S1: [Server 1, Server 2]
    S1->>S2: direct send (only to the relevant server)
    S2->>B: deliver (found B locally)
```

More efficient than Option 1 at scale, but the registry has to be kept accurate on every connect/disconnect, and every delivery now pays for an extra lookup hop before the actual send.

**Why both are pure waste for this service**

This service's chat is strictly 1:1, and Kafka Streams already computes — as a side effect of ordinary partition ownership — exactly one server that owns a given trial's messages (`KeyQueryMetadata.activeHost()`). Pinning the WebSocket connection itself to that same owning server means the question both options above exist to answer — "which server(s) hold the other member?" — never has to be asked: there is no cross-server case to route around.

- **Option 1 would be unnecessary network overhead** — every message would go through a broker just to reach a server that, by construction, already has it.
- **Option 2 would be a redundant registry** — it would just be duplicating, by hand, the ownership information Kafka Streams' partition assignment already tracks internally for free.

## Core strategy: "Same-Server Locality with Kafka Streams per each chat server"

So instead, this system guarantees that **both users in the same chat room (trial) are always assigned to the same chat server** — and it gets this for free by riding on a mechanism Kafka Streams already provides for its own purposes: partition ownership.

Every chat server instance runs the same Kafka Streams application (`chatMessageStreamsBuilder`, keyed by `trialId`). Kafka Streams' consumer-group protocol guarantees that, for any given partition, exactly one instance holds the *active* task at a time. Rather than building a separate routing registry, this design just asks Kafka Streams who that instance already is, and routes the WebSocket connection there.

```mermaid
sequenceDiagram
    participant UA as User A
    participant UB as User B
    participant Any as Any Backend Instance
    participant KS as Kafka Streams (Interactive Query)
    participant Owner as Owning Chat Server
    participant Store as Owner's local RocksDB state store

    Note over UA,Owner: Phase 1 — resolve the owning server before connecting

    UA->>Any: GET /api/chat/connect-info?trialId=R
    Any->>KS: queryMetadataForKey(CHAT_MESSAGE_STORE, R)
    KS-->>Any: activeHost = Owner
    Any-->>UA: { serverId: Owner }
    UA->>Owner: WS connect /ws-{Owner}

    UB->>Any: GET /api/chat/connect-info?trialId=R
    Any->>KS: queryMetadataForKey(CHAT_MESSAGE_STORE, R)
    KS-->>Any: activeHost = Owner
    Any-->>UB: { serverId: Owner }
    UB->>Owner: WS connect /ws-{Owner}

    Note over UA,Store: Phase 2 — both sockets now live on Owner, so message handling never crosses servers

    UA->>Owner: STOMP /app/chat.send (room R)
    Owner->>Owner: produce to chat-message-created-event (key=R)
    Owner->>Owner: Owner's own Streams task consumes it (partition ownership guarantees this)
    Owner->>Store: store.put(key=(R, seq), event)
    Owner->>UA: local in-memory push (SimpMessagingTemplate)
    Owner->>UB: local in-memory push (SimpMessagingTemplate)
```

**Phase 1 — resolve the owning server before connecting.** Before opening a WebSocket, each client calls `GET /api/chat/connect-info?trialId={id}`. This is answered with a Kafka Streams **Interactive Query** (`queryMetadataForKey`) — a synchronous, local lookup of "which partition does this key hash to, and which instance currently owns its active task" — not a message being produced or consumed anywhere. Any instance can answer this correctly, since partition assignment is shared across the whole consumer group by the rebalance protocol. The response is just that owning instance's `serverId`; the client then connects its WebSocket directly to `/ws-{serverId}`.

**Phase 2 — message handling never crosses servers.** Because both members of a trial always resolve to the same owning server in Phase 1, their WebSocket sessions always live in the same process's memory. When a chat message is sent, it's produced to a Kafka topic keyed by `trialId` — and partition ownership guarantees the consuming Streams task for that key runs on that exact same instance. That task writes the message into its own local RocksDB-backed state store and pushes it to both sockets via Spring's in-memory simple broker (`SimpMessagingTemplate`) — no broker hop, no cross-server call, because there is never a cross-server case to handle.

### Why a local RocksDB state store, not a local or central database

Same-server locality (above) answers *where* a trial's two members end up —
always the same instance. It leaves open a second question: once both
sockets are pinned to one instance, what should that instance actually
write ongoing chat messages to, before the trial is judged and its
transcript is migrated into the central Postgres database for durable
history? Two decisions sit inside that question, and the second one is
the one worth writing down.

#### Decision 1: local storage, not a direct central-DB write

Writing straight to the central Postgres database on every message would
quietly reintroduce the exact network round trip this whole locality
design exists to eliminate — same-server locality only pays off if the
*write path* also stays local while the trial is live. So the chosen
shape is: persist locally on the owning instance for the lifetime of the
trial, then migrate the finished transcript into central Postgres once
the trial is judged (a CDC-style batch migration, intentionally scoped as
a separate, later concern — see
`specs/002-trial-message-store/spec.md` Assumptions).

#### Decision 2: which local storage engine — B-tree or LSM-tree?

With the write path pinned local, two kinds of embeddable local storage
were on the table:

1. A B-tree-indexed relational engine (Postgres, run locally per instance)
2. An LSM-tree-based engine (RocksDB, as a Kafka Streams state store)

For a workload that's pure sequential append + ordered range-read of
small chat messages — no joins, no ad-hoc queries — an LSM-tree's
write path (memtable insert + sequential WAL append, no random B-tree
page writes) should out-append a relational engine. That intuition was
measured, not assumed:
[`specs/002-trial-message-store/benchmark.md`](../specs/002-trial-message-store/benchmark.md)
isolates the append/read operation itself (via `TopologyTestDriver`, no
broker, no network) against an equivalent Postgres write, and found
RocksDB's append throughput **5.7x–18x higher** and per-append latency
**~28x lower** once warmed up.

That benchmark result is not, by itself, the reason this project uses
Kafka Streams — and it's worth being honest about why. Postgres is fast
*enough* for this workload's actual scale (a handful of concurrent
two-member trials), and it would have been the simpler choice: a single
ACID transaction naturally prevents the exact partial-failure state that
RocksDB's two independent stores (`messageStore`, `nonceStore`) cannot
prevent atomically — which is exactly why `TranscriptProcessor` needs its
self-healing nonce/message repair branch (FR-008) at all. If raw append
speed were the only argument, "fast enough, and simpler" would be a
reasonable rebuttal.

#### The actual deciding factor: automatic failover, not raw speed

The reason this project takes on that repair-logic complexity anyway is a
different property Postgres doesn't give for free: **when one of several
chat server instances dies, can a surviving instance pick up its local
state automatically, as a byproduct of the same partition-ownership
mechanism that already powers same-server locality — or does that
failover have to be hand-built and separately coordinated against an
entirely independent replication system?**

Working through that question concretely:

**Does Postgres have something like Kafka Streams' standby-replica
failover?** Yes — PostgreSQL has HA and automatic failover, but not out
of the box from PostgreSQL alone. The standard stack is PostgreSQL
Streaming Replication (WAL-based copying) + Patroni (failure detection
and replica promotion) + etcd (leader election / cluster state) +
HAProxy (routing traffic to the new primary) + PgBouncer (connection
pooling) — five moving parts, operated as a separate system from Kafka.

| | Kafka Streams | PostgreSQL (+ HA stack) |
|---|---|---|
| What's replicated | Local state store | DB data |
| Replication mechanism | Changelog topic / standby replica | WAL streaming replication |
| Failure detection | Kafka Streams itself (consumer-group protocol) | Patroni |
| Recovery action | Standby task activates | Replica promoted to primary |
| State recovery | Changelog replay | WAL apply |

`num.standby.replicas=1` in Kafka Streams is the rough equivalent of a
standing hot replica — except it's a built-in property of the same
framework already managing partition ownership, not a second system.

**With 1 Kafka broker and 3 app server instances, if one instance dies,
do the others pick up its partitions?** Yes, if those instances form one
Kafka Streams consumer group: losing one instance triggers task
rebalancing, and the surviving instances absorb its partitions (e.g. 6
partitions split 2/2/2 across 3 instances become 4/2 across the
survivors after one dies — exact split depends on the assignor).

**Does this still work with plain Kafka consumers, no Kafka Streams?**
Yes, that's just consumer-group rebalancing, available at the plain
Kafka-client level. But it comes with no built-in state recovery and no
deduplication guarantee: resuming from the last committed offset can
replay a few already-processed records, so idempotent processing has to
be handled by hand.

**If each instance also runs a local Postgres, wouldn't Streaming
Replication to the other instances solve this?** Partially — but Kafka's
partition reassignment and Postgres's replica promotion are two
independent systems with no built-in link between them. If App 1 dies,
Kafka reassigns its partitions to App 2/App 3 immediately; separately,
something has to detect App 1's local Postgres is gone, promote a
replica, and point App 2/App 3's connections at it. Nothing wires those
two events together automatically, and three independent local-Postgres
primaries can't simply be cross-wired into each other via plain
bidirectional streaming replication.

**The core problem**: Kafka Streams' `num.standby.replicas` makes the
rebalancer preferentially reassign a partition to an instance that
*already holds a warm standby copy of that partition's state* — task
and state store are the same managed unit. Plain Postgres replication
has no equivalent awareness: Kafka has no way to know which instance
currently holds a given trial's DB replica, so a partition can easily get
reassigned to an instance that doesn't have the matching local data at
all. Closing that gap would mean building and operating a custom
coordinator whose entire job is keeping Kafka's partition assignment and
Postgres's replica placement in sync — a distributed-systems problem this
project would own outright, on top of (not instead of) the Postgres HA
stack above.

| | Local Postgres per instance | Kafka Streams state store |
|---|---|---|
| Local data storage | Yes | Yes |
| Replication | Separate setup (Streaming Replication) | Built in (changelog) |
| Standby data kept warm | Separate setup | Built-in feature |
| Failure detection | Separate HA stack (Patroni) | Built in (consumer-group protocol) |
| Partition/data reassignment | Requires custom Kafka↔DB coordination | Built-in task management |
| State recovery | Custom DB-recovery design | Changelog replay |
| Primary promotion | Required, separately managed | Not needed — no DB to promote |
| Distributed-state coordination | Designed and operated by this project | Mostly owned by the framework |

**Verdict**: this isn't a claim that PostgreSQL is unreliable — it's that
running PostgreSQL and Kafka as two separately-coordinated systems, and
hand-building the glue to keep their failover in sync, is strictly more
operational complexity than this problem needs. Kafka Streams' state
store ties local state to the same partition-ownership mechanism that
already drives same-server locality, so failover for the two comes
*for free* together, instead of as two systems to keep in sync.

This is also why the benchmark's full-pipeline number doesn't change the
decision: `specs/002-trial-message-store/benchmark.md`'s secondary
section measures Kafka actually losing end-to-end single-message latency
to Postgres over the real broker round trip (p50 0.684ms vs. 8.516ms)
once Kafka's own network/broker overhead is included, not just the
isolated append. That number comes from deliberately driving Kafka in
its least efficient mode — one `producer.send().get()` at a time, no
batching, no pipelining.

To be precise about what "durable" means here: FR-001's bar is **the
message actually being written into the RocksDB state store**, not just
a Kafka broker ack. A trial's chat is evidentiary — unlike an ordinary
chat app, losing even one message is not an acceptable failure mode, and
front-end caching can't be the safety net (clearing the cache, or
opening the trial from a different browser/device, loses whatever only
lived client-side). So the write path is deliberately "store first, then
send": `TranscriptProcessor` writes to RocksDB *before* anything is
pushed to either member, exactly as the sequence diagram above shows —
`store.put(...)` happens, then the owning instance pushes to both
sockets directly, in the same call, over its own local
`SimpMessagingTemplate`. There's no second Kafka hop in that push: the
`context.forward()` output topic this processor also writes to isn't
the delivery path to the two members at all — it's for a separate,
deferred, eventually-consistent concern (unread-count tracking: a
`Trial.last_seq` / `TrialMember.read_seq` pair in Postgres, updated
asynchronously off that forwarded stream and joined by the trial-list
API to render unread badges — explicitly out of scope for this feature,
a later one instead).

Given that, the one-at-a-time benchmark is still pessimistic, but for a
narrower reason than "it waits too long": what it can't speed up is the
produce→consume→RocksDB-write round trip for a *single* message (that
wait is real and necessary — the message genuinely isn't safe to show
anyone until it's there). What it does needlessly serialize is multiple
*different* messages, one fully completing before the next even starts.
Real traffic has many concurrent trials and members producing at once;
batching/pipelining those lets Kafka overlap many in-flight round trips
instead of paying each one back-to-back, which is exactly the throughput
story the earlier burst numbers in benchmark.md already show. So
real-world latency under concurrent load should land meaningfully better
than this strictly serial worst case — just not re-measured here (see
benchmark.md's Caveats).

Either way, the gap is irrelevant to this decision: chasing it by
switching to Postgres would mean giving up the automatic failover
property above entirely, and rebuilding it by hand (Patroni/etcd/HAProxy
plus a custom Kafka-partition-to-DB-replica coordinator) is strictly
harder than the problem this project actually needs to solve. A small
latency loss is an acceptable trade for not owning that distributed
coordination problem; it would not have been acceptable the other way
around.

**What this doesn't prove, and should be verified in a real PoC before
leaning on it further**: actual standby-task placement behavior under
`num.standby.replicas`, real measured recovery time after a kill, RocksDB
disk/memory footprint at scale, exactly-once processing guarantees under
failure, and whether any future need for ad-hoc SQL-style queries would
require a separate Interactive-Queries design. A concrete next step: spin
up 3 app instances, provision standby replicas, force-kill one, and
measure task promotion time, state consistency, recovery time, and
whether any messages are duplicated or lost.

