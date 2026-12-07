---

description: "Task list for Trial Message Store implementation"
---

# Tasks: Trial Message Store

**Input**: Design documents from `/specs/002-trial-message-store/`

**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/message-store-api.md, quickstart.md

**Tests**: Included — spec.md's FR-008/SC-004 explicitly require an automated deterministic test, and the Clarifications/research.md §7 testing strategy (TopologyTestDriver + Testcontainers-Kafka) is load-bearing for this feature's correctness story, not optional polish.

**Organization**: Tasks are grouped by user story (spec.md priorities) so each can be implemented and tested independently.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no unmet dependency)
- **[Story]**: Which user story this task belongs to (US1–US3)
- All paths are under the existing single Gradle project, package
  `com.pjh.confucius` (plan.md Project Structure). This feature has no
  REST/WebSocket surface of its own — see contracts/message-store-api.md.

---

## Phase 1: Setup

**Purpose**: Dependencies and package skeleton — no topology yet.

- [X] T001 Add `org.apache.kafka:kafka-streams` and `org.springframework.kafka:spring-kafka`
  to `build.gradle`; add `org.springframework.kafka:spring-kafka-test` and
  `org.apache.kafka:kafka-streams-test-utils` (for `TopologyTestDriver`) as
  test dependencies (plan.md Technical Context)
- [X] T002 Add `spring.kafka.bootstrap-servers` and the Streams
  `application.id` to `src/main/resources/application.yaml` (plan.md
  Technical Context; spec.md Clarifications — Kafka via Docker is a
  required local dependency, no embedded substitute)
- [X] T003 [P] Create the package skeleton under
  `src/main/java/com/pjh/confucius/`: `message/`, `platform/kafka/`
  (plan.md Project Structure)

**Checkpoint**: Project compiles with Kafka Streams dependencies present, no topology yet.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: The key/value types, config, and topology skeleton every user story needs. No story work starts before this is done.

- [X] T004 [P] Create `TranscriptKey` in
  `src/main/java/com/pjh/confucius/message/TranscriptKey.java`: fixed-width
  binary composite key, citing data-model.md `TranscriptKey.trialId`
  (first 16 bytes, raw UUID) and `TranscriptKey.seq` (next 8 bytes,
  big-endian `long` — research.md §2's ordering rationale)
- [X] T005 [P] Create the sealed `TranscriptEntry` interface and its two
  records, `SystemMessageEntry` and `ChatMessageEntry`, in
  `src/main/java/com/pjh/confucius/message/` (`TranscriptEntry.java`,
  `SystemMessageEntry.java`, `ChatMessageEntry.java`), citing data-model.md
  `TranscriptEntry` (`sealed ... permits SystemMessageEntry, ChatMessageEntry`),
  `SystemMessageEntry.type`/`.payload` (same shape as 001-trial-lifecycle's
  `SystemMessage.type`/`.payload`), and `ChatMessageEntry.memberId`/`.content`
- [X] T006 [P] Create `NonceKey` in
  `src/main/java/com/pjh/confucius/message/NonceKey.java`, citing
  data-model.md `NonceKey.memberId` ("scopes the nonce to one member —
  two different members in the same trial may independently reuse the
  same nonce value without collision") and the nonceStore value
  constraint (at most one `seq` per `NonceKey`, assigned exactly once)
- [X] T007 [P] Create `SystemMessageRequested` and `ChatMessageRequested`
  input-topic record types in
  `src/main/java/com/pjh/confucius/message/` (one file each), citing
  data-model.md's "Input topic record" section — `ChatMessageRequested.nonce`
  ("client-generated, unique per send attempt from that member") and the
  note that `SystemMessageRequested` carries no nonce (server-generated,
  not subject to client resend — research.md §9)
- [X] T008 [P] Configure `KafkaStreamsConfig` in
  `src/main/java/com/pjh/confucius/platform/kafka/KafkaStreamsConfig.java`:
  `application.id`, bootstrap servers, `StreamsBuilder`/`Topology`
  registration and lifecycle — infrastructure only, lives in `platform/`,
  never business logic (plan.md Project Structure, research.md §6 of
  001-trial-lifecycle)
- [X] T009 Create `SeqCache` in
  `src/main/java/com/pjh/confucius/message/SeqCache.java`, citing
  data-model.md `SeqCache` ("not durable, not changelog-backed, never
  needs to be"): a plain `HashMap<UUID, Long>` (not `ConcurrentHashMap` —
  research.md §3) mapping `trialId -> currentMaxSeq`, populated lazily via
  a `seekForPrev`-style range query against `messageStore` using
  `TranscriptKey` on a miss (depends on: T004)
- [X] T010 Create `TranscriptTopology` in
  `src/main/java/com/pjh/confucius/message/TranscriptTopology.java`:
  registers `messageStore` (`TranscriptKey` → `TranscriptEntry`) and
  `nonceStore` (`NonceKey` → `seq`) as persistent, changelog-backed
  `KeyValueStore`s, wires the input topic
  (`transcript-entries-requested`, keyed by `trialId` — contracts/message-store-api.md)
  into a `Processor` node (logic added in later phases), and registers the
  forward/output topic (`transcript-entries-recorded`) (depends on: T004, T005, T006, T007, T008)

**Checkpoint**: Topology skeleton registers both stores and wires the input/output topics; no processor logic yet, compiles and starts.

---

## Phase 3: User Story 1 - Durable, ordered event storage without a database round-trip (Priority: P1) 🎯 MVP

**Goal**: Both system-message and chat-message requests are durably
recorded in exact per-trial creation order and retrievable without a
Postgres round-trip.

**Independent Test**: Produce several interleaved system-message and
chat-message requests for the same trial in quick succession from both
members; confirm retrieved order matches send order, nothing is missing,
and no write to the relational database occurs on that path (spec.md
US1).

### Implementation for User Story 1

- [X] T011 [US1] Implement `TranscriptProcessor.process()`'s
  `SystemMessageRequested` path in
  `src/main/java/com/pjh/confucius/message/TranscriptProcessor.java`:
  assign the next seq via `SeqCache`, write a `SystemMessageEntry` to
  `messageStore` keyed by `TranscriptKey`, forward it downstream
  (data-model.md "Downstream forward record"; depends on: T009, T010)
- [X] T012 [US1] Extend `TranscriptProcessor` with the fresh-send path for
  `ChatMessageRequested` (no dedup check yet — that's US3): assign the
  next seq, write a `ChatMessageEntry` to `messageStore`, forward it
  (same file; depends on: T011)
- [X] T013 [US1] Wire `TranscriptProcessor` into `TranscriptTopology` via
  `Topology.addProcessor()` + `.connectProcessorAndStateStores()` for both
  `messageStore` and `nonceStore`, in
  `src/main/java/com/pjh/confucius/message/TranscriptTopology.java`
  (depends on: T012)
- [X] T014 [P] [US1] Implement `TranscriptReader.readHistory(trialId)` in
  `src/main/java/com/pjh/confucius/message/TranscriptReader.java`: an
  ordered, ascending-`seq` range scan over `messageStore` via
  `TranscriptKey` (contracts/message-store-api.md "Read"; FR-003 — no
  network round-trip to the relational datastore) (depends on: T004, T010)
- [X] T015 [US1] Testcontainers-Kafka integration test for US1's ordering
  and interleaving behavior (spec.md US1 Acceptance Scenarios 1–2) in
  `src/test/java/com/pjh/confucius/message/TranscriptTopologyIT.java`
  (depends on: T013, T014)

**Checkpoint**: User Story 1 is independently functional and testable (quickstart.md primary validation, ordering scenarios).

---

## Phase 4: User Story 2 - History survives a server restart (Priority: P2)

**Goal**: A trial's recorded history survives a server process restart,
and a read attempted while the local store is still restoring fails
clearly with a retryable error instead of blocking or returning partial
data.

**Independent Test**: Record a trial's history, restart the server
process, request the full history again and confirm it's identical; and
confirm a read attempted during restoration fails with a retryable error
(spec.md US2).

### Implementation for User Story 2

- [X] T016 [P] [US2] Create `StoreRestoringException` (a dedicated,
  retryable exception type) in
  `src/main/java/com/pjh/confucius/message/StoreRestoringException.java`
  (contracts/message-store-api.md "Read")
- [X] T017 [US2] Extend `TranscriptReader.readHistory()` to check the
  local `KafkaStreams` instance's state before querying `messageStore`;
  throw `StoreRestoringException` immediately if it is not `RUNNING`,
  rather than blocking or returning partial data (research.md §8; FR-004;
  spec.md US2 Acceptance Scenario 2) (depends on: T014, T016)
- [X] T018 [US2] Testcontainers-Kafka integration test: record history,
  restart the Kafka Streams app, confirm `readHistory()` returns
  identical, correctly-ordered history afterward (SC-003), and confirm a
  read attempted mid-restoration throws `StoreRestoringException` in
  `src/test/java/com/pjh/confucius/message/TranscriptRestartIT.java`
  (depends on: T017)

**Checkpoint**: User Stories 1 and 2 both work independently (quickstart.md restart-survival scenarios).

---

## Phase 5: User Story 3 - Safe client resend via nonce (Priority: P2)

**Goal**: A chat message resent with the same nonce after a delivery
failure is never stored twice, and the data self-heals if an earlier
attempt left the nonce recorded but the message missing.

**Independent Test**: Send a chat message with a nonce, simulate no
delivery confirmation, resend the identical content with the same nonce,
and confirm only one message is ever recorded for that trial (spec.md
US3).

### Implementation for User Story 3

- [X] T019 [US3] Implement the three-way nonce branch in
  `TranscriptProcessor`'s `ChatMessageRequested` handling in
  `src/main/java/com/pjh/confucius/message/TranscriptProcessor.java`:
  (1) nonce absent → fresh write (T012's path) plus a `nonceStore.put()`
  of the `NonceKey` → assigned seq; (2) nonce present and `messageStore`
  has an entry at that seq → pure delivery retry, forward the existing
  entry, write nothing; (3) nonce present but `messageStore` has no entry
  at that seq → repair by writing the `ChatMessageEntry` at that
  already-assigned seq, then forward (research.md §4; FR-007; FR-008;
  spec.md Edge Cases) (depends on: T012, T006)
- [X] T020 [US3] In the same file, ensure no exception from a
  `messageStore`/`nonceStore` write is caught and swallowed: any failure
  notification (e.g. telling the sender their send failed) happens in a
  `catch` block that re-throws the original exception afterward,
  preserving Kafka Streams' default `LogAndFailProcessingExceptionHandler`
  behavior (research.md §6; FR-008) (depends on: T019)
- [X] T021 [P] [US3] FR-008's required deterministic repair test using
  `TopologyTestDriver` (no broker needed): pre-seed `nonceStore` with a
  `NonceKey` → `seq` mapping and leave `messageStore` empty at that
  `TranscriptKey`, drive a resend through the topology, assert the repair
  write happens and exactly one `ChatMessageEntry` exists at that seq
  afterward (FR-008; SC-004) in
  `src/test/java/com/pjh/confucius/message/TranscriptProcessorTest.java`
  (depends on: T019)
- [X] T022 [P] [US3] In the same test file, cover US3's Acceptance
  Scenarios 1–2 via `TopologyTestDriver`: a fresh chat-message-request
  assigns a seq and marks the nonce seen; a resend with an already-seen,
  already-stored nonce re-forwards the existing entry and writes nothing
  new (depends on: T019)

**Checkpoint**: User Stories 1–3 all work independently (quickstart.md full test-suite run).

---

## Phase 6: Polish & Cross-Cutting Concerns

- [X] T023 [P] Run the full quickstart.md validation (automated test
  suite, then the manual Kafka CLI walkthrough) end-to-end against a
  locally running instance with real Docker Kafka, confirming all
  documented scenarios behave as expected

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies.
- **Foundational (Phase 2)**: Depends on Setup — blocks all user stories.
- **User Story 1 (Phase 3)**: Depends on Foundational only.
- **User Story 2 (Phase 4)**: Depends on Foundational + US1 (reuses
  `TranscriptReader`, extends it rather than replacing it).
- **User Story 3 (Phase 5)**: Depends on Foundational + US1 (reuses and
  extends `TranscriptProcessor`'s chat-message path from T012).
- **Polish (Phase 6)**: Depends on all three user stories.

Unlike independently-orderable stories, US2 and US3 both build directly
on US1's `TranscriptProcessor`/`TranscriptReader` groundwork, so
implementing US1 first is the natural path — US2 and US3 can then proceed
in either order relative to each other (both P2, both independent of one
another).

### Parallel Opportunities

- Within Foundational: T004, T005, T006, T007, T008 (five independent
  files) can run in parallel; T009 and T010 are sequential after them.
- Within US1: T014 can run in parallel with T011–T013 once T004/T010
  exist (different file, no shared mutable state).
- Within US2: T016 can run in parallel with anything in US1.
- Within US3: T021 and T022 (both in the same test file, but logically
  independent test cases) can be written in parallel and merged.

---

## Implementation Strategy

### MVP Scope

User Story 1 (P1) alone is the MVP — durable, ordered storage without a
Postgres round-trip, independently testable and the entire reason this
feature exists (spec.md). User Stories 2 and 3 (both P2) are the two
hardening increments after the MVP: restart-survival and resend-safety.

### Incremental Delivery

1. Setup + Foundational → topology skeleton ready.
2. US1 → durable, ordered storage testable on its own (MVP complete).
3. US2 → restart-survival and restoration-read-failure testable.
4. US3 → nonce dedup and self-healing repair testable (FR-008's
   deterministic test is part of this phase).
5. Polish → full quickstart.md run-through.
