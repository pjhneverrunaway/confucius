# Implementation Plan: Unread Tracking

**Branch**: `003-unread-tracking` | **Date**: 2026-12-10 | **Spec**: [spec.md](./spec.md)

## Summary

Finish 002-trial-message-store's deferred SystemMessage cutover —
`SystemMessageService` produces a `SystemMessageRequested` event to Kafka
instead of writing directly to Postgres, and the `SystemMessage`
JPA entity/table/repository are removed. Since `TranscriptProcessor`
itself never talks to `SimpMessagingTemplate` today, this also fills in
the real-time WebSocket push the cutover would otherwise silently drop —
directly inside `TranscriptProcessor.process()`, immediately after
`messageStore.put()` (same-server locality already guarantees the
owning instance holds both sockets in memory; see research.md §1), not
via a second Kafka hop. Add `Trial.last_seq` and `TrialMember.read_seq`
Postgres columns so a per-member, per-trial unread count
(`last_seq - read_seq`, never stored) can be computed. `last_seq` is kept
current by a separate, plain `@KafkaListener` on the existing
`transcript-entries-recorded` output topic — unlike the push, this is a
genuine cross-system write (to Postgres), which is exactly why it stays
out of `TranscriptProcessor` while the push doesn't. `read_seq` is kept
current via an in-memory cache, flushed periodically and on WebSocket
disconnect (defensively, not as a "session ended" signal) — never by
inferring that a member must have already read their own produced
events; they're acknowledged through the same mechanism as any other
event (research.md §7). Each flush that actually advances a member's
persisted `read_seq` also triggers cleanup of `nonceStore`, which
otherwise grows forever: a new `NonceEvictionProcessor`, sharing
`nonceStore` with `TranscriptProcessor` in the same topology (but
leaving `TranscriptProcessor` itself untouched), deletes that member's
now-unneeded nonce entries (research.md §10). All three topics
(`transcript-entries-requested`, `transcript-entries-recorded`, and the
new `nonce-eviction-requested`) get their partition count raised to 6
now, before any carries production data — both for future multi-instance
headroom and because the new topic must be co-partitioned with the
existing two to share `nonceStore` correctly.

## Technical Context

**Language/Version**: Java 17 (matches 001/002)

**Primary Dependencies**: Spring Boot 4.2.0 (existing) — reuses
`spring-kafka` (via `spring-boot-starter-kafka`, already present) for
`@KafkaListener`/`KafkaTemplate`, `spring-boot-starter-websocket` for
`SessionDisconnectEvent`, `spring-boot-starter-data-jpa`. No new
dependencies.

**Storage**: Postgres — adds `trial.last_seq`, `trial_member.read_seq`
columns; drops `system_message` (superseded by the Kafka Streams
transcript store 002 already built). No new storage mechanism.

**Testing**: JUnit 5; Testcontainers-Kafka + Testcontainers-Postgres
(both already added in 002), extending the existing integration-test
pattern — a real broker and a real Postgres instance, not mocks.

**Target Platform**: Linux server, single instance (matches 001/002)

**Project Type**: web-service (extends the existing single Gradle project)

**Performance Goals**: None beyond spec.md's Success Criteria —
correctness-oriented, matching 001/002's scale.

**Constraints**: The WebSocket push and the `last_seq` update must only
ever happen *after* a record is durably written to the transcript store,
never before — "store first, then send," per this project's evidentiary
posture (`wiki/Chat Routing System Design.md`). No direct Postgres write
may live inside `TranscriptProcessor` itself (would break the consistency
model its own state-store writes and FR-008 repair logic depend on — see
002's research.md §6); the WebSocket push is the one exception to
"keep side effects out of the processor," since it's a same-JVM,
same-instance operation with no external system involved (research.md
§1). `nonceStore` itself must never be moved out of Kafka Streams'
changelog-backed RocksDB storage — doing so would silently reintroduce
the duplicate-message bug 002's FR-008 exists to prevent for any
in-flight (sent, not yet confirmed) send across a restart (research.md
§10). All three transcript-related Kafka topics must share the same
partition count and keying scheme (co-partitioning) so
`NonceEvictionProcessor` and `TranscriptProcessor` land in the same task
and can share `nonceStore`; partition counts can only be safely raised
now, before any of them carries production data (Kafka's
`hash(key) % numPartitions` partitioner would otherwise risk reassigning
an existing trial's events to a different partition on a later resize,
breaking per-trial ordering).

**Scale/Scope**: Same handful-of-concurrent-two-member-trials scale as
001/002; not optimized for horizontal scale in this feature.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **Principle I (Legal-Metaphor Domain Consistency)**: PASS. `last_seq`,
  `read_seq`, and "unread count" are tracking/bookkeeping vocabulary, not
  new core domain nouns — the same exemption category 002's own
  Constitution Check already established for `seq`/`nonce`/changelog
  terms (transport/infrastructure-level, not business-domain concepts).
- **Principle II (Learning-Value-Driven Technical Choices)**: PASS. This
  feature deliberately introduces a plain Kafka consumer-group pattern
  (`@KafkaListener`) alongside 002's Processor-API topology — a distinct,
  complementary learning surface (consumer groups/offsets vs. Streams
  state stores) — plus WebSocket session-lifecycle handling
  (`SessionDisconnectEvent`) and a cache-aside-with-periodic-flush
  pattern. All feasible solo, all chosen for their learning value over
  the simplest possible shortcut (e.g. polling Postgres for unread counts
  instead of event-driven tracking).

No violations — Complexity Tracking table is not needed. Re-checked
post-Phase 1 design: no change — nothing in data-model.md or the
contracts introduces new domain vocabulary or an unjustified technology
choice beyond what Phase 0 already covers.

## Project Structure

### Documentation (this feature)

```text
specs/003-unread-tracking/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md         # Phase 1 output
├── quickstart.md         # Phase 1 output
├── contracts/            # Phase 1 output
│   └── unread-tracking-api.md
└── tasks.md              # Phase 2 output (/speckit-tasks — not yet created)
```

### Source Code (repository root)

Same single Gradle project as 001/002, extended with one new business
package (`readstate/`, for the logic this feature owns) — no new
infrastructure sub-package needed, since this reuses `platform/kafka/`
and `platform/websocket/` as they already exist:

```text
src/main/java/com/pjh/confucius/
├── outbox/                             # NEW — transactional outbox (research.md §12)
│   ├── OutboxEvent.java                # id, trialId, payload (pre-serialized JSON), createdAt — written in the SAME @Transactional method as the triggering business change
│   └── OutboxEventRepository.java      # just needs save()
├── readstate/                          # NEW — unread-tracking domain
│   ├── ReadSeqKey.java                 # (trialId, memberId) composite key for the in-memory cache
│   ├── ReadSeqCache.java               # ConcurrentHashMap<ReadSeqKey, Long> — the in-memory layer this feature caches writes in before flushing
│   ├── ReadAckController.java          # @MessageMapping STOMP handler: member acknowledges having seen up to seq N -> updates ReadSeqCache (same mechanism for the member's own echoed-back messages as anyone else's — no special-casing, see research.md §7)
│   ├── ReadSeqFlushScheduler.java      # @Scheduled(fixedRate = 15000) flush of ReadSeqCache -> TrialMember.read_seq (GREATEST-based, idempotent); on an actual advance, also produces a NonceEvictionRequested (research.md §5)
│   ├── TrialDisconnectListener.java    # @EventListener(SessionDisconnectEvent) -> looks up the session in SessionTrialMemberRegistry, defensively flushes that one member's cached read_seq; same NonceEvictionRequested production on an actual advance (research.md §11)
│   ├── SessionTrialMemberRegistry.java # @EventListener(SessionSubscribeEvent) -> records sessionId -> ReadSeqKey from the STOMP SUBSCRIBE frame's native headers, so TrialDisconnectListener can resolve a bare session ID back to (trialId, memberId) (research.md §11)
│   └── LastSeqUpdateListener.java      # @KafkaListener on transcript-entries-recorded: updates Trial.last_seq only (GREATEST-based) — a genuine cross-system Postgres write, which is exactly why this stays a separate listener rather than living inside TranscriptProcessor (see research.md §1/§4)
├── systemmessage/
│   ├── SystemMessageService.java       # MODIFIED — produces SystemMessageRequested instead of saving a JPA entity
│   ├── SystemMessage.java              # DELETED (superseded by message/SystemMessageEntry, already in 002)
│   └── SystemMessageRepository.java    # DELETED
├── message/
│   ├── SystemMessageRequestProducer.java # MODIFIED (no longer NEW-as-originally-planned) — writes an OutboxEvent row instead of calling Kafka directly; no KafkaTemplate dependency anymore (research.md §12 — fixes the dual-write bug the original version of this file had)
│   ├── OutboxRelayProcessor.java          # NEW — second source in TranscriptTopology: consumes Debezium's raw confucius.public.outbox_event envelope, parses {after.trialId, after.payload} itself (no Outbox Event Router SMT), forwards into transcript-entries-requested keyed by trialId (research.md §12)
│   ├── NonceEvictionRequested.java       # NEW — record(trialId, memberId, upToSeq), produced to the new nonce-eviction-requested topic
│   ├── NonceEvictionRequestProducer.java # NEW — thin KafkaTemplate wrapper publishing NonceEvictionRequested; called by readstate/ReadSeqFlushScheduler and readstate/TrialDisconnectListener — deliberately NOT outboxed, see research.md §12's self-healing argument
│   ├── NonceEvictionProcessor.java       # NEW — separate processor node in the same Topology, connected only to nonceStore (shares it with TranscriptProcessor via co-partitioning); scans and deletes that member's nonce entries with seq <= upToSeq (research.md §10)
│   ├── TranscriptTopology.java           # MODIFIED — now three independent sub-topologies in one Topology: (1) existing transcript-entries-requested -> TranscriptProcessor -> stores + transcript-entries-recorded sink, (2) nonce-eviction-requested -> NonceEvictionProcessor -> nonceStore (shared), (3) NEW: confucius.public.outbox_event -> OutboxRelayProcessor -> sink into transcript-entries-requested (yes, sub-topology (3) sinks into sub-topology (1)'s source topic — a supported pattern, equivalent to two separate Streams apps linked by a topic, just co-located here)
│   └── TranscriptProcessor.java          # MODIFIED — after messageStore.put(), pushes the recorded entry to /topic/trials/{trialId} directly via SimpMessagingTemplate (try/catch-wrapped, failures caught and logged, never propagated — research.md §1/§2), reshaped to the pre-existing wire shape (§3), THEN context.forward()s as before. No nonce-eviction or outbox-relay logic added here — each stays isolated in its own processor.
├── trial/
│   ├── Trial.java                      # MODIFIED — adds lastSeq field
│   └── TrialController.java            # MODIFIED — GET /api/trials/{trialId} response includes the requesting member's unreadCount (clamped at 0, see data-model.md)
├── member/
│   └── TrialMember.java                # MODIFIED — adds readSeq field
└── platform/kafka/
    └── KafkaStreamsConfig.java         # MODIFIED — adds a KafkaTemplate<UUID, String> producer bean (now used only by NonceEvictionRequestProducer, not SystemMessageRequestProducer); raises the two existing NewTopic partition counts to 6; adds a third NewTopic bean for nonce-eviction-requested, created at 6 partitions from the start

src/main/resources/
└── db/changelog/003-unread-tracking/
    ├── 001-drop-system-message-table.sql   # US1 — drops system_message now that nothing writes/reads it
    ├── 002-add-last-seq-and-read-seq.sql   # US2 — trial.last_seq, trial_member.read_seq, both NOT NULL DEFAULT 0
    └── 003-outbox-event-table.sql          # US1 (research.md §12) — id, trial_id, payload JSONB, created_at

docker-compose.yml                          # MODIFIED — postgres service gains `command` setting wal_level=logical; NEW connect service (debezium/connect image)
debezium/outbox-connector.json              # NEW — Debezium Postgres connector config (no Outbox Event Router transform), registered via a one-shot curl service mirroring the existing liquibase service's pattern

src/test/java/com/pjh/confucius/readstate/
└── (Testcontainers-Kafka + Testcontainers-Postgres integration tests —
    real end-to-end: produce a SystemMessageRequested, verify it's pushed
    over WebSocket AND Trial.last_seq advances; verify ReadSeqCache flush
    + disconnect-flush paths against a real TrialMember row; verify a
    NonceEvictionRequested actually removes the targeted nonce entries
    and leaves newer ones alone)
src/test/java/com/pjh/confucius/message/
└── OutboxRelayProcessorTest.java        # NEW — TopologyTestDriver test feeding a synthetic Debezium envelope JSON directly, asserting the correctly-reshaped record lands on transcript-entries-requested keyed by trialId (research.md §12)
```

**Structure Decision**: Same single Spring Boot/Gradle project,
package-by-domain, with this feature's own logic isolated in new
`outbox/` and `readstate/` packages — consistent with 001/002's
precedent of giving each feature's distinct business concern its own
package (`statement/`, `systemmessage/`, `message/`). The one new
piece of *infrastructure* (not Java structure) is a Kafka Connect worker
running Debezium, added as a new docker-compose service — this is a
genuine new moving part, unlike the `KafkaTemplate` bean, which stays
small enough to live in the existing `platform/kafka/KafkaStreamsConfig.java`.

## Complexity Tracking

*No Constitution Check violations — not applicable.*
