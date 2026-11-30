# Phase 0 Research: Trial Lifecycle

## 1. Persistence

**Decision**: PostgreSQL, self-hosted via Docker for local dev, accessed via
Spring Data JPA.

**Rationale**: Relational modeling fits the Trial/Member/Statement/
SystemMessage/Verdict entities and their relationships well. No CDC or
outbox requirement exists at this feature's scope, so no constraint beyond
"a relational DB" applies yet.

**Alternatives considered**: N/A at this scope — storage engine choice
becomes a live question again if/when the later CDC-based messaging feature
lands (see §4).

## 2. Real-time delivery to clients

**Decision**: WebSocket with STOMP (`spring-boot-starter-websocket`),
`SimpMessagingTemplate` pushing directly to subscribed sessions on the one
running instance.

**Rationale**: Highest learning value among realistic options for a 1:1
real-time flow (true bidirectional pub/sub vs. SSE's one-way stream or
plain polling), and simple to reason about on a single instance.

**Alternatives considered**: SSE, polling (both lower learning value for
this kind of bidirectional, low-latency flow).

## 3. AI Judge integration boundary

**Decision**: Define a `VerdictJudge` port (interface) accepting the full
case history and returning a decision + reasoning. No concrete LLM vendor
or HTTP client is implemented in this feature.

**Rationale**: Per spec.md Assumptions, the AI judge's prompting strategy,
cost controls, and provider are explicitly deferred to a later feature —
this plan only needs the seam.

## 4. Scope boundaries confirmed out of this feature

The following were extensively discussed but deliberately deferred to
their own, later spec-kit features, so this feature's plan stays focused on
the business flow in spec.md:

- **Transactional Outbox + Debezium/Kafka Connect CDC** — reliable
  cross-member notification delivery. Deferred to a dedicated messaging-
  reliability feature, built on top of this feature's Postgres schema.
- **Kafka Streams multi-instance routing** (`wiki/Chat Routing System
  Design.md` — Interactive Query, RocksDB state store, same-server
  locality) — deferred to a dedicated multi-instance-routing feature, once
  this feature's business logic is proven on a single instance.
- **Redis / session-based auth** — belongs to a future "Account & Session"
  feature (spec.md Assumptions already excludes account/session management
  from this spec).
- **Broker-level Kafka fault tolerance** (replication factor ≥3) — N/A to
  this feature; relevant only once the later Kafka-based features exist.

This feature's own fault-tolerance scope is limited to: standard JPA
transaction integrity (a trial/member/statement write either fully commits
or fully rolls back) and WebSocket reconnect (a client that drops and
reconnects can re-fetch current trial state via `GET /api/trials/{id}`
rather than relying on having received every past push).

## Outstanding NEEDS CLARIFICATION

None remaining.
