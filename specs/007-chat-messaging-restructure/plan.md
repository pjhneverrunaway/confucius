# Implementation Plan: Chat Package Flattening (transcript/ + readstate/ + nonce/ → mechanism-grouped top-level folders)

**Branch**: `007-chat-messaging-restructure` | **Date**: 2026-12-29 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/007-chat-messaging-restructure/spec.md`

## Summary

A continuation internal-structure refactor with no new user-facing capability: (1)
flatten `chat/`'s three parallel sub-domain trees (`transcript/{model,dto,service,
topology}`, `readstate/{model,listener,...}`, `nonce/{model,dto}`) into one shared
`chat/model/` and `chat/service/`, since the three-way split only reflected which
prior feature (002, 003) wrote each piece, not a real boundary; (2) regroup every
Kafka-mechanism class under `chat/messaging/kafka/` by what it actually is
(`config/`, `producer/`, `consumer/`, `streams/{config,processor}`) instead of by
which sub-domain folder happened to hold it — this also separates the one genuine
`@KafkaListener` (`LastSeqUpdateListener`) from two unrelated Spring
`@EventListener` classes it previously shared a `listener/` folder with only
because all three names end in "Listener"; (3) give the processor layer and the
one WebSocket controller their own scoped `dto/` folders, pulling
`SystemMessagePush`/`ChatMessagePush`/`ReadAckRequest` out from being nested
records hidden inside the classes that use them, mirroring `trial/`'s existing
per-feature `dto/` convention (`service/trial/dto`, `service/statement/dto`) rather
than one shared bucket. `TranscriptProcessor`'s internal business logic (seq
assignment, the nonce dedup/repair branch) is explicitly left in place — this plan
does not extract it into a separate service, per direct discussion recorded in
spec.md's FR-006 and Critical Architectural Constraint section.

## Technical Context

**Language/Version**: Java 17 (unchanged, matches 001–006)

**Primary Dependencies**: Spring Boot 4.2.0, Spring Kafka Streams (raw Processor
API, no StreamsBuilder DSL), Spring WebSocket/STOMP, Spring Kafka (`@KafkaListener`
for `LastSeqUpdateListener`), Lombok (existing project dependency — no new usage
introduced, only relocated).

**Storage**: Postgres (`outbox_event` table, unchanged, still written by
`chat/service/SystemMessageService`); Kafka + Kafka Streams/RocksDB (existing
topics, unchanged names/partition counts/semantics — only *which file declares
them and which package it lives in* changes).

**Testing**: JUnit 5, Testcontainers-Postgres/Kafka, Awaitility — all existing. No
new test infrastructure. SC-004 requires the full existing `chat/` test suite to
pass with only import-path and relocated-nested-class-reference changes, never an
assertion change — same bar 005/006's equivalent criteria set.

**Target Platform**: Linux server (unchanged).

**Project Type**: web-service (extends the existing single Gradle project; no new
module, no new service boundary).

**Performance Goals**: N/A — structural refactor only, no behavior change (spec.md
FR-006).

**Constraints**:
- FR-006: zero externally observable behavior change — same topics, same topology
  semantics, same WebSocket delivery, same read-ack/flush/nonce-eviction timing,
  same outbox→CDC→Kafka Streams pipeline, same STOMP wire shapes. No
  `contracts/` directory is produced — `ReadAckRequest`'s and the two Push
  records' *shape* is unchanged, only their file location and whether they're
  nested moves.
- FR-007 / Critical Architectural Constraint: no repository interface/port for
  `KeyValueStore`, no removal of `Serde` factory methods from `chat/model/`
  record types. This plan introduces zero new abstraction layers.
- FR-006 also explicitly excludes extracting `TranscriptProcessor`'s business
  logic into a separate service — considered during direct discussion with the
  project owner and rejected (threading `KeyValueStore` through a service as a
  method parameter was judged unnecessary ceremony given there is no
  dependency-inversion goal in this codebase).

**Scale/Scope**: Same handful-of-concurrent-two-member-trials scale as 001–006;
maintainability pass, not a scale change.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **Principle I (Legal-Metaphor Domain Consistency)**: PASS, no new vocabulary
  introduced. `messaging/kafka/{config,producer,consumer,streams}`, `model/`,
  `service/`, `websocket/controller/`, and `event/` are package-organization
  vocabulary only, same exemption 005/006 already established for `domain/`,
  `web/`, `service/`, `chat/` itself, and `seq`/`nonce`/`outbox`. The underlying
  domain-facing class names this plan moves around keep their existing courtroom
  vocabulary unchanged (`TranscriptEntry`, `TranscriptProcessor`,
  `SystemMessageService`, etc.) — this plan renames zero classes, only their
  package location.
- **Principle II (Learning-Value-Driven Technical Choices)**: PASS, with the
  same deliberate-tradeoff record 006 set for "no repository abstraction"
  reaffirmed and made explicit here rather than assumed: this plan is a pure
  organizational pass with no new abstraction layer, no dependency-inversion
  port, and no technology change. Per spec.md's Critical Architectural
  Constraint (itself derived from `wiki/Chat Routing System Design.md`'s
  documented, benchmarked rationale for RocksDB-as-Kafka-Streams-state-store
  over a relational engine), this codebase's commitment to Kafka Streams'
  built-in state/failover mechanism is permanent, so no amount of future
  code-structure cleanup in `chat/` is expected to introduce a repository port
  — that would fight the framework dependency this project deliberately leans
  on, not pay down technical debt.

No violations — Complexity Tracking table is not needed. Re-checked post-Phase 1
design: no change — data-model.md introduces no new domain vocabulary or
technology choice beyond what this section already covers.

## Project Structure

### Documentation (this feature)

```text
specs/007-chat-messaging-restructure/
├── plan.md               # This file
├── research.md           # Phase 0 output
├── data-model.md         # Phase 1 output
├── quickstart.md         # Phase 1 output
└── tasks.md              # Phase 2 output (/speckit-tasks — not yet created)
```

No `contracts/` directory — this plan makes zero wire-contract *shape* changes
(FR-006); `ReadAckRequest`/`SystemMessagePush`/`ChatMessagePush` move and get
extracted from nested position, but their fields are unchanged.

### Source Code (repository root)

Same single Gradle project as 001–006, package-by-domain. `transcript/`,
`readstate/`, and `nonce/` are removed entirely; everything they contained now
lives under `chat/model/`, `chat/service/`, `chat/websocket/controller/`,
`chat/event/`, or `chat/messaging/kafka/...`.

```text
src/main/java/com/pjh/confucius/
└── chat/
    ├── model/                                 # every stored/pushed data shape, flattened from all 3 former sub-domains
    │   ├── TranscriptKey.java, TranscriptEntry.java                      # Serde factories stay colocated (FR-007)
    │   ├── ChatMessageEntry.java, SystemMessageEntry.java, SystemMessageType.java
    │   ├── NonceKey.java                                                 # Serde factory stays colocated (FR-007)
    │   └── ReadSeqKey.java                                               # MOVES from readstate/model/ (not yet moved)
    ├── service/                                # stable call-in surface + readstate's business logic
    │   ├── SystemMessageService.java, TranscriptReader.java
    │   ├── ReadSeqCache.java                   # MOVES from readstate/ (not yet moved); zero constructor deps,
    │   │                                        # not a Lombok candidate
    │   ├── ReadSeqFlushScheduler.java          # MOVES from readstate/ (not yet moved)
    │   └── exception/
    │       └── StoreRestoringException.java
    ├── websocket/
    │   └── controller/
    │       ├── ReadAckController.java          # MOVES from readstate/ (not yet moved)
    │       └── dto/
    │           └── ReadAckRequest.java         # NEW — extracted from being a nested record inside ReadAckController
    ├── event/                                  # NEW package — Spring @EventListener, WebSocket session lifecycle, no Kafka
    │   ├── SessionTrialMemberRegistry.java     # MOVES from readstate/listener/ (not yet moved)
    │   └── TrialDisconnectListener.java        # MOVES from readstate/listener/ (not yet moved)
    └── messaging/
        └── kafka/
            ├── config/
            │   └── ChatKafkaConfig.java         # already moved — NewTopic/KafkaTemplate beans
            ├── producer/
            │   └── NonceEvictionRequestProducer.java   # already moved
            ├── consumer/
            │   └── LastSeqUpdateListener.java   # MOVES from readstate/listener/ (not yet moved) — the one genuine
            │                                     # @KafkaListener, separated from the two @EventListener classes above
            │                                     # it previously shared a folder with
            └── streams/
                ├── config/
                │   └── TranscriptTopology.java   # already moved
                └── processor/
                    ├── TranscriptProcessor.java, NonceEvictionProcessor.java,
                    │   OutboxRelayProcessor.java, SeqCache.java           # already moved; TranscriptProcessor's
                    │                                                       # business logic unchanged (FR-006)
                    └── dto/
                        ├── ChatMessageRequested.java, SystemMessageRequested.java,
                        │   NonceEvictionRequested.java                    # MOVE from chat/dto/ (currently a flat,
                        │                                                   # not-yet-final location from an earlier
                        │                                                   # WIP commit) into this processor-scoped dto/
                        ├── SystemMessagePush.java                         # NEW — extracted from being a nested record
                        │                                                   # inside TranscriptProcessor
                        └── ChatMessagePush.java                           # NEW — same

src/test/java/com/pjh/confucius/
└── chat/
    ├── UnreadTrackingIT.java                   # stays at chat/ root — exercises model/service/messaging together
    ├── messaging/kafka/
    │   ├── producer/ (none currently)
    │   └── streams/processor/
    │       ├── MessageStoreBenchmarkIT.java, OutboxRelayProcessorTest.java, TranscriptProcessorPushIT.java,
    │       │   TranscriptProcessorTest.java, TranscriptRestartIT.java, TranscriptTopologyIT.java
    │       │                                     # RELOCATE from chat/transcript/topology/ (not yet moved) to mirror
    │       │                                     # TranscriptProcessor's new location
    │       └── NonceEvictionProcessorTest.java   # RELOCATE from chat/nonce/ (not yet moved)
    └── (readstate/websocket/event tests: none exist today — no relocation needed)
```

**Structure Decision**: Same single Spring Boot/Gradle project, package-by-domain,
consistent with 001–006's precedent. `transcript/`, `readstate/`, and `nonce/` are
deleted entirely once every class has moved. `trial/`, `auth/`, and `outbox/` are
out of scope beyond the two import-path fixes named in spec.md FR-009
(`TrialService`, `StatementService` → `chat/service/SystemMessageService` /
`chat/model/SystemMessageType`).

## Complexity Tracking

*No Constitution Check violations — not applicable.*
