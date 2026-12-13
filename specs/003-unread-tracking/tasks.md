---

description: "Task list for Unread Tracking implementation"
---

# Tasks: Unread Tracking

**Input**: Design documents from `/specs/003-unread-tracking/`

**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/unread-tracking-api.md, quickstart.md

**Tests**: Included — plan.md's Technical Context commits to Testcontainers-Kafka + Testcontainers-Postgres integration tests, extending 002's own testing pattern (real broker, real Postgres, not mocks).

**Organization**: Tasks are grouped by user story (spec.md priorities) so each can be implemented and tested independently. US2 depends on US1 (spec.md: "Nothing else ... can treat 'a trial's transcript' as one coherent, ordered sequence until this is true"), so despite both being P1, they're implemented in that order, not in parallel.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no unmet dependency)
- **[Story]**: Which user story this task belongs to (US1, US2)
- All paths are under the existing single Gradle project, package
  `com.pjh.confucius` (plan.md Project Structure)

---

## Phase 1: Setup

**Purpose**: Shared Kafka infrastructure both user stories depend on.

- [X] T001 Raise `transcript-entries-requested` and
  `transcript-entries-recorded`'s `NewTopic` partition counts from 1 to 6
  in `src/main/java/com/pjh/confucius/platform/kafka/KafkaStreamsConfig.java`
  (research.md §8 — must happen now, before either topic carries
  production data; Kafka's `hash(key) % numPartitions` partitioner would
  otherwise risk reassigning an existing trial's events to a different
  partition on a later resize)
- [X] T002 Add a `KafkaTemplate<UUID, String>` producer bean in
  `src/main/java/com/pjh/confucius/platform/kafka/KafkaStreamsConfig.java`,
  configured with `UUIDSerializer` for the key (matching
  `TranscriptTopology.INPUT_TOPIC`'s key type) and `StringSerializer` for
  the value (plan.md Project Structure)

**Checkpoint**: Compiles; no behavior change yet; existing 002 tests
still pass.

---

## Phase 2: User Story 1 - System messages recorded through the shared transcript store (Priority: P1) 🎯 MVP

**Goal**: `SystemMessageService` produces events to Kafka instead of
writing directly to Postgres; `TranscriptProcessor` pushes the recorded
entry over WebSocket itself (filling in the real-time delivery the
cutover would otherwise silently drop); the `SystemMessage`
entity/table/repository are removed.

**Independent Test**: Create a trial, join it as a second member, and
confirm readiness — verify each resulting system message is retrievable
from the shared transcript store (not Postgres), arrives in real time
over `/topic/trials/{trialId}` exactly as before, and survives a server
restart (spec.md US1).

### Tests for User Story 1

- [X] T003 [P] [US1] Testcontainers-Kafka integration test in
  `src/test/java/com/pjh/confucius/message/TranscriptProcessorPushIT.java`:
  produce a `SystemMessageRequested` via a real `KafkaTemplate`, verify
  (a) the recorded entry is pushed to `/topic/trials/{trialId}` reshaped
  to the pre-existing wire shape (`trialId`, `seq`, `type`, `payload`,
  `createdAt` — research.md §3), and (b) it's still readable via
  `TranscriptReader.readHistory()` after a restart-and-reconnect of the
  `KafkaStreams` instance, matching 002's `TranscriptRestartIT` pattern
  (research.md §1, §2)

### Implementation for User Story 1

- [X] T004 [P] [US1] Create `SystemMessageRequestProducer` in
  `src/main/java/com/pjh/confucius/message/SystemMessageRequestProducer.java`:
  wraps the `KafkaTemplate<UUID, String>` from T002, JSON-serializes a
  `SystemMessageRequested` (already exists, from 002) and publishes it
  keyed by `trialId` to `TranscriptTopology.INPUT_TOPIC` (depends on:
  T002)
- [X] T005 [US1] Modify
  `src/main/java/com/pjh/confucius/message/TranscriptProcessor.java`:
  inject a `SimpMessagingTemplate` via the constructor; in both
  `processSystemMessageRequested` and `processChatMessageRequested`
  (kept consistent for when 001's chat send path lands later), after the
  relevant `messageStore.put()` call, reshape the just-built entry to the
  pre-existing wire shape and push it to `/topic/trials/{trialId}` via
  `SimpMessagingTemplate.convertAndSend`, wrapped in try/catch so any
  exception is logged and never propagated — never allowed to reach
  Kafka Streams' `LogAndFailProcessingExceptionHandler` (research.md §1,
  §2, §3)
- [X] T006 [US1] Modify
  `src/main/java/com/pjh/confucius/message/TranscriptTopology.java`'s
  processor supplier to pass a `SimpMessagingTemplate` into each new
  `TranscriptProcessor` instance it creates (depends on: T005)
- [X] T007 [US1] Modify
  `src/main/java/com/pjh/confucius/systemmessage/SystemMessageService.java`'s
  `append(UUID trialId, SystemMessage.Type type, Map<String, Object> payload)`:
  replace the `systemMessageRepository.save(...)` +
  `messagingTemplate.convertAndSend(...)` body with a call to
  `SystemMessageRequestProducer`; keep the same method signature so
  `TrialService`/`StatementService` call sites don't change; adjust the
  return type since there's no JPA entity to hand back (research.md §9)
  (depends on: T004)
- [X] T008 [US1] Delete
  `src/main/java/com/pjh/confucius/systemmessage/SystemMessage.java` and
  `src/main/java/com/pjh/confucius/systemmessage/SystemMessageRepository.java`
  (superseded by `message/SystemMessageEntry`, already in 002 — see
  data-model.md "Removed: SystemMessage") (depends on: T007)
- [X] T009 [US1] Write the Liquibase changeset dropping the
  `system_message` table in
  `src/main/resources/db/changelog/003-unread-tracking/001-drop-system-message-table.sql`,
  and add its `include` to `db.changelog-master.yaml` (depends on: T008)

### Revision: reliable outbox delivery (found during implementation — research.md §12)

**Why this exists**: T004's original implementation had
`SystemMessageRequestProducer` call `KafkaTemplate.send()` directly from
inside `SystemMessageService.append()`, itself called from inside
`TrialService`'s `@Transactional` methods. `send()` is fire-and-forget by
default — a background-thread failure after the method returns would let
the DB transaction commit while the corresponding system message never
exists anywhere. Found and fixed before moving to US2, per FR-001a
(added to spec.md as part of this fix). Task IDs are sub-lettered off
T004 (rather than renumbering the whole file) since T005-T032 are
unaffected and several are already complete.

- [X] T004a [US1] Create `OutboxEvent` entity (`id`, `trialId`,
  `payload`, `createdAt`) in
  `src/main/java/com/pjh/confucius/outbox/OutboxEvent.java`
- [X] T004b [P] [US1] Create `OutboxEventRepository` in
  `src/main/java/com/pjh/confucius/outbox/OutboxEventRepository.java`
  (depends on: T004a)
- [X] T004c [US1] Write the Liquibase changeset creating `outbox_event`
  (`id UUID PK`, `trial_id UUID NOT NULL`, `payload JSONB NOT NULL`,
  `created_at TIMESTAMP NOT NULL`) in
  `src/main/resources/db/changelog/003-unread-tracking/003-outbox-event-table.sql`,
  and add its `include` to `db.changelog-master.yaml` (depends on: T004a)
- [X] T004d [US1] Modify
  `src/main/java/com/pjh/confucius/message/SystemMessageRequestProducer.java`:
  replace the `KafkaTemplate`/`kafkaTemplate.send(...)` body with
  `outboxEventRepository.save(new OutboxEvent(trialId, json))` — same
  `publish(UUID, SystemMessageType, Map)` signature, so
  `SystemMessageService` (T007) needs no further changes at all
  (research.md §12) (depends on: T004b)
- [X] T004e [US1] Modify `docker-compose.yml`'s `postgres` service to run
  with `wal_level=logical` (Debezium's logical-decoding requirement —
  research.md §12)
- [X] T004f [US1] Add a new `connect` service to `docker-compose.yml`
  (`debezium/connect` image — bundles the Debezium Postgres connector),
  wired to the existing `kafka`/`postgres` services, with
  `value.converter.schemas.enable=false`/`key.converter.schemas.enable=false`
  so the CDC envelope arrives unwrapped (research.md §12)
- [X] T004g [US1] Create the Debezium Postgres connector config (no
  Outbox Event Router transform — research.md §12's "why not the
  built-in SMT") in `debezium/outbox-connector.json`: watches
  `public.outbox_event`, `plugin.name=pgoutput`, auto-created replication
  slot/publication
- [X] T004h [US1] Add a one-shot connector-registration service to
  `docker-compose.yml` (mirrors the existing `liquibase` service's
  pattern — explicit, not automatic) that `curl`s
  `debezium/outbox-connector.json` to the `connect` service's REST API
  once Connect is up (depends on: T004f, T004g)
- [X] T004i [P] [US1] Create `OutboxRelayProcessor` in
  `src/main/java/com/pjh/confucius/message/OutboxRelayProcessor.java`:
  `Processor<String, String, UUID, String>` (no shared state store needed
  — this is a separate sub-topology) — parses Debezium's raw envelope
  (`{before, after, source, op, ts_ms}`), filters to `op == "c"`,
  extracts `after.trialId`/`after.payload`, forwards a record keyed by
  the parsed `trialId` (research.md §12)
- [X] T004j [US1] Modify
  `src/main/java/com/pjh/confucius/message/TranscriptTopology.java`:
  add `confucius.public.outbox_event` as a second, independent source
  (String key/value deserializers — the row's own outbox `id` as key is
  irrelevant and discarded), add the `OutboxRelayProcessor` node, and
  sink its output into the existing `TranscriptTopology.INPUT_TOPIC`
  (`transcript-entries-requested`) — a third independent sub-topology
  inside the same `Topology` (depends on: T004i)
- [X] T004k [P] [US1] `TopologyTestDriver` test in
  `src/test/java/com/pjh/confucius/message/OutboxRelayProcessorTest.java`:
  pipe a synthetic Debezium envelope JSON directly into the outbox-event
  source topic, assert the correctly-reshaped, correctly-keyed record
  lands on `transcript-entries-requested` (and that a non-`"c"` op is
  ignored) (depends on: T004j)
- [X] T004l [US1] End-to-end manual verification against real
  docker-compose services: create a trial, confirm an `outbox_event` row
  appears, confirm it's relayed through Debezium → `OutboxRelayProcessor`
  → `TranscriptProcessor` → pushed over `/topic/trials/{trialId}` and
  readable via `TranscriptReader` (depends on: T004h, T004j)

  **Resolved**: the real root cause was not Connect's REST layer at all —
  it was the single-broker Kafka cluster's `__consumer_offsets` topic
  failing to auto-create (`INVALID_REPLICATION_FACTOR`, default of 3
  against 1 broker), which silently wedges *any* consumer group's
  coordinator state forever, including Kafka Connect's own group
  protocol. Fixed by adding `KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR: 1`
  (plus the transaction-log equivalents) to `docker-compose.yml`'s
  `kafka` service. Confirmed via `docker compose logs kafka` that the
  group stabilized within seconds after the fix, vs. never, before it.

  Two more gaps surfaced and were fixed while exercising this end to
  end: (1) `KafkaStreamsConfig` had no `NewTopic` bean for
  `TranscriptTopology.OUTBOX_CDC_TOPIC` — it's a Streams source topic
  like the other two, so it must exist before `KafkaStreams.start()`,
  but nothing had been creating it explicitly; added one. (2) that led
  to a design discussion on its partition count — Debezium defaults to
  keying CDC messages by the source row's own PK, which would let two
  outbox rows for the *same* trial land on different partitions and be
  relayed out of order; resolved by setting
  `debezium/outbox-connector.json`'s `message.key.columns` to
  `public.outbox_event:trial_id`, letting the topic safely use 6
  partitions (matching the other two) while preserving per-trial order —
  verified empirically by inserting rows across two trials directly and
  confirming via `kafka-console-consumer --print-partition` that every
  row for a given trial landed on one partition. See research.md §12 for
  the full writeup.

  Full manual run: created a trial via `POST /api/trials`, joined a
  second member via `POST /{id}/join`, confirmed both produced an
  `outbox_event` row (`psql`), confirmed both were relayed onto
  `transcript-entries-recorded` correctly keyed by `trialId` and in the
  correct causal order (seq 1, 2 — `kafka-console-consumer`), confirmed
  `system_message` table doesn't exist, confirmed no exceptions in the
  app log around the `SimpMessagingTemplate` push, then fully restarted
  the app process and re-read the topic — identical two entries, same
  seqs, no loss or duplication.

**Checkpoint**: User Story 1 is independently functional and testable
(quickstart.md steps 1-2), now with reliable delivery (FR-001a).

---

## Phase 3: User Story 2 - Members can tell whether they've missed anything since they last looked (Priority: P1)

**Goal**: `Trial.lastSeq`/`TrialMember.readSeq` stay correctly tracked
(via a dedicated Kafka listener and an in-memory cache with periodic +
disconnect flushing), `GET /api/trials/{trialId}` reports a per-member
unread count, and `nonceStore` gets cleaned up as a side effect of
confirmed reads instead of growing forever.

**Independent Test**: Given a trial with two members, have one trigger
an event while the other hasn't acknowledged the trial's current state;
verify the second member's unread count reflects it and only clears once
they explicitly acknowledge (spec.md US2). Depends on US1 (needs a
working produce→store→push pipeline to have anything to track).

### Tests for User Story 2

- [X] T010 [P] [US2] `TopologyTestDriver`-based test (no broker, matching
  002's `TranscriptProcessorTest` pattern) in
  `src/test/java/com/pjh/confucius/message/NonceEvictionProcessorTest.java`:
  pre-seed `nonceStore` with several nonces for one `(trialId, memberId)`
  at various seqs, pipe a `NonceEvictionRequested(trialId, memberId, upToSeq)`
  through `NonceEvictionProcessor`, assert only entries with
  `seq <= upToSeq` are removed and entries for other members/trials or
  higher seqs are untouched (research.md §10)
- [X] T011 [P] [US2] Testcontainers-Postgres integration test in
  `src/test/java/com/pjh/confucius/trial/ReadSeqFlushIT.java`: exercise
  `TrialRepository.advanceLastSeqIfGreater` and
  `TrialMemberRepository.advanceReadSeqIfGreater` directly against a real
  Postgres instance — verify a lower incoming seq is a no-op (returns 0
  rows affected), a higher one advances and reports 1 row affected, and
  concurrent/redundant calls are idempotent (data-model.md
  `Trial.lastSeq`, `TrialMember.readSeq`)
- [X] T012 [P] [US2] Testcontainers-Kafka + Testcontainers-Postgres
  end-to-end integration test in
  `src/test/java/com/pjh/confucius/message/UnreadTrackingIT.java`:
  produce a `SystemMessageRequested`, verify `Trial.lastSeq` advances via
  `LastSeqUpdateListener`; simulate a read-acknowledgment reaching
  `ReadSeqCache`, trigger a flush, verify `TrialMember.readSeq` advances
  **and** a `NonceEvictionRequested` fires when a chat nonce existed at
  or below that seq, confirming it's removed afterward (research.md §4,
  §5, §10)
- [X] T013 [P] [US2] Testcontainers-Postgres integration test in
  `src/test/java/com/pjh/confucius/trial/TrialControllerUnreadCountIT.java`
  exercising `GET /api/trials/{trialId}?memberId=...` directly (not just
  the underlying repository/Kafka plumbing — covers spec.md US2's four
  acceptance scenarios and SC-002/SC-003/SC-004 end to end): `unreadCount`
  is 0 right after that member's `readSeq` is advanced to match
  `lastSeq`; is `>0` when another member produced an event this member
  hasn't acknowledged; is unaffected by the member's own produced event
  (seed `readSeq`/`lastSeq` as if their own action already advanced both,
  per research.md §7 — their own action was never counted unread in the
  first place, so there's nothing to "clear"); and is unchanged by
  simulating a disconnect/reconnect (no read-ack sent) between two reads
  (depends on: T031 — written first per TDD, expected to fail until then)

  **Note**: `TestRestTemplate` doesn't exist in this Spring Boot version
  (test slices like it were removed) — used `@LocalServerPort` +
  `org.springframework.web.client.RestClient` instead.

### Implementation for User Story 2

- [X] T014 [P] [US2] Write the Liquibase changeset adding
  `trial.last_seq BIGINT NOT NULL DEFAULT 0` and
  `trial_member.read_seq BIGINT NOT NULL DEFAULT 0` in
  `src/main/resources/db/changelog/003-unread-tracking/002-add-last-seq-and-read-seq.sql`,
  and add its `include` to `db.changelog-master.yaml`, citing
  data-model.md `Trial.lastSeq` and `TrialMember.readSeq`
- [X] T015 [P] [US2] Add the `lastSeq` field (`long`, citing data-model.md
  `Trial.lastSeq` — never decreases, updated only via
  `LastSeqUpdateListener`) to
  `src/main/java/com/pjh/confucius/trial/Trial.java` (depends on: T014)
- [X] T016 [P] [US2] Add the `readSeq` field (`long`, citing data-model.md
  `TrialMember.readSeq` — no DB-level `<= lastSeq` constraint, see
  data-model.md's Constraint note) to
  `src/main/java/com/pjh/confucius/member/TrialMember.java` (depends on:
  T014)
- [X] T017 [P] [US2] Add
  `@Modifying @Query("update Trial t set t.lastSeq = :seq where t.id = :trialId and t.lastSeq < :seq") int advanceLastSeqIfGreater(UUID trialId, long seq)`
  to
  `src/main/java/com/pjh/confucius/trial/TrialRepository.java` — the
  `AND lastSeq < :seq` guard makes this equivalent to
  `GREATEST(last_seq, :seq)` (research.md §4) while additionally
  reporting via its return value whether the update actually advanced
  anything (depends on: T015)
- [X] T018 [P] [US2] Add the same `advanceReadSeqIfGreater(UUID trialId, UUID memberId, long seq)`
  pattern (citing data-model.md `TrialMember.readSeq`) to
  `src/main/java/com/pjh/confucius/member/TrialMemberRepository.java`
  (depends on: T016)
- [X] T019 [P] [US2] Create `NonceEvictionRequested` in
  `src/main/java/com/pjh/confucius/message/NonceEvictionRequested.java`:
  `record NonceEvictionRequested(UUID trialId, UUID memberId, long upToSeq)`
- [X] T020 [US2] Create `NonceEvictionProcessor` in
  `src/main/java/com/pjh/confucius/message/NonceEvictionProcessor.java`
  implementing `Processor<UUID, String, Void, Void>` (no forwarding —
  this processor is terminal): deserializes `NonceEvictionRequested`
  from the record value, range-scans `nonceStore` bounded to just that
  `(trialId, memberId)` using
  `from = new NonceKey(trialId, memberId, "")` and
  `to = new NonceKey(trialId, new UUID(memberId.getMostSignificantBits(), memberId.getLeastSignificantBits() + 1), "")`
  (research.md §10 — exploits `NonceKey`'s fixed 32-byte
  trialId+memberId prefix, same technique `TranscriptKey.rangeStart`/
  `rangeEnd` already uses for `messageStore`), deletes every entry in
  that range whose stored seq value is `<= upToSeq` (depends on: T019)
- [X] T021 [US2] Modify
  `src/main/java/com/pjh/confucius/message/TranscriptTopology.java`:
  add a `nonce-eviction-requested` source (keyed by `trialId`, matching
  the other two topics' deserializers), add a `NonceEvictionProcessor`
  node, and connect it to the existing `nonceStore` via
  `connectProcessorAndStateStores` (sharing the store with
  `TranscriptProcessor` — research.md §10) (depends on: T020)
- [X] T022 [P] [US2] Add a third `NewTopic` bean (`nonce-eviction-requested`,
  6 partitions, matching the other two for co-partitioning — research.md
  §8) in
  `src/main/java/com/pjh/confucius/platform/kafka/KafkaStreamsConfig.java`
  (depends on: T001 — independent of T021, different file, no code
  dependency between a `@Bean` declaration and the topology wiring)
- [X] T023 [P] [US2] Create `NonceEvictionRequestProducer` in
  `src/main/java/com/pjh/confucius/message/NonceEvictionRequestProducer.java`:
  thin `KafkaTemplate` wrapper publishing a `NonceEvictionRequested`
  keyed by `trialId` to the new topic (depends on: T019, T022)
- [X] T024 [P] [US2] Create `ReadSeqKey` in
  `src/main/java/com/pjh/confucius/readstate/ReadSeqKey.java`:
  `record ReadSeqKey(UUID trialId, UUID memberId)`
- [X] T025 [US2] Create `ReadSeqCache` in
  `src/main/java/com/pjh/confucius/readstate/ReadSeqCache.java`:
  `ConcurrentHashMap<ReadSeqKey, Long>` with `recordRead(trialId, memberId, seq)`
  (keeps the max across repeated calls for the same key) and a way to
  snapshot entries for flushing (depends on: T024)
- [X] T026 [US2] Create `ReadAckController` in
  `src/main/java/com/pjh/confucius/readstate/ReadAckController.java`:
  `@MessageMapping("/trials/{trialId}/read")` STOMP handler taking
  `{memberId, seq}` (contracts/unread-tracking-api.md), calls
  `ReadSeqCache.recordRead(...)` — used identically whether the
  acknowledged entry was the member's own just-sent action or anyone
  else's, with no special-casing (research.md §7) (depends on: T025)
- [X] T027 [P] [US2] Create `SessionTrialMemberRegistry` in
  `src/main/java/com/pjh/confucius/readstate/SessionTrialMemberRegistry.java`:
  `@EventListener(SessionSubscribeEvent.class)` reads `trialId`/`memberId`
  from the STOMP `SUBSCRIBE` frame's native headers when a client
  subscribes to `/topic/trials/{trialId}`, records
  `sessionId -> ReadSeqKey` in a `ConcurrentHashMap`; exposes a lookup
  (and remove) method by session ID (research.md §11) (depends on: T024)
- [X] T028 [US2] Create `ReadSeqFlushScheduler` in
  `src/main/java/com/pjh/confucius/readstate/ReadSeqFlushScheduler.java`:
  `@Scheduled(fixedRate = 15000)` (research.md §5), iterates
  `ReadSeqCache`'s entries, calls
  `TrialMemberRepository.advanceReadSeqIfGreater` for each; whenever that
  reports an actual advance (not a no-op), also calls
  `NonceEvictionRequestProducer` with that `trialId`/`memberId`/`seq`
  (research.md §10) (depends on: T025, T018, T023)
- [X] T029 [US2] Create `TrialDisconnectListener` in
  `src/main/java/com/pjh/confucius/readstate/TrialDisconnectListener.java`:
  `@EventListener(SessionDisconnectEvent.class)` looks up the
  disconnecting session in `SessionTrialMemberRegistry`; if found,
  defensively flushes just that one `ReadSeqCache` entry via the same
  `advanceReadSeqIfGreater` + conditional `NonceEvictionRequestProducer`
  call as T028 — this flush is defensive, not a "session ended" signal
  (research.md §6, §11) (depends on: T027, T025, T018, T023)
- [X] T030 [US2] Create `LastSeqUpdateListener` in
  `src/main/java/com/pjh/confucius/readstate/LastSeqUpdateListener.java`:
  `@KafkaListener` on `transcript-entries-recorded`, deserializes the
  recorded entry, calls `TrialRepository.advanceLastSeqIfGreater` —
  does not touch `SimpMessagingTemplate` (that already happened inside
  `TranscriptProcessor`, per US1/T005 — research.md §4) (depends on:
  T017)
- [X] T031 [US2] Modify
  `src/main/java/com/pjh/confucius/trial/TrialController.java`'s
  `GET /api/trials/{trialId}` handler: require a `memberId` query
  parameter (contracts/unread-tracking-api.md), find that member's
  `readSeq` from the already-fetched member list (404 if no match),
  compute `unreadCount = Math.max(0, trial.getLastSeq() - member.getReadSeq())`
  (data-model.md's clamp-at-zero note) and include it in the response
  (depends on: T015, T016)

**Checkpoint**: User Stories 1 and 2 both work independently
(quickstart.md steps 3-7).

---

## Phase 4: Polish & Cross-Cutting Concerns

- [X] T032 [P] Run the full quickstart.md validation scenario end-to-end
  against a locally running instance, confirming all 7 steps behave as
  documented

  **Run log**: against real docker-compose (Postgres+Kafka+Connect,
  connector RUNNING) + `./gradlew bootRun`, driven by a throwaway
  STOMP-over-WebSocket client (Node's built-in `WebSocket`, no deps) for
  the real-time push/read-ack steps, plus `psql` and
  `kafka-console-producer.sh` for the storage/nonce checks:

  1. Two members joined a real trial; both received `MEMBER_JOINED` over
     `/topic/trials/{trialId}` in real time; `psql \dt` confirmed
     `system_message` doesn't exist (only `outbox_event`, `trial`,
     `trial_member`, `statement` remain).
  2. Restarted the `bootRun` process (`kill` + relaunch); re-`GET` showed
     identical `status`/`members`/`unreadCount` — Postgres `last_seq`/
     `read_seq` and the Kafka Streams changelog-backed `messageStore`
     both survived.
  3. Member A readied (seq 1-3); B (never acknowledged) showed
     `unreadCount: 3`.
  4. B sent `/app/trials/{trialId}/read` up to seq 3, disconnected to
     force an immediate flush; re-`GET` showed `unreadCount: 0`.
  5. A acknowledged its own echoed-back pushes the same way (no special
     case) and disconnected; `unreadCount` stayed `0` throughout.
  6. B readied too (seq 4-5, unacknowledged) → `unreadCount: 2`;
     disconnecting and reconnecting B's WebSocket with no ack sent left
     it at `2` on both reads.
  7. Produced a `ChatMessageRequested` with nonce `n-test-3` directly to
     `transcript-entries-requested` (seq 9); acknowledged up to seq 9 and
     waited for the 15s scheduled flush; resent the identical nonce —
     got a brand-new seq (10), proving the nonce was evicted rather than
     replayed as a dedup hit.

  All 7 steps behaved exactly as documented.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies.
- **User Story 1 (Phase 2)**: Depends on Setup only.
- **User Story 2 (Phase 3)**: Depends on Setup + User Story 1 (needs a
  working produce→store→push pipeline to have anything to track; also
  reuses the partition-count decision from T001 for its own new topic).
- **Polish (Phase 4)**: Depends on both user stories.

Unlike a fully parallel-team feature, US2 genuinely cannot start before
US1 is functional — spec.md itself states US1 is the foundation US2
builds on, despite both being P1.

### Parallel Opportunities

- Within Setup: T001, T002 touch the same file but different bean
  methods — safe to do together, not marked [P] since they're both tiny
  and sequential edits to one file is simplest.
- Within US1: T003 (test) can be written in parallel with T004
  (producer) since they depend on different prior tasks.
- Within US2: T014/T015/T016 (schema + two entity fields) are
  independent; T017/T018 (the two repository methods) are independent
  once their respective entities exist; T019 (record), T024 (record),
  T027 (registry) have no blocking dependencies on each other.

---

## Implementation Strategy

### MVP Scope

User Story 1 alone is a coherent MVP — it completes 002's deferred
cutover and is independently valuable (one consistent storage substrate
for a trial's transcript) even before unread tracking exists.

### Incremental Delivery

1. Setup → shared Kafka infra ready.
2. US1 → SystemMessage cutover testable on its own (quickstart.md steps 1-2).
3. US2 → unread tracking + nonce cleanup testable (quickstart.md steps 3-7).
4. Polish → full quickstart.md run-through.
