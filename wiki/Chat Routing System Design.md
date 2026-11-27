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

### TODO — why the state store, not MySQL (not written yet, don't forget)

