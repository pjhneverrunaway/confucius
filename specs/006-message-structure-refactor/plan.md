# Implementation Plan: Chat Feature Structure Refactor (message/ + systemmessage/ + readstate/ → chat/)

**Branch**: `006-message-structure-refactor` | **Date**: 2026-12-29 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/006-message-structure-refactor/spec.md`

## Summary

A module-spanning internal-structure refactor with no new user-facing capability:
(1) merge `message/` (16 classes), `systemmessage/` (2 classes), and
`readstate/` (7 classes) into one `chat/` package — they are one pipeline
(produce a transcript entry / nonce-eviction request / read-ack, store it, push
it) split across three names only because they were written in different
features (002-trial-message-store, 003-unread-tracking); (2) organize `chat/`
by pipeline role — `transcript/`, `nonce/`, `readstate/` sub-packages, each
grouped internally by what a class *is* (topology/processor, producer,
listener, scheduler, store/cache, record/model, service, web) rather than
005's `domain/web/service` convention, which doesn't fit a package with no JPA
entity and only one controller; (3) converge ten classes across the merged
package onto Lombok's `@RequiredArgsConstructor`, matching 005's existing
convention elsewhere; (4) move the three `004-auth`-only classes out of
`platform/websocket/` into `auth/websocket/service/`; (5) move the four
chat-only `NewTopic` beans and `transcriptKafkaTemplate` out of
`platform/kafka/KafkaStreamsConfig.java` into `chat/config/kafka/`, and
eliminate that file's `topology(...)` bridge bean by exposing
`TranscriptTopology`'s own `Topology` as a `@Bean` method on itself.

## Technical Context

**Language/Version**: Java 17 (unchanged, matches 001–005)

**Primary Dependencies**: Spring Boot 4.2.0, Spring Kafka Streams (raw
Processor API, no StreamsBuilder DSL), Spring WebSocket/STOMP, Spring Data
JPA (unaffected — `chat/` has no entity), Lombok (existing project
dependency — this refactor extends its existing `@RequiredArgsConstructor`
usage, does not introduce it).

**Storage**: Postgres (`outbox_event` table, unchanged — still written by
`StatementService` and `chat/transcript/SystemMessageService`, both outside
this plan's scope to alter); Kafka + Kafka Streams/RocksDB (existing topics,
unchanged names/partition counts — only *which file declares them* moves).

**Testing**: JUnit 5, Testcontainers-Postgres/Kafka, Awaitility — all
existing. No new test infrastructure. SC-003 requires the full existing
suite (`message/`'s 7 test classes, `platform/websocket/`'s 2) to pass with
only import-path/constructor-shape changes, never an assertion change — same
bar 005's SC-003 set. `systemmessage/` and `readstate/` have no dedicated
test classes of their own today; their behavior is exercised indirectly
through `message/`'s `UnreadTrackingIT` (imports `ReadSeqCache`,
`ReadSeqFlushScheduler`, `SystemMessageType` directly) and
`TranscriptProcessorPushIT`.

**Target Platform**: Linux server (unchanged).

**Project Type**: web-service (extends the existing single Gradle project;
no new module, no new service boundary).

**Performance Goals**: N/A — structural refactor only, no behavior change
(spec.md FR-003).

**Constraints**:
- FR-003: no externally observable behavior change at all — same topics,
  same topology semantics, same WebSocket delivery, same read-ack/flush/
  nonce-eviction timing, same outbox→CDC→Kafka Streams pipeline. Unlike 005,
  this plan has zero contract-level exceptions — no `contracts/` directory is
  produced (nothing here touches a wire-facing request/response shape).
- FR-001/FR-002: the pipeline-role subfolder scheme and Lombok convergence
  apply only to the classes actually in `message/`, `systemmessage/`, and
  `readstate/` today — not a blanket rewrite of unrelated packages.
- FR-004/FR-005: `platform/websocket/`'s `WebSocketConfig.java` and
  `platform/kafka/`'s `kafkaStreams`/`startKafkaStreams` are explicitly
  excluded from any move — both are genuinely generic/shared infrastructure.

**Scale/Scope**: Same handful-of-concurrent-two-member-trials scale as
001–005; this is a maintainability pass, not a scale change.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **Principle I (Legal-Metaphor Domain Consistency)**: PASS, with a
  deliberate naming decision recorded here rather than silently passed.
  `chat/` reads, on its face, like exactly the "generic chat terminology"
  Principle I warns against. Resolved with the project owner: `chat/` is
  **package-organization/grouping vocabulary only** — the same exemption
  005 gave `domain/`/`web/`/`service/` and 002/003 gave `seq`/`nonce`/
  `outbox` (research.md of 005, §4) — not a core domain concept being named.
  The actual domain-facing vocabulary underneath it keeps (and reinforces)
  the courtroom metaphor already established in this codebase: the
  `transcript/` sub-package name and its `Transcript*` classes
  (`TranscriptEntry`, `TranscriptTopology`, `TranscriptReader`) read
  directly as "trial transcript," not generic chat. No new domain
  vocabulary competing with `Trial`/`Statement`/`SystemMessage` is
  introduced by this plan.
- **Principle II (Learning-Value-Driven Technical Choices)**: PASS. No
  technology change — pure reorganization, constructor-injection
  convergence, and config relocation. Re-affirms 005's own conclusion that
  this project stops at pipeline-role/layer package organization, with no
  repository-interface abstraction, use-case classes, or mapper layer
  introduced here either.

No violations — Complexity Tracking table is not needed. Re-checked
post-Phase 1 design: no change — data-model.md introduces no new domain
vocabulary or unjustified technology choice beyond what this section
already covers.

## Project Structure

### Documentation (this feature)

```text
specs/006-message-structure-refactor/
├── plan.md               # This file
├── research.md           # Phase 0 output
├── data-model.md         # Phase 1 output
├── quickstart.md         # Phase 1 output
└── tasks.md              # Phase 2 output (/speckit-tasks — not yet created)
```

No `contracts/` directory — this plan makes zero wire-contract changes
(FR-003), unlike 005's one documented REST-response exception.

### Source Code (repository root)

Same single Gradle project as 001–005, package-by-domain. `message/`,
`systemmessage/`, and `readstate/` are removed; everything they contained
now lives under one new top-level `chat/` package. `platform/websocket/`
and `platform/kafka/` each lose the classes/beans that belong to `chat/`,
keeping only what's genuinely shared.

```text
src/main/java/com/pjh/confucius/
├── chat/
│   ├── transcript/                           # core pipeline: chat + system messages as one transcript
│   │   ├── TranscriptTopology.java           # gains @RequiredArgsConstructor; gains @Bean public Topology topology() { return build(); }
│   │   │                                      # replacing platform/kafka/KafkaStreamsConfig's former bridge bean (FR-005)
│   │   ├── TranscriptProcessor.java          # gains @RequiredArgsConstructor
│   │   ├── OutboxRelayProcessor.java         # gains @RequiredArgsConstructor
│   │   ├── SystemMessageService.java         # relocated from systemmessage/; already @RequiredArgsConstructor, unchanged
│   │   ├── TranscriptReader.java             # gains @RequiredArgsConstructor
│   │   ├── TranscriptKey.java, TranscriptEntry.java, ChatMessageEntry.java, SystemMessageEntry.java,
│   │   │   ChatMessageRequested.java, SystemMessageRequested.java                      # plain records, unchanged
│   │   ├── SystemMessageType.java            # relocated from systemmessage/, unchanged (enum)
│   │   ├── SeqCache.java                     # store/cache, unchanged
│   │   └── StoreRestoringException.java      # unchanged
│   ├── nonce/                                 # nonce-eviction sub-pipeline, triggered by readstate flush
│   │   ├── NonceEvictionProcessor.java       # gains @RequiredArgsConstructor
│   │   ├── NonceEvictionRequestProducer.java # gains @RequiredArgsConstructor
│   │   └── NonceEvictionRequested.java, NonceKey.java                                   # plain records, unchanged
│   ├── readstate/                             # relocated from the former readstate/ (same name, new parent)
│   │   ├── ReadSeqCache.java                 # zero constructor deps — not a Lombok candidate (FR-002 exception)
│   │   ├── ReadSeqFlushScheduler.java        # gains @RequiredArgsConstructor
│   │   ├── ReadSeqKey.java                   # plain record, unchanged
│   │   ├── LastSeqUpdateListener.java        # gains @RequiredArgsConstructor
│   │   ├── SessionTrialMemberRegistry.java   # zero constructor deps — not a Lombok candidate; stays a listener despite
│   │   │                                      # also being a store (Edge Cases) — its primary integration point is @EventListener
│   │   ├── TrialDisconnectListener.java      # gains @RequiredArgsConstructor
│   │   └── ReadAckController.java            # gains @RequiredArgsConstructor; the one controller in chat/
│   └── config/
│       └── kafka/
│           └── ChatKafkaConfig.java          # NEW — the four NewTopic beans (transcriptEntriesRequestedTopic,
│                                              # transcriptEntriesRecordedTopic, outboxCdcTopic, nonceEvictionRequestedTopic)
│                                              # and transcriptKafkaTemplate, moved verbatim from platform/kafka/KafkaStreamsConfig
│                                              # (FR-005) — unchanged topic names/partitions/serializers
├── auth/
│   └── websocket/
│       └── service/                           # NEW subpackage
│           ├── SingleSessionWebSocketHandlerDecoratorFactory.java  # relocated from platform/websocket/ (FR-004)
│           ├── HttpSessionIdHandshakeInterceptor.java              # relocated from platform/websocket/ (FR-004)
│           └── HttpSessionDestructionListener.java                 # relocated from platform/websocket/ (FR-004)
└── platform/
    ├── websocket/
    │   └── WebSocketConfig.java               # UNCHANGED — stays; the only file left in this package
    └── kafka/
        └── KafkaStreamsConfig.java            # SLIMMED — keeps only kafkaStreams bean + startKafkaStreams listener;
                                                 # loses the topology(...) bridge bean and its TranscriptTopology import entirely

src/test/java/com/pjh/confucius/
├── chat/
│   ├── transcript/
│   │   ├── MessageStoreBenchmarkIT.java, OutboxRelayProcessorTest.java, TranscriptProcessorPushIT.java,
│   │   │   TranscriptProcessorTest.java, TranscriptRestartIT.java, TranscriptTopologyIT.java   # relocated from message/
│   │   └── (no new tests — import paths only)
│   ├── nonce/
│   │   └── NonceEvictionProcessorTest.java   # relocated from message/
│   └── UnreadTrackingIT.java                 # relocated from message/, kept at chat/ root (not transcript/ or readstate/
│                                               # specifically) — it genuinely exercises all three sub-packages together
│                                               # (imports ReadSeqCache, ReadSeqFlushScheduler, SystemMessageType directly)
└── auth/
    └── websocket/
        ├── SingleSessionWebSocketIT.java, HttpSessionDestructionIT.java   # relocated from platform/websocket/
```

**Structure Decision**: Same single Spring Boot/Gradle project,
package-by-domain, consistent with 001–005's precedent. `chat/` is a new
top-level package absorbing three existing ones; `message/`,
`systemmessage/`, and `readstate/` are deleted entirely once every class
has moved. `platform/security/`, `platform/web/`, `WebSocketConfig.java`,
and `platform/kafka/`'s `kafkaStreams`/`startKafkaStreams` are out of scope
for this plan (not touched by any user story) and remain separate efforts
if and when taken up, per spec.md's Assumptions.

## Complexity Tracking

*No Constitution Check violations — not applicable.*
