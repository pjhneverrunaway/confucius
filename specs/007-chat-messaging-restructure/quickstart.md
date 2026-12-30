# Quickstart: Chat Package Flattening

Validation guide for a structural-only refactor — there is no new
user-facing flow to exercise, so these steps verify (a) the full existing
test suite still passes with zero assertion changes, and (b) the
package/folder structure described in spec.md is actually in place.

## Prerequisites

- JDK 17
- Docker (Postgres, Redis, Kafka + Connect — same as 001–006, since
  `chat/`'s pipeline exercises the outbox→Debezium→Kafka Streams path)

## Setup

```bash
docker compose up -d postgres redis kafka connect
docker compose run --rm liquibase
./gradlew compileJava compileTestJava
```

Both compile commands must succeed with zero errors — this alone catches
any missed import after the package moves below.

## Validation scenarios (mirror spec.md's acceptance scenarios)

1. **No transcript/, readstate/, or nonce/ package remains** (User Story 2,
   SC-001):

   ```bash
   find src/main/java/com/pjh/confucius/chat -type d -iname "transcript" -o -type d -iname "readstate" -o -type d -iname "nonce"
   ```

   Must print nothing.

2. **chat/ has exactly one model/ and one service/** (User Story 2):

   ```bash
   find src/main/java/com/pjh/confucius/chat -maxdepth 1 -type d | sort
   ```

   Must list exactly `chat/event`, `chat/messaging`, `chat/model`,
   `chat/service`, `chat/websocket` — no sub-domain-named directory among
   them.

3. **Kafka mechanism classes grouped correctly, consumer/ has no non-Kafka listener** (User Story 1, SC-002):

   ```bash
   find src/main/java/com/pjh/confucius/chat/messaging/kafka/consumer -type f
   grep -L "@KafkaListener" src/main/java/com/pjh/confucius/chat/messaging/kafka/consumer/*.java
   find src/main/java/com/pjh/confucius/chat/event -type f
   grep -l "org.apache.kafka" src/main/java/com/pjh/confucius/chat/event/*.java
   ```

   The first command lists only `LastSeqUpdateListener.java`. The second
   must print nothing (it does have `@KafkaListener`). The third lists
   `SessionTrialMemberRegistry.java` and `TrialDisconnectListener.java`.
   The fourth must print nothing — neither file imports anything from
   `org.apache.kafka`.

4. **No record type is declared nested inside another class under chat/**
   (User Story 3, SC-003):

   ```bash
   grep -rn "^\s\+\(public \)\?record " src/main/java/com/pjh/confucius/chat
   ```

   Must print nothing — every record (including `SystemMessagePush`,
   `ChatMessagePush`, `ReadAckRequest`) is now a standalone top-level file.

5. **dto/ folders are scoped per owning class, not one shared bucket**
   (User Story 3):

   ```bash
   find src/main/java/com/pjh/confucius/chat -type d -iname dto
   ```

   Must list `chat/messaging/kafka/streams/processor/dto` and
   `chat/websocket/controller/dto` only — no top-level `chat/dto/`.

6. **TranscriptProcessor's business logic is unchanged** (FR-006, SC-005):

   ```bash
   git diff 006-message-structure-refactor...HEAD -- '**/TranscriptProcessor.java' | grep -E "^\+|^-" | grep -v "^+++\|^---" | grep -v "^[+-]import"
   ```

   Should show only the extracted-record removal (the two nested `record`
   declarations) and nothing inside `processSystemMessageRequested`/
   `processChatMessageRequested`/`pushSafely`'s method bodies.

7. **Import-path fixes in trial/ landed correctly** (FR-009, SC-006):

   ```bash
   grep -n "import com.pjh.confucius.chat" src/main/java/com/pjh/confucius/trial/service/trial/TrialService.java src/main/java/com/pjh/confucius/trial/service/statement/StatementService.java
   ```

   Must show imports from `chat.service.SystemMessageService` and
   `chat.model.SystemMessageType`, not any `chat.transcript.*` path.

8. **Full regression** (SC-004):

   ```bash
   ./gradlew test --tests "com.pjh.confucius.chat.*" \
                   --tests "com.pjh.confucius.trial.*"
   ```

   All green, with the sole expected diff being import-path and
   relocated-nested-class-reference changes — no assertion changes
   anywhere.
