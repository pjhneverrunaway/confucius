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
lands (see §7).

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

## 5. Database schema migrations

**Decision**: Liquibase, but **never as an application or test dependency**
— it only ever runs as the official `liquibase/liquibase` Docker image/CLI,
invoked the same way in every context: local dev, CI/CD, and automated
tests. Changelogs are SQL-formatted (plain `.sql` files with Liquibase's
`--changeset` marker comments), under `src/main/resources/db/changelog/`,
with a master changelog (`db.changelog-master.yaml`) that `include`s one
file per spec-kit feature (e.g. `db/changelog/001-trial-lifecycle/001-
create-trial-tables.sql`). Hibernate's own schema generation is disabled
(`spring.jpa.hibernate.ddl-auto=validate`) — Liquibase is the only thing
that creates/alters tables; Hibernate only validates its entity mappings
against what Liquibase already built.

- **Local dev / CI/CD**: migrations are applied as an explicit step (`docker
  run liquibase/liquibase ... update`) before the app starts or is deployed
  — never automatically by the running app.
- **Tests**: Testcontainers starts a Postgres container, then a second
  `liquibase/liquibase` container on the same Testcontainers network,
  pointed at the Postgres container's network alias, running the identical
  `update` command and changelog mount used everywhere else; the test suite
  only runs after that container exits successfully.

**Rationale**: The project already requires Docker for Postgres (and later
Kafka) in every environment, including tests via Testcontainers — so there's
no actual convenience gained from also wiring Spring Boot's own Liquibase
auto-run (`SpringLiquibase` bean / `spring.liquibase.*` properties). Having
two possible places migrations could run (the app's own boot sequence, or
an external step) is a source of confusion, not safety. Running the exact
same Docker image/command in tests as in real deployments also means tests
genuinely verify the migration mechanism itself, not a Java-library
approximation of it (an earlier option considered — a test-scoped
`liquibase-core` dependency calling the Liquibase Java API directly — was
rejected for exactly this reason: it would exercise a different code path
than what actually runs in production).

**Alternatives considered**: Spring Boot's built-in Liquibase
auto-integration (rejected — redundant given Docker is already mandatory
everywhere, and splits "where migrations run" across two mechanisms);
test-scoped `liquibase-core` Java dependency invoked directly in test setup
(rejected — doesn't test the same mechanism used in CI/CD); Flyway
(not evaluated — user specified Liquibase).

## 6. Package structure

**Decision**: Package-by-domain for business logic (`trial/`, `member/`,
`statement/`, `systemmessage/`, `chat/`, `verdict/`) stays as-is, with one
additional top-level package, `platform/`, reserved purely for
infrastructure that isn't itself a business concept (`platform/websocket/`
now; `platform/kafka/`, `platform/redis/` added by later features without
touching any business package).

**Rationale**: Hexagonal/ports-and-adapters architecture exists specifically
to let infrastructure be swapped without touching domain code — the user
has no plan to swap any dependency, so that indirection has no payoff here.
The actual problem flagged was simpler: without a dedicated home,
infrastructure code (WebSocket config today; Kafka consumers, Redis session
config later) tends to get dumped into whichever business package happens
to touch it first, slowly turning "clean" domain packages into
infrastructure-wiring dumping grounds. A single `platform/` package fixes
that without introducing any interface-based abstraction — it's a
business/infrastructure split, not a ports/adapters one.

**Alternatives considered**: Full hexagonal architecture (rejected — no
swapping need, pure overhead); no structural change at all (rejected — the
user correctly identified this wouldn't scale cleanly once Kafka/Redis are
added by later features).

## 7. Scope boundaries confirmed out of this feature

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
