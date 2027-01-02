---

description: "Task list for Chat Package Flattening implementation"
---

# Tasks: Chat Package Flattening (transcript/ + readstate/ + nonce/ → mechanism-grouped top-level folders)

**Input**: Design documents from `/specs/007-chat-messaging-restructure/`

**Prerequisites**: plan.md, spec.md, research.md, data-model.md, quickstart.md

**Tests**: Not included as new tasks — no new user-facing behavior is introduced
(spec.md FR-006), so the existing automated suite is relocated/updated in place
(import paths, package declarations, and nested-class-reference updates only,
zero assertion changes) and re-run, rather than new tests being authored from
scratch (see Polish phase).

**Organization**: Tasks are grouped by user story. Several tasks are already
marked `[X]` done — the project owner had already moved a first batch of files
directly (prior to this tasks.md being generated), landed in commit
`135a11c` on this branch. User Story 1 and User Story 2 both touch
`chat/readstate/`'s remaining files and must be coordinated (see per-task
dependency notes) — both are P1 and have no ordering preference from spec.md
itself, but a few individual tasks within them depend on each other at the
file level. User Story 3 depends on User Story 1's `streams/processor/dto/`
folder and User Story 2's `websocket/controller/` location already existing.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no unmet dependency)
- **[Story]**: Which user story this task belongs to (US1, US2, US3)
- All paths are under the existing single Gradle project, package
  `com.pjh.confucius` (plan.md Project Structure)

---

## Phase 1: Setup

Not applicable — this refactor introduces no new dependency, build config, or
environment setup (plan.md Technical Context). No tasks in this phase.

## Phase 2: Foundational (Blocking Prerequisites)

Not applicable — no task blocks all user stories; file-level dependencies
within/between User Story 1 and User Story 2 are captured on the individual
tasks below instead of a separate blocking phase.

---

## Phase 3: User Story 1 - Kafka mechanism classes are grouped by what they are (Priority: P1)

**Goal**: Every processor, producer, consumer, and Kafka/topic config class
lives under `chat/messaging/kafka/` in the subfolder matching its actual
mechanism; the one genuine `@KafkaListener` is separated from unrelated Spring
`@EventListener` classes.

**Independent Test**: List `chat/messaging/kafka/`'s contents; every
processor/producer/consumer/config class is present at its mechanism-named
subfolder (spec.md US1 Acceptance Scenarios 1-3).

### Implementation for User Story 1

- [X] T001 [P] [US1] `ChatKafkaConfig` moved to `chat/messaging/kafka/config/ChatKafkaConfig.java` (done in commit `135a11c`)
- [X] T002 [P] [US1] `TranscriptTopology` moved to `chat/messaging/kafka/streams/config/TranscriptTopology.java` (done in commit `135a11c`)
- [X] T003 [P] [US1] `TranscriptProcessor`, `NonceEvictionProcessor`, `OutboxRelayProcessor`, `SeqCache` moved to `chat/messaging/kafka/streams/processor/` (done in commit `135a11c`)
- [X] T004 [P] [US1] `NonceEvictionRequestProducer` moved to `chat/messaging/kafka/producer/NonceEvictionRequestProducer.java` (done in commit `135a11c`)
- [X] T005 [US1] Move `LastSeqUpdateListener` from `chat/readstate/listener/LastSeqUpdateListener.java` to `chat/messaging/kafka/consumer/LastSeqUpdateListener.java`; update its package declaration to `com.pjh.confucius.chat.messaging.kafka.consumer` (data-model.md "chat/messaging/kafka/consumer/")
- [X] T006 [US1] Move `SessionTrialMemberRegistry` and `TrialDisconnectListener` from `chat/readstate/listener/` to `chat/event/`; update both package declarations to `com.pjh.confucius.chat.event`. `TrialDisconnectListener`'s imports of `ReadSeqCache`/`ReadSeqFlushScheduler` must point at their **US2 T010 final location** (`com.pjh.confucius.chat.service`) — do this task after T010, or update both files together in the same edit pass
- [X] T007 [US1] Delete the now-empty `chat/readstate/listener/` directory once T005/T006 are complete

**Checkpoint**: `chat/messaging/kafka/consumer/` contains only `LastSeqUpdateListener`; `chat/event/` contains `SessionTrialMemberRegistry` and `TrialDisconnectListener` with zero Kafka imports; `chat/readstate/listener/` no longer exists.

---

## Phase 4: User Story 2 - chat/ is flattened, no transcript/readstate/nonce sub-domain (Priority: P1)

**Goal**: Exactly one `chat/model/` and one `chat/service/`; no directory
named `transcript`, `readstate`, or `nonce` remains anywhere under `chat/`.

**Independent Test**: Search for directories named `transcript`, `readstate`,
or `nonce` under `chat/`; none exist (spec.md US2 Acceptance Scenarios 1-3).

### Implementation for User Story 2

- [X] T008 [P] [US2] `TranscriptEntry`, `TranscriptKey`, `ChatMessageEntry`, `SystemMessageEntry`, `SystemMessageType`, `NonceKey` moved to `chat/model/` (done in commit `135a11c`)
- [X] T009 [P] [US2] `SystemMessageService`, `TranscriptReader` moved to `chat/service/`; `StoreRestoringException` moved to `chat/service/exception/` (done in commit `135a11c`)
- [X] T0010-pre [US2] `trial/service/trial/TrialService.java` and `trial/service/statement/StatementService.java` already import `chat.service.SystemMessageService`/`chat.model.SystemMessageType` (spec.md FR-009 — verified already done, no action needed)
- [X] T010 [US2] Move `ReadSeqCache` and `ReadSeqFlushScheduler` from `chat/readstate/` to `chat/service/`; update both package declarations to `com.pjh.confucius.chat.service`. `ReadSeqFlushScheduler`'s import of `ReadSeqKey` must point at its **T011 final location** (`com.pjh.confucius.chat.model.ReadSeqKey`) — do this together with T011
- [X] T011 [US2] Move `ReadSeqKey` from `chat/readstate/model/ReadSeqKey.java` to `chat/model/ReadSeqKey.java`; update its package declaration to `com.pjh.confucius.chat.model`; update every importer (`ReadSeqCache`, `ReadSeqFlushScheduler`, `SessionTrialMemberRegistry`, `TrialDisconnectListener`) to the new path
- [X] T012 [US2] Move `ReadAckController` from `chat/readstate/ReadAckController.java` to `chat/websocket/controller/ReadAckController.java`; update its package declaration to `com.pjh.confucius.chat.websocket.controller`; update its import of `ReadSeqCache` to `com.pjh.confucius.chat.service.ReadSeqCache` (its nested `ReadAckRequest` record extraction is tracked separately in US3 T016)
- [X] T013 [US2] Delete the now-empty `chat/readstate/` and `chat/readstate/model/` directories once T010-T012 are complete
- [X] T014 [US2] Update `src/test/java/com/pjh/confucius/chat/UnreadTrackingIT.java`'s imports: `com.pjh.confucius.chat.readstate.ReadSeqCache`/`ReadSeqFlushScheduler` → `com.pjh.confucius.chat.service.*`

**Checkpoint**: `chat/model/` and `chat/service/` each contain every record/service class listed in data-model.md; `find src/main/java/com/pjh/confucius/chat -type d -iname transcript -o -type d -iname readstate -o -type d -iname nonce` prints nothing.

---

## Phase 5: User Story 3 - Wire-contract records extracted from nested position into scoped dto/ folders (Priority: P2)

**Goal**: `ChatMessageRequested`, `SystemMessageRequested`,
`NonceEvictionRequested`, `SystemMessagePush`, `ChatMessagePush` are all
standalone top-level classes in `chat/messaging/kafka/streams/processor/dto/`;
`ReadAckRequest` is a standalone top-level class in
`chat/websocket/controller/dto/`. No class nests a wire-contract record.

**Independent Test**: Grep for a `record` declaration nested inside another
class anywhere under `chat/`; none found (spec.md US3 Acceptance Scenarios
1-3).

**Depends on**: US1 (T001-T003, for `streams/processor/`'s final location)
and US2 (T012, for `ReadAckController`'s final location) being complete.

### Implementation for User Story 3

- [X] T015 [P] [US3] Move `ChatMessageRequested`, `SystemMessageRequested`, `NonceEvictionRequested` from `chat/dto/` to `chat/messaging/kafka/streams/processor/dto/`; update their package declaration to `com.pjh.confucius.chat.messaging.kafka.streams.processor.dto`; update every importer: `TranscriptProcessor`, `SystemMessageService`, `NonceEvictionProcessor`, `NonceEvictionRequestProducer`, and tests `UnreadTrackingIT`, `NonceEvictionProcessorTest`, `TranscriptProcessorTest`, `TranscriptProcessorPushIT`; delete the now-empty `chat/dto/` directory
- [X] T016 [US3] In `chat/messaging/kafka/streams/processor/TranscriptProcessor.java`: extract the nested `SystemMessagePush` and `ChatMessagePush` records into standalone top-level files `chat/messaging/kafka/streams/processor/dto/SystemMessagePush.java` and `.../dto/ChatMessagePush.java` (same fields, unchanged); replace the two nested `record` declarations with imports of the new types; update `src/test/java/com/pjh/confucius/chat/transcript/topology/TranscriptProcessorPushIT.java`'s `TranscriptProcessor.SystemMessagePush`/`TranscriptProcessor.ChatMessagePush` qualified references to direct imports of the extracted types
- [X] T017 [US3] In `chat/websocket/controller/ReadAckController.java`: extract the nested `ReadAckRequest` record into a standalone top-level file `chat/websocket/controller/dto/ReadAckRequest.java` (same single `seq` field, unchanged); replace the nested `record` declaration with an import of the new type

**Checkpoint**: `grep -rn "^\s\+\(public \)\?record " src/main/java/com/pjh/confucius/chat` prints nothing; both scoped `dto/` folders contain exactly the classes listed in data-model.md.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Relocate remaining test files to mirror the final main-source
layout, then validate the whole refactor compiles and passes with zero
assertion changes.

- [X] T018 [P] Relocate `src/test/java/com/pjh/confucius/chat/transcript/topology/{MessageStoreBenchmarkIT,OutboxRelayProcessorTest,TranscriptProcessorPushIT,TranscriptProcessorTest,TranscriptRestartIT,TranscriptTopologyIT}.java` to `src/test/java/com/pjh/confucius/chat/messaging/kafka/streams/processor/`; update each file's package declaration and any import of a class moved in US1/US2/US3
- [X] T019 [P] Relocate `src/test/java/com/pjh/confucius/chat/nonce/NonceEvictionProcessorTest.java` to `src/test/java/com/pjh/confucius/chat/messaging/kafka/streams/processor/NonceEvictionProcessorTest.java`; update its package declaration and imports
- [X] T020 Delete the now-empty `src/test/java/com/pjh/confucius/chat/transcript/` and `src/test/java/com/pjh/confucius/chat/nonce/` directories once T018-T019 are complete
- [X] T021 Run `./gradlew compileJava compileTestJava` and resolve any remaining import error surfaced by the moves above (quickstart.md Setup)
- [X] T022 Run quickstart.md's 8 validation scenarios (directory/grep checks for SC-001 through SC-003, SC-005, SC-006) and confirm each passes
- [X] T023 Run `./gradlew test --tests "com.pjh.confucius.chat.*" --tests "com.pjh.confucius.trial.*"` (quickstart.md step 8 / spec.md SC-004) and confirm all green with zero assertion changes

### Post-implementation review findings (spec.md FR-010, FR-011)

- [X] T024 Rename `chat/event/SessionTrialMemberRegistry.java` to `chat/event/SessionSubscriptionListener.java` (class + file); update `TrialDisconnectListener`'s reference (spec.md FR-010)
- [X] T025 Change `ReadSeqCache.recordRead`/`.get` to take a `ReadSeqKey` parameter instead of two raw `UUID`s; update the three call sites (`ReadAckController`, `TrialDisconnectListener`, `UnreadTrackingIT`) accordingly (spec.md FR-011)
- [X] T026 Re-run `./gradlew compileJava compileTestJava` and the full `chat.*`+`trial.*` test suite to confirm T024-T025 introduced no behavior change

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)** / **Foundational (Phase 2)**: Not applicable, no tasks.
- **User Story 1 (Phase 3)** and **User Story 2 (Phase 4)**: Both P1, no
  ordering preference between the two stories themselves, but T006 (US1)
  depends on T010 (US2) at the file-content level — do T010 before or
  together with T006.
- **User Story 3 (Phase 5)**: Depends on Phase 3 (T001-T003) and Phase 4
  (T012) being complete — needs `streams/processor/`'s and
  `ReadAckController`'s final locations to exist first.
- **Polish (Phase 6)**: Depends on all of Phases 3-5 being complete.

### Parallel Opportunities

- T001-T004 (already done) were independent file moves.
- T008-T009 (already done) were independent file moves.
- T015 can run in parallel with T016/T017 (different files), but all three
  must wait for their respective Phase 3/4 prerequisites above.
- T018 and T019 can run in parallel (different test files).

---

## Implementation Strategy

### Remaining work only (most of US1/US2's pure-move tasks are already done)

1. Finish User Story 1: T005-T007 (Kafka consumer + event listener moves).
2. Finish User Story 2: T010-T014 (service/model flattening, controller
   move, test import fix) — coordinate T006/T010 as noted above.
3. User Story 3: T015-T017 (dto consolidation + record extraction) — only
   after Phases 3-4 are fully done.
4. Polish: T018-T023 (test relocation, compile, quickstart validation, full
   regression).
5. **STOP and VALIDATE**: all of quickstart.md's scenarios pass and the full
   `chat/`+`trial/` test suite is green before considering this feature done.
