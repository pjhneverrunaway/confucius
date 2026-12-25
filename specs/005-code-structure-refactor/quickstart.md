# Quickstart: Code Structure Refactor

Validation guide for a structural-only refactor — there is no new
user-facing flow to exercise, so these steps verify (a) the full
existing test suite still passes with no assertion changes beyond the
one documented in FR-007, and (b) the package/DI/outbox structure
described in spec.md is actually in place.

## Prerequisites

- JDK 17
- Docker (Postgres, Redis, Kafka + Connect — same as 001–004, since
  User Story 1 exercises the outbox→Debezium→Kafka Streams path)

## Setup

```bash
docker compose up -d postgres redis kafka connect
docker compose run --rm liquibase
./gradlew compileJava compileTestJava
```

Both compile commands must succeed with zero errors — this alone
catches any missed import after the package moves in User Story 3/5.

## Validation scenarios (mirror spec.md's acceptance scenarios)

1. **Outbox consolidation compiles and is the only writer** (User Story
   1, Scenario 3):

   ```bash
   grep -rl "new OutboxEvent(" src/main/java
   ```

   Must return exactly one file (`SystemMessageService.java`).
   `src/main/java/com/pjh/confucius/message/SystemMessageRequestProducer.java`
   must not exist.

2. **StatementService no longer pushes directly** (Scenario 1–2):

   ```bash
   grep -n "SimpMessagingTemplate" src/main/java/com/pjh/confucius/statement/service/StatementService.java
   ```

   Must return nothing. Then run the statement-submission test(s) and
   confirm: submitting the first of two statements records a
   `STATEMENT_SUBMITTED` outbox event (not a direct WS send); submitting
   the second moves `Trial.status` to `REVEALED` and records
   `STATEMENTS_REVEALED` carrying both statements' content, in the same
   transaction as the `Statement` insert.

3. **Max-quorum check lives on `Trial`** (User Story 2):

   ```bash
   grep -n "assertCanAcceptNewMember" src/main/java/com/pjh/confucius/trial/domain/Trial.java src/main/java/com/pjh/confucius/trial/service/TrialService.java
   ```

   Must show the method defined in `Trial.java` and called (not
   reimplemented) from `TrialService.java`. Then attempt to join a trial
   that already has two members and confirm the same conflict response
   as before this refactor.

4. **Statements field removed from GET /api/trials/{trialId}** (User
   Story 4): after a trial reaches `REVEALED`, call
   `GET /api/trials/{trialId}` and confirm the response has no
   `statements` field (see `contracts/trial-api-changes.md`), while a
   WebSocket subscriber on `/topic/trials/{trialId}` still receives the
   `STATEMENTS_REVEALED` push with both statements' content.

5. **TrialMember relocated** (User Story 5):

   ```bash
   find src/main/java/com/pjh/confucius/member -name "TrialMember*.java"
   find src/main/java/com/pjh/confucius/trial/domain -name "TrialMember*.java"
   ```

   The first command must return nothing; the second must list
   `TrialMember.java`, `TrialMemberId.java`, `TrialMemberRepository.java`.

6. **Layering convention + Lombok applied** (User Story 3):

   ```bash
   find src/main/java/com/pjh/confucius/{auth,trial,statement,member} -maxdepth 2 -type d | sort
   grep -rn "public TrialService(\|public TrialController(\|public StatementService(" src/main/java
   ```

   The directory listing must show `domain/`, `web/`, `service/` under
   each of `trial/` and `statement/`, `domain/` under `member/`, and
   `web/`/`service/` (not `controller/`) under `auth/`. The grep for
   hand-written constructors must return nothing — all three use
   `@RequiredArgsConstructor`.

7. **Full regression** (SC-003):

   ```bash
   ./gradlew test --tests "com.pjh.confucius.trial.*" \
                   --tests "com.pjh.confucius.statement.*" \
                   --tests "com.pjh.confucius.auth.*" \
                   --tests "com.pjh.confucius.systemmessage.*" \
                   --tests "com.pjh.confucius.message.*"
   ```

   All green, with the sole expected diff being the removed
   `statements`-field assertion (FR-007) and updated import paths — no
   other assertion changes.
