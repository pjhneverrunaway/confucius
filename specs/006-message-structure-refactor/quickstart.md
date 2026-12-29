# Quickstart: Chat Feature Structure Refactor

Validation guide for a structural-only refactor — there is no new
user-facing flow to exercise, so these steps verify (a) the full existing
test suite still passes with zero assertion changes, and (b) the
package/DI/config structure described in spec.md is actually in place.

## Prerequisites

- JDK 17
- Docker (Postgres, Redis, Kafka + Connect — same as 001–005, since the
  merged pipeline exercises the outbox→Debezium→Kafka Streams path)

## Setup

```bash
docker compose up -d postgres redis kafka connect
docker compose run --rm liquibase
./gradlew compileJava compileTestJava
```

Both compile commands must succeed with zero errors — this alone catches
any missed import after the package moves in User Stories 1/3/4.

## Validation scenarios (mirror spec.md's acceptance scenarios)

1. **message/, systemmessage/, readstate/ no longer exist; chat/ does**
   (User Story 1, Scenario 1):

   ```bash
   find src/main/java/com/pjh/confucius/{message,systemmessage,readstate} 2>&1
   find src/main/java/com/pjh/confucius/chat -maxdepth 1 -type d | sort
   ```

   The first command must report "No such file or directory" for all
   three. The second must list exactly `chat/transcript`, `chat/nonce`,
   `chat/readstate`, `chat/config`.

2. **Pipeline-role grouping, not domain/web/service** (Scenario 2–3):

   ```bash
   find src/main/java/com/pjh/confucius/chat -maxdepth 2 -type d | sort
   ```

   Must show no `domain/`, `web/`, or `service/` subfolder directly
   under `chat/transcript/`, `chat/nonce/`, or `chat/readstate/` — classes
   sit flat within each, grouped conceptually (per data-model.md) rather
   than by an extra layer folder, since none of the three sub-packages has
   enough of any one role to justify splitting further.

3. **Lombok convergence** (User Story 2):

   ```bash
   grep -rn "public TranscriptTopology(\|public TranscriptProcessor(\|public OutboxRelayProcessor(\|public TranscriptReader(\|public NonceEvictionProcessor(\|public NonceEvictionRequestProducer(\|public ReadSeqFlushScheduler(\|public LastSeqUpdateListener(\|public TrialDisconnectListener(\|public ReadAckController(" src/main/java
   ```

   Must return nothing — all ten use `@RequiredArgsConstructor`. Then:

   ```bash
   grep -L "@RequiredArgsConstructor" src/main/java/com/pjh/confucius/chat/readstate/ReadSeqCache.java src/main/java/com/pjh/confucius/chat/readstate/SessionTrialMemberRegistry.java
   ```

   Must list both files — confirming they're deliberately left without it
   (zero constructor dependencies).

4. **WebSocket session-enforcement relocated** (User Story 3):

   ```bash
   find src/main/java/com/pjh/confucius/platform/websocket -type f
   find src/main/java/com/pjh/confucius/auth/websocket/service -type f
   ```

   The first must list only `WebSocketConfig.java`. The second must list
   `SingleSessionWebSocketHandlerDecoratorFactory.java`,
   `HttpSessionIdHandshakeInterceptor.java`, `HttpSessionDestructionListener.java`.

5. **Kafka config relocated, bridge bean eliminated** (User Story 4):

   ```bash
   grep -c "NewTopic\|KafkaTemplate" src/main/java/com/pjh/confucius/platform/kafka/KafkaStreamsConfig.java
   grep -n "TranscriptTopology" src/main/java/com/pjh/confucius/platform/kafka/KafkaStreamsConfig.java
   find src/main/java/com/pjh/confucius/chat/config/kafka -type f
   grep -rn "@Bean" src/main/java/com/pjh/confucius/chat/transcript/ | grep Topology
   ```

   The first command must print only comment-mentions, no actual
   `@Bean public NewTopic`/`@Bean public KafkaTemplate` declaration. The
   second must return nothing (no import or reference left). The third
   must list `ChatKafkaConfig.java`. The fourth must show a `@Bean`
   method returning `Topology` on `TranscriptTopology` itself (wherever
   User Story 5 ends up placing that file).

6. **Each chat/ sub-package organized by role internally** (User Story 5):

   ```bash
   find src/main/java/com/pjh/confucius/chat/transcript -maxdepth 1 -type d | sort
   find src/main/java/com/pjh/confucius/chat/transcript -maxdepth 1 -type f
   find src/main/java/com/pjh/confucius/chat/nonce -maxdepth 1 -type f
   find src/main/java/com/pjh/confucius/chat/readstate -maxdepth 1 -type f
   ```

   The first must list `dto`, `model`, `service`, `topology` under
   `chat/transcript/`. The second must return nothing — no file left at
   `chat/transcript/`'s own root. The third must list only
   `NonceEvictionProcessor.java` and `NonceEvictionRequestProducer.java`
   (its model/dto classes have moved into subfolders). The fourth must
   list only `ReadSeqCache.java`, `ReadSeqFlushScheduler.java`,
   `ReadAckController.java` (its listener/model classes have moved into
   subfolders).

7. **Full regression** (SC-003):

   ```bash
   ./gradlew test --tests "com.pjh.confucius.chat.*" \
                   --tests "com.pjh.confucius.auth.*" \
                   --tests "com.pjh.confucius.trial.*"
   ```

   All green, with the sole expected diff being import-path/constructor-
   shape changes — no assertion changes anywhere (unlike 005, this plan
   makes no exception for any response-body or endpoint change, since
   FR-003 allows none).
