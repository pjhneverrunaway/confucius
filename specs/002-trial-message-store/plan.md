# Implementation Plan: Trial Message Store

**Branch**: `002-trial-message-store` | **Date**: 2026-12-04 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/002-trial-message-store/spec.md`

## Summary

Replace 001-trial-lifecycle's direct-Postgres persistence of SystemMessage
(already built) and ChatMessage (deferred there specifically for this) with
a Kafka Streams application: a Processor-API topology that durably stores
both event types in a local RocksDB-backed state store, keyed by
`(trialId, seq)` for ordered pagination, deduplicates client-resent chat
messages by nonce with self-healing repair logic, and forwards each
recorded event downstream for WebSocket push and future derived work
(e.g. unread-count tracking, a separate later feature). Single-instance
scope only — no Interactive Query, no multi-instance routing.

## Technical Context

**Language/Version**: Java 17 (matches 001-trial-lifecycle)

**Primary Dependencies**: Spring Boot 4.2.0 (existing) —
`spring-boot-starter-web`, `spring-boot-starter-websocket` (existing, for
the downstream push); `kafka-streams`; `spring-kafka` (Spring-managed
`KafkaStreams` lifecycle + `KafkaTemplate` for producing from
001-trial-lifecycle's rewired `SystemMessageService` and the
soon-to-exist chat-send path)

**Storage**: Kafka (durable log, source of truth for replay/restore) +
RocksDB (local state store, Kafka-Streams-managed) for the two event
stores (`messageStore`, `nonceStore`). No Postgres involvement for this
feature's data — `Trial`/`TrialMember`/`Statement`/`VerdictRequest`/
`Verdict` stay exactly as 001 built them.

**Testing**: JUnit 5 (existing). `TopologyTestDriver` (Kafka Streams' own
no-broker-needed test harness) for the deterministic FR-008 test — pre-seed
`nonceStore` with a nonce→seq mapping, leave `messageStore` empty at that
key, drive a resend through the topology, assert the repair write happens.
Testcontainers-Kafka for integration tests exercising the real topology end
to end (ordering, restart-survival, restoration-in-progress read failure),
extending 001's research.md §5 "always test against the real thing"
pattern to Kafka. The true process-kill fault-injection test is a tracked
follow-up (spec.md Assumptions), not built in this pass.

**Target Platform**: Linux server, single instance, containerized (matches
001-trial-lifecycle)

**Project Type**: web-service (extends the existing single Gradle project)

**Performance Goals**: None beyond spec.md's Success Criteria (SC-001 to
SC-004) — correctness-oriented, matching 001's scale (a handful of
concurrent two-member trials)

**Constraints**: Single Kafka Streams task per trial partition (no
cross-partition work); no reliance on a cross-store RocksDB transaction —
correctness rests on application-level repair logic, with Kafka Streams'
task-commit ordering as a secondary backing argument (spec.md
Assumptions); default `LogAndFailProcessingExceptionHandler` (Kafka 3.9+)
MUST be preserved — no catching-and-swallowing an exception around a
state-store write; a running Kafka broker (via Docker) is a required local
dependency, no embedded/in-memory substitute (spec.md Clarifications)

**Scale/Scope**: Small — same as 001-trial-lifecycle; not optimized for
horizontal scale in this feature

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **Principle I (Legal-Metaphor Domain Consistency)**: PASS. No new
  courtroom-domain concepts are introduced — `SystemMessage`/`ChatMessage`
  are 001's existing domain terms, unchanged in meaning here. The new
  vocabulary this feature adds (`nonce`, `seq`, changelog/state-store
  terms) is transport/infrastructure-level, the same category as
  `WebSocketConfig`'s terms in 001 — exempt from the courtroom-metaphor
  requirement, which governs core domain concepts, not plumbing.
- **Principle II (Learning-Value-Driven Technical Choices)**: PASS. This
  entire feature exists because of this principle — Kafka Streams +
  RocksDB is deliberately chosen over the simpler "keep writing to
  Postgres" option for its backend-engineering learning value (per
  spec.md Assumptions and the original wiki design), while remaining
  feasible to build solo with guidance.

No violations — Complexity Tracking table is not needed. Re-checked
post-Phase 1 design: no change — the dedup/repair/cache-aside design
(research.md, data-model.md) adds no new domain vocabulary and no new
technology choice beyond what Phase 0 already justified.

## Project Structure

### Documentation (this feature)

```text
specs/002-trial-message-store/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md         # Phase 1 output
├── quickstart.md         # Phase 1 output
├── contracts/            # Phase 1 output
│   └── message-store-api.md
└── tasks.md              # Phase 2 output (/speckit-tasks — not yet created)
```

### Source Code (repository root)

Same single Gradle project as 001-trial-lifecycle, extended with one new
business package (`message/`, for the domain logic this feature owns) and
one new infrastructure sub-package (`platform/kafka/`, mirroring how
001's `platform/websocket/` holds only transport config, never domain
logic):

```text
src/main/java/com/pjh/confucius/
├── message/                          # NEW — Trial Transcript domain
│   ├── TranscriptKey.java            # (trialId, seq) composite key — fixed-width big-endian encoding for ordered range scans
│   ├── TranscriptEntry.java          # sealed interface: SystemMessageEntry | ChatMessageEntry (data-model.md) — not one generic envelope
│   ├── SystemMessageEntry.java       # record: type, payload, recordedAt
│   ├── ChatMessageEntry.java         # record: memberId, content, recordedAt
│   ├── NonceKey.java                 # (trialId, memberId, nonce) composite key — dedup lookup, value = assigned seq
│   ├── TranscriptTopology.java       # builds the Topology: input topic -> Processor -> {messageStore, nonceStore} -> forward
│   ├── TranscriptProcessor.java      # Processor API impl: nonce dedup + self-healing repair + cache-aside seq assignment + store writes
│   ├── SeqCache.java                 # in-memory HashMap cache-aside layer in front of messageStore's own last-seq lookup (no separate durable counter store)
│   └── TranscriptReader.java         # read-side: ordered history for a trialId via Interactive Query against the local store; fails clearly if the store is still restoring
└── platform/
    └── kafka/
        └── KafkaStreamsConfig.java   # infra only: application.id, bootstrap servers, StreamsBuilder/Topology registration, lifecycle — never business logic (research.md §6, 001-trial-lifecycle)

src/main/resources/
└── application.yaml                  # extended with spring.kafka.* / streams.* properties (bootstrap servers, application.id)

src/test/java/com/pjh/confucius/message/
├── TranscriptProcessorTest.java      # TopologyTestDriver-based, incl. the FR-008 deterministic repair test
└── (Testcontainers-Kafka integration tests — full topology, restart-survival, restoration-in-progress read failure)
```

**Structure Decision**: Same single Spring Boot/Gradle project as
001-trial-lifecycle, package-by-domain, with this feature's domain logic in
a new `message/` package and its infrastructure wiring in
`platform/kafka/` — consistent with 001's existing `platform/websocket/`
split (infra holds no business logic; no hexagonal/ports abstraction is
introduced, matching 001's precedent, since there is no planned need to
swap Kafka/RocksDB for another mechanism).

## Complexity Tracking

*No Constitution Check violations — not applicable.*
