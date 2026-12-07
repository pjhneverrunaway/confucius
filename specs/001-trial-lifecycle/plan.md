# Implementation Plan: Trial Lifecycle

**Branch**: `001-trial-lifecycle` | **Date**: 2026-11-30 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/001-trial-lifecycle/spec.md`

## Summary

A member creates a trial (issue title + nickname) and receives an invite
link; a second member joins via that link, bringing the trial to exactly
two members. Both confirm readiness, each submits a private statement, both
statements are revealed simultaneously, the two move into free chat, and
either can request a verdict which requires the other's mutual consent
before the full case history is sent to an AI judge for a decision.

Technical approach for this feature: a single Spring Boot instance backed
by PostgreSQL (Spring Data JPA) for all state, with WebSocket/STOMP for
real-time delivery to both members on that one instance. Reliable
cross-member messaging infrastructure (Transactional Outbox + Debezium/
Kafka Connect CDC) and multi-instance routing (Kafka Streams + Interactive
Query, per `wiki/Chat Routing System Design.md`) were extensively discussed
but deliberately deferred to their own, later spec-kit features — see
`research.md` §7 — so this plan stays scoped to the business flow spec.md
actually describes.

## Technical Context

**Language/Version**: Java 17

**Primary Dependencies**: Spring Boot 4.2.0 — `spring-boot-starter-web`,
`spring-boot-starter-websocket`, `spring-boot-starter-data-jpa`; PostgreSQL
JDBC driver

**Storage**: PostgreSQL (self-hosted via Docker for local dev)

**Database Migrations**: Liquibase, run only via the official
`liquibase/liquibase` Docker image/CLI — never as an app or test dependency,
never auto-run by Spring Boot. SQL-formatted changelogs under
`src/main/resources/db/changelog/`. Hibernate's `ddl-auto` is set to
`validate` (Liquibase is the sole schema owner). See research.md §5.

**Testing**: JUnit 5 (`spring-boot-starter-test`, already present) for unit
tests; Testcontainers (Postgres + a sibling Liquibase container on the same
network, applying the same changelog/command used everywhere else) for
integration tests

**Target Platform**: Linux server, single instance, containerized

**Project Type**: web-service (backend REST API + WebSocket)

**Performance Goals**: None beyond spec.md's Success Criteria (SC-001 to
SC-004) — all correctness-oriented, not latency/throughput targets, at this
feature's scale (a handful of concurrent two-member trials)

**Constraints**: Exactly-two-members invariant enforced at all times;
trial lifecycle state only moves forward per spec.md's edge cases (no
backward transitions); single instance only — no cross-instance routing in
this feature (see research.md §7)

**Scale/Scope**: Small — individual trials are always exactly 2 members;
not optimized for horizontal scale in this feature

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **Principle I (Legal-Metaphor Domain Consistency)**: PASS. All domain
  entities (Trial, Member, Statement, SystemMessage, Verdict) use
  courtroom-metaphor naming already present in spec.md; no generic
  chat-terminology entities introduced.
- **Principle II (Learning-Value-Driven Technical Choices)**: PASS, with a
  scope note. The simple JPA + direct-WebSocket-push approach is the
  correct choice *at this feature's scope* — it's what's needed to validate
  spec.md's business flow, and there's no competing approach to pick
  between yet. The higher-learning-value infrastructure this project is
  also pursuing (CDC, Kafka Streams multi-instance routing) is not skipped,
  only sequenced into dedicated later features (research.md §7), once this
  feature's domain logic is proven. Re-checked post-design: no change.

No violations — Complexity Tracking table is not needed. Note: the
`platform/` package split (research.md §6) and Docker-only Liquibase
(research.md §5) are both explicitly *not* hexagonal/ports-and-adapters —
no swapping capability is introduced, consistent with the user having no
plan to swap any infrastructure dependency.

## Project Structure

### Documentation (this feature)

```text
specs/001-trial-lifecycle/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
├── quickstart.md        # Phase 1 output
├── contracts/           # Phase 1 output
│   └── api.md
└── tasks.md              # Phase 2 output (/speckit-tasks — not yet created)
```

### Source Code (repository root)

Single Gradle project (existing `build.gradle` / `settings.gradle`), Spring
Boot package layout under the existing `com.pjh.confucius` root:

```text
src/main/java/com/pjh/confucius/
├── trial/
│   ├── Trial.java                 # entity + lifecycle state enum
│   ├── TrialRepository.java
│   ├── TrialService.java          # state machine: create/join/cancel/ready
│   └── TrialController.java       # REST: create, join, cancel, ready
├── member/
│   └── TrialMember.java            # entity (trial-scoped nickname; not an Account)
├── statement/
│   ├── Statement.java             # entity, distinct from chat messages
│   ├── StatementRepository.java
│   └── StatementService.java      # submit + withhold-until-both-submitted
├── systemmessage/
│   ├── SystemMessage.java         # entity: join/ready/started/etc.
│   └── SystemMessageService.java
├── verdict/
│   ├── VerdictRequest.java        # entity: request + mutual-consent poll
│   ├── Verdict.java                # entity: decision + reasoning
│   ├── VerdictJudge.java          # port/interface — no impl yet
│   └── VerdictService.java
├── chat/
│   ├── ChatMessage.java           # entity, distinct from statements
│   └── ChatController.java        # @MessageMapping handlers
└── platform/                      # infrastructure only — never business logic
    └── websocket/
        └── WebSocketConfig.java   # STOMP endpoint + broker config
        # later features add platform/kafka/, platform/redis/ here —
        # business packages above stay untouched (research.md §6)

src/main/resources/
└── db/changelog/
    ├── db.changelog-master.yaml   # includes each file below, added incrementally
    └── 001-trial-lifecycle/
        ├── 001-foundational-trial-tables.sql   # trial, trial_member
        ├── 002-us1-system-message-table.sql
        ├── 003-us2-statement-table.sql
        └── 004-us3-chat-verdict-tables.sql      # chat_message, verdict_request, verdict

src/test/java/com/pjh/confucius/
└── (mirrors src/main, plus integration tests using Testcontainers —
    Postgres + a sibling Liquibase container, see research.md §5)
```

**Structure Decision**: Single Spring Boot/Gradle project, package-by-domain
under `com.pjh.confucius`, with one additional `platform/` package for
infrastructure (not a hexagonal/ports split — see Constitution Check note
above). No separate frontend/backend split — this feature is backend-only
(API + WebSocket); no client UI is in scope here.

## Complexity Tracking

*No Constitution Check violations — not applicable.*
