---

description: "Task list for Chat Feature Structure Refactor implementation"
---

# Tasks: Chat Feature Structure Refactor (message/ + systemmessage/ + readstate/ → chat/)

**Input**: Design documents from `/specs/006-message-structure-refactor/`

**Prerequisites**: plan.md, spec.md, research.md, data-model.md, quickstart.md

**Tests**: Not included as new tasks — no new user-facing behavior is
introduced (spec.md FR-003), so the existing automated suite is updated in
place (import paths and package declarations only, zero assertion
changes) and re-run, rather than new tests being authored from scratch
(see Polish phase).

**Organization**: Tasks are grouped by user story. User Story 1 (the
merge + pipeline-role reorganization) runs first since User Story 2
(Lombok) and User Story 4 (Kafka config relocation) both edit files at
their *final* `chat/...` locations — redoing that edit after a later move
would be wasted work. User Story 3 (WebSocket classes → `auth/`) touches
an entirely disjoint file set and can run in parallel with User Story 1.
This is an implementation-sequencing choice, not a reprioritization —
spec.md's priorities (P1 > P2) still reflect each story's independent
value.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no unmet dependency)
- **[Story]**: Which user story this task belongs to (US1, US2, US3, US4)
- All paths are under the existing single Gradle project, package
  `com.pjh.confucius` (plan.md Project Structure)

---

## Phase 1: Setup

Not applicable — this refactor introduces no new dependency, build
config, or environment setup (plan.md Technical Context: Lombok is
already a project dependency). No tasks in this phase.

## Phase 2: Foundational (Blocking Prerequisites)

Not applicable — User Story 1 and User Story 3 touch disjoint files with
no shared blocking prerequisite; User Story 2 and User Story 4 each
depend specifically on User Story 1 (see Organization above), captured
as phase-ordering below, not a separate foundational task. No tasks in
this phase.

---

## Phase 3: User Story 1 - message/, systemmessage/, and readstate/ merge into chat/, organized by pipeline role (Priority: P1)

**Goal**: Every class from `message/`, `systemmessage/`, and `readstate/`
lives under `chat/transcript/`, `chat/nonce/`, or `chat/readstate/`; the
three original packages no longer exist.

**Independent Test**: List top-level packages before and after; confirm
`message/`, `systemmessage/`, `readstate/` are gone and every class that
was in them now lives under `chat/` in a subfolder reflecting its
pipeline role (spec.md US1 Acceptance Scenarios).

### Implementation for User Story 1

- [X] T001 [P] [US1] Move `TranscriptTopology.java`, `TranscriptProcessor.java`,
  `OutboxRelayProcessor.java` from
  `src/main/java/com/pjh/confucius/message/` to
  `src/main/java/com/pjh/confucius/chat/transcript/`, updating each file's
  package declaration to `com.pjh.confucius.chat.transcript`. Do not add
  Lombok or the new `@Bean` method yet (US2/US4 handle those).
- [X] T002 [P] [US1] Move `TranscriptKey.java`, `TranscriptEntry.java`,
  `ChatMessageEntry.java`, `SystemMessageEntry.java`,
  `ChatMessageRequested.java`, `SystemMessageRequested.java` from
  `src/main/java/com/pjh/confucius/message/` to
  `src/main/java/com/pjh/confucius/chat/transcript/`, updating package
  declarations
- [X] T003 [P] [US1] Move `SeqCache.java` and `StoreRestoringException.java`
  from `src/main/java/com/pjh/confucius/message/` to
  `src/main/java/com/pjh/confucius/chat/transcript/`, updating package
  declarations
- [X] T004 [P] [US1] Move `TranscriptReader.java` from
  `src/main/java/com/pjh/confucius/message/` to
  `src/main/java/com/pjh/confucius/chat/transcript/`, updating its package
  declaration
- [X] T005 [P] [US1] Move `SystemMessageService.java` and
  `SystemMessageType.java` from
  `src/main/java/com/pjh/confucius/systemmessage/` to
  `src/main/java/com/pjh/confucius/chat/transcript/`, updating package
  declarations (research.md §1)
- [X] T006 [P] [US1] Move `NonceEvictionProcessor.java`,
  `NonceEvictionRequestProducer.java`, `NonceEvictionRequested.java`,
  `NonceKey.java` from `src/main/java/com/pjh/confucius/message/` to
  `src/main/java/com/pjh/confucius/chat/nonce/`, updating package
  declarations
- [X] T007 [P] [US1] Move `ReadSeqCache.java`, `ReadSeqFlushScheduler.java`,
  `ReadSeqKey.java`, `LastSeqUpdateListener.java`,
  `SessionTrialMemberRegistry.java`, `TrialDisconnectListener.java`,
  `ReadAckController.java` from `src/main/java/com/pjh/confucius/readstate/`
  to `src/main/java/com/pjh/confucius/chat/readstate/`, updating package
  declarations
- [X] T008 [US1] Update every remaining import of the old
  `com.pjh.confucius.message.*`, `com.pjh.confucius.systemmessage.*`, or
  `com.pjh.confucius.readstate.*` paths to their new `com.pjh.confucius.chat.*`
  equivalents — at minimum
  `src/main/java/com/pjh/confucius/trial/service/statement/StatementService.java`,
  `src/main/java/com/pjh/confucius/trial/service/trial/TrialService.java`,
  `src/main/java/com/pjh/confucius/platform/kafka/KafkaStreamsConfig.java`
  (depends on: T001–T007)
- [X] T009 [US1] Move
  `src/test/java/com/pjh/confucius/message/{MessageStoreBenchmarkIT,OutboxRelayProcessorTest,TranscriptProcessorPushIT,TranscriptProcessorTest,TranscriptRestartIT,TranscriptTopologyIT}.java`
  to `src/test/java/com/pjh/confucius/chat/transcript/`;
  `src/test/java/com/pjh/confucius/message/NonceEvictionProcessorTest.java`
  to `src/test/java/com/pjh/confucius/chat/nonce/`; and
  `src/test/java/com/pjh/confucius/message/UnreadTrackingIT.java` to
  `src/test/java/com/pjh/confucius/chat/UnreadTrackingIT.java` (kept at the
  `chat/` root per plan.md — it exercises `transcript/`, `nonce/`, and
  `readstate/` together). Update every moved file's package declaration
  and any import referencing the old `message/`/`systemmessage/`/
  `readstate/` paths (depends on: T001–T008)
- [X] T010 [US1] Delete the now-empty
  `src/main/java/com/pjh/confucius/message/`,
  `src/main/java/com/pjh/confucius/systemmessage/`, and
  `src/main/java/com/pjh/confucius/readstate/` directories, and the
  now-empty `src/test/java/com/pjh/confucius/message/` directory (depends
  on: T001–T009)

**Checkpoint**: `./gradlew compileJava compileTestJava` succeeds;
quickstart.md step 1 verified.

---

## Phase 4: User Story 2 - Every chat/ class uses Lombok constructor injection (Priority: P2)

**Goal**: None of the ten classes with hand-written DI constructors still
has one.

**Independent Test**: Diff each of the ten classes' constructors before
and after; confirm each is now `@RequiredArgsConstructor`-generated with
no change to which dependencies are injected (spec.md US2 Acceptance
Scenarios).

**Note**: Depends on Phase 3 (User Story 1) — these edits target the
classes' final `chat/...` locations.

### Implementation for User Story 2

- [X] T011 [P] [US2] Replace the hand-written constructors in
  `src/main/java/com/pjh/confucius/chat/transcript/TranscriptTopology.java`,
  `TranscriptProcessor.java`, and `OutboxRelayProcessor.java` with Lombok
  `@RequiredArgsConstructor` (research.md §4) (depends on: T001)
- [X] T012 [P] [US2] Replace the hand-written constructor in
  `src/main/java/com/pjh/confucius/chat/transcript/TranscriptReader.java`
  with `@RequiredArgsConstructor` (depends on: T004)
- [X] T013 [P] [US2] Replace the hand-written constructors in
  `src/main/java/com/pjh/confucius/chat/nonce/NonceEvictionProcessor.java`
  and `NonceEvictionRequestProducer.java` with `@RequiredArgsConstructor`
  (depends on: T006)
- [X] T014 [P] [US2] Replace the hand-written constructors in
  `src/main/java/com/pjh/confucius/chat/readstate/ReadSeqFlushScheduler.java`,
  `LastSeqUpdateListener.java`, `TrialDisconnectListener.java`, and
  `ReadAckController.java` with `@RequiredArgsConstructor`. Leave
  `ReadSeqCache.java` and `SessionTrialMemberRegistry.java` untouched —
  zero constructor dependencies, not Lombok candidates (depends on: T007)

**Checkpoint**: `./gradlew compileJava compileTestJava` succeeds;
quickstart.md step 3 verified.

---

## Phase 5: User Story 3 - WebSocket session-enforcement classes move from platform/ to auth/ (Priority: P2)

**Goal**: `SingleSessionWebSocketHandlerDecoratorFactory`,
`HttpSessionIdHandshakeInterceptor`, and `HttpSessionDestructionListener`
live under `auth/websocket/service/`; `platform/websocket/` keeps only
`WebSocketConfig.java`.

**Independent Test**: Directory listing of `platform/websocket/` shows
only `WebSocketConfig.java`, with unchanged wiring/behavior (only its two
imports for the moved types change); `auth/websocket/service/`
contains the three moved classes with identical behavior; every existing
auth/WebSocket test passes (spec.md US3 Acceptance Scenarios). Independent
of Phases 3–4 — disjoint files.

### Implementation for User Story 3

- [X] T015 [P] [US3] Move
  `src/main/java/com/pjh/confucius/platform/websocket/SingleSessionWebSocketHandlerDecoratorFactory.java`,
  `HttpSessionIdHandshakeInterceptor.java`, and
  `HttpSessionDestructionListener.java` to
  `src/main/java/com/pjh/confucius/auth/websocket/service/`, updating
  each file's package declaration
- [X] T016 [US3] Update the imports of the three moved classes in
  `src/main/java/com/pjh/confucius/platform/websocket/WebSocketConfig.java`
  (unchanged otherwise — spec.md FR-004) and
  `src/main/java/com/pjh/confucius/auth/service/SessionEstablisher.java`
  (depends on: T015)
- [X] T017 [US3] Move
  `src/test/java/com/pjh/confucius/platform/websocket/{SingleSessionWebSocketIT,HttpSessionDestructionIT}.java`
  to `src/test/java/com/pjh/confucius/auth/websocket/`, updating package
  declarations and the `HttpSessionDestructionListener` import in
  `HttpSessionDestructionIT.java` (depends on: T015, T016)

**Checkpoint**: `./gradlew compileJava compileTestJava` succeeds;
quickstart.md step 4 verified.

---

## Phase 6: User Story 4 - chat-only Kafka config moves out of platform/kafka/ into chat/ (Priority: P2)

**Goal**: The four `NewTopic` beans and `transcriptKafkaTemplate` live in
`chat/config/kafka/`; `KafkaStreamsConfig`'s `topology(...)` bridge bean
is eliminated in favor of a `@Bean` method on `TranscriptTopology` itself;
`platform/kafka/KafkaStreamsConfig.java` retains only `kafkaStreams` and
`startKafkaStreams`.

**Independent Test**: `platform/kafka/KafkaStreamsConfig.java` has no
`NewTopic`/`KafkaTemplate` bean and no `TranscriptTopology` import; the
five relocated beans live in `chat/config/kafka/` with unchanged topic
names/partitions/serializers; every test exercising the
outbox→CDC→Kafka Streams pipeline passes unmodified (spec.md US4
Acceptance Scenarios).

**Note**: Depends on Phase 3 (User Story 1) — `TranscriptTopology` must
already be at `chat/transcript/` before `ChatKafkaConfig` can reference
its topic-name constants from that package.

### Implementation for User Story 4

- [X] T018 [US4] Add `@Bean public Topology topology() { return build(); }`
  to `src/main/java/com/pjh/confucius/chat/transcript/TranscriptTopology.java`
  (import `org.springframework.context.annotation.Bean`) (research.md §5)
  (depends on: T001)
- [X] T019 [US4] Create
  `src/main/java/com/pjh/confucius/chat/config/kafka/ChatKafkaConfig.java`
  as a `@Configuration` class holding the four `NewTopic` beans
  (`transcriptEntriesRequestedTopic`, `transcriptEntriesRecordedTopic`,
  `outboxCdcTopic`, `nonceEvictionRequestedTopic`) and
  `transcriptKafkaTemplate`, moved verbatim (same topic names, partition
  counts, and serializer config) from
  `src/main/java/com/pjh/confucius/platform/kafka/KafkaStreamsConfig.java`
  (depends on: T018)
- [X] T020 [US4] Remove the four `NewTopic` beans, `transcriptKafkaTemplate`,
  and the `topology(TranscriptTopology transcriptTopologyBuilder)` bridge
  bean from
  `src/main/java/com/pjh/confucius/platform/kafka/KafkaStreamsConfig.java`,
  leaving only `kafkaStreams` and `startKafkaStreams`; remove the
  now-unused imports (`NewTopic`, `ProducerConfig`, `StringSerializer`,
  `UUIDSerializer`, `DefaultKafkaProducerFactory`, `KafkaTemplate`,
  `ProducerFactory`, `TranscriptTopology`, `UUID`) and update the class
  javadoc to match its narrowed scope (depends on: T019)

**Checkpoint**: `./gradlew compileJava compileTestJava` succeeds;
quickstart.md step 5 verified.

---

## Phase 7: User Story 5 - Each chat/ sub-package is itself organized by role, not flat (Priority: P2)

**Goal**: `chat/transcript/`, `chat/nonce/`, `chat/readstate/` are no
longer flat internally — plain data records split into `model/`/`dto/`,
`chat/transcript/`'s behavior classes split into `topology/`/`service/`,
`chat/readstate/`'s three listeners group into `listener/`.

**Independent Test**: List each sub-package's contents before and after;
confirm the groupings in spec.md US5 Acceptance Scenarios.

**Note**: Depends on Phase 3 (User Story 1) — operates on the classes at
their `chat/...` locations User Story 1 established, and on Phase 6
(User Story 4), since `chat/transcript/TranscriptTopology`'s `@Bean`
method and `chat/config/kafka/ChatKafkaConfig`'s imports of it must stay
valid through the move.

### Implementation for User Story 5

- [X] T023 [US5] Within `src/main/java/com/pjh/confucius/chat/transcript/`:
  move `TranscriptTopology.java`, `TranscriptProcessor.java`,
  `OutboxRelayProcessor.java`, `SeqCache.java` into a new `topology/`
  subfolder; move `SystemMessageService.java`, `TranscriptReader.java`,
  `StoreRestoringException.java` into a new `service/` subfolder; move
  `TranscriptKey.java`, `TranscriptEntry.java`, `ChatMessageEntry.java`,
  `SystemMessageEntry.java`, `SystemMessageType.java` into a new `model/`
  subfolder; move `ChatMessageRequested.java`, `SystemMessageRequested.java`
  into a new `dto/` subfolder. Update each moved file's package
  declaration to `com.pjh.confucius.chat.transcript.{topology,service,model,dto}`
  and add imports for any class it references that landed in a sibling
  subfolder (research.md §7)
- [X] T024 [US5] Within `src/main/java/com/pjh/confucius/chat/nonce/`:
  leave `NonceEvictionProcessor.java` and `NonceEvictionRequestProducer.java`
  at the package root; move `NonceKey.java` into a new `model/` subfolder;
  move `NonceEvictionRequested.java` into a new `dto/` subfolder. Update
  package declarations and cross-subfolder imports
- [X] T025 [US5] Within `src/main/java/com/pjh/confucius/chat/readstate/`:
  leave `ReadSeqCache.java`, `ReadSeqFlushScheduler.java`,
  `ReadAckController.java` at the package root; move
  `LastSeqUpdateListener.java`, `SessionTrialMemberRegistry.java`,
  `TrialDisconnectListener.java` into a new `listener/` subfolder; move
  `ReadSeqKey.java` into a new `model/` subfolder. Update package
  declarations and cross-subfolder imports
- [X] T026 [US5] Update every import across `src/main/java` and
  `src/test/java` referencing the pre-move flat `chat/transcript/`,
  `chat/nonce/`, or `chat/readstate/` paths for the classes moved in
  T023–T025 to their new subfolder paths — at minimum
  `src/main/java/com/pjh/confucius/chat/config/kafka/ChatKafkaConfig.java`,
  `src/main/java/com/pjh/confucius/trial/service/statement/StatementService.java`,
  `src/main/java/com/pjh/confucius/trial/service/trial/TrialService.java`,
  and every test file under `src/test/java/com/pjh/confucius/chat/`
  (depends on: T023–T025)

**Checkpoint**: `./gradlew compileJava compileTestJava` succeeds;
quickstart.md step 7 verified.

---

## Phase 8: Polish & Cross-Cutting Concerns

- [X] T027 Run the full quickstart.md validation scenario list (steps 1–7)
  end to end (depends on: T001–T026)
- [X] T028 Run
  `./gradlew test --tests "com.pjh.confucius.chat.*" --tests "com.pjh.confucius.auth.*" --tests "com.pjh.confucius.trial.*"`
  and confirm all green, with the only expected diffs being updated
  import paths and package declarations — zero assertion changes (SC-003)
  (depends on: T027)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup / Foundational**: N/A, no tasks.
- **User Story 1 (Phase 3)**: No dependency on other stories — can start
  immediately.
- **User Story 3 (Phase 5)**: No dependency on other stories — can run in
  parallel with Phase 3.
- **User Story 2 (Phase 4)**: Depends on Phase 3 (edits target `chat/...`
  final locations).
- **User Story 4 (Phase 6)**: Depends on Phase 3 (needs
  `chat/transcript/TranscriptTopology` to exist first).
- **Polish (Phase 7)**: Depends on Phases 3–6 all being complete.

### Parallel Opportunities

- Phase 3 and Phase 5 (User Stories 1 and 3) can be worked in parallel —
  disjoint files.
- Within Phase 3, T001–T007 (each a disjoint file group) can run in
  parallel; T008 (the cross-package import sweep) and T009 (test moves)
  must run after, and T010 (directory deletion) last.
- Within Phase 4, T011–T014 can all run in parallel (disjoint files).
- Within Phase 6, T018 must precede T019 (which references
  `TranscriptTopology`'s already-relocated constants); T020 runs last.

## Implementation Strategy

### Incremental Delivery

1. Phase 3 (US1) and Phase 5 (US3) in parallel — each independently
   testable and independently valuable on its own.
2. Phase 4 (US2) once Phase 3 is done.
3. Phase 6 (US4) once Phase 3 is done (can run in parallel with Phase 4 —
   disjoint files within `chat/`).
4. Phase 7 — full regression, confirming SC-003 end to end.
