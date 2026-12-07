# Quickstart: Trial Message Store

Validation guide. This feature exposes no new REST/WebSocket endpoints of
its own (see contracts/message-store-api.md) — it's consumed in-process by
001-trial-lifecycle. So "running it end-to-end" means the automated test
suite, supplemented by a manual Kafka CLI walkthrough for anyone who wants
to see the topics directly. Single instance only — see research.md §11
for what's intentionally not here yet.

## Prerequisites

- JDK 17
- Docker (for Kafka — required, no embedded/in-memory substitute per
  spec.md Clarifications)

## Setup

The broker ships with `auto.create.topics.enable=false` — matching this
project's "no implicit infrastructure" posture (the same reason
Postgres's schema is applied via an explicit Liquibase step, not
auto-migration-on-boot). The two topics are declared explicitly as
`NewTopic` beans in `platform/kafka/KafkaStreamsConfig`, which Spring's
auto-configured `KafkaAdmin` creates on every app startup — no manual
`kafka-topics.sh` step needed, and no dependency on the broker's
auto-create behavior either way:

```bash
docker compose up -d kafka

./gradlew bootRun
```

(`KafkaStreams.start()` is deliberately deferred to
`ApplicationReadyEvent` rather than called inline in its `@Bean` method —
`KafkaAdmin` only creates topics once every singleton bean already
exists, so starting `KafkaStreams` any earlier would race the topics
into existence.)

## Primary validation: the test suite

```bash
./gradlew test --tests "com.pjh.confucius.message.*"
```

This is the actual executable proof of this feature's behavior (mirrors
spec.md's acceptance scenarios directly):

1. **`TranscriptProcessorTest`** (`TopologyTestDriver`, no broker needed):
   - User Story 1 scenarios — fresh system-message and chat-message
     requests get sequential, gap-free seqs; interleaved requests for the
     same trial stay in send order.
   - User Story 3 scenario 1 — a fresh chat-message-request assigns a seq
     and marks the nonce seen.
   - User Story 3 scenario 2 — a resend with an already-seen,
     already-stored nonce re-forwards the existing event, writes nothing.
   - **FR-008's deterministic test**: pre-seed `nonceStore` with a
     nonce→seq mapping and leave `messageStore` empty at that key; drive
     a resend through; assert the repair-write happens and exactly one
     message exists at that seq afterward.
2. **Testcontainers-Kafka integration tests** (real broker):
   - User Story 2 — record history, restart the app process, confirm
     `TranscriptReader.readHistory()` returns the identical, correctly-
     ordered history afterward (SC-003).
   - User Story 2, scenario 2 — call `readHistory()` while the store is
     still restoring; confirm it fails with the retryable
     `StoreRestoringException` (FR-004) rather than blocking.

## Supplementary: manual Kafka CLI walkthrough

```bash
# Produce a system-message request (see contracts/message-store-api.md)
docker exec -it confucius-kafka-1 /opt/kafka/bin/kafka-console-producer.sh \
  --bootstrap-server localhost:9092 --topic transcript-entries-requested \
  --property "parse.key=true" --property "key.separator=:"
<trialId>:{"trialId":"<trialId>","type":"MEMBER_JOINED","payload":{}}

# Produce a chat-message request, then the identical resend (same nonce)
<trialId>:{"trialId":"<trialId>","memberId":"<memberId>","content":"hi","nonce":"n-1"}
<trialId>:{"trialId":"<trialId>","memberId":"<memberId>","content":"hi","nonce":"n-1"}

# Observe the forwarded, recorded events — expect exactly 2 entries,
# not 3 (the resend did not produce a second chat message)
docker exec -it confucius-kafka-1 /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic transcript-entries-recorded \
  --from-beginning --property print.key=true
```

## What this quickstart deliberately does not cover

Multi-instance routing, the true process-kill fault-injection test
(tracked follow-up per spec.md Assumptions), and 001-trial-lifecycle's
actual rewiring onto this feature (a separate follow-up change to
`SystemMessageService` and the chat-send endpoint) — all out of scope
here, see research.md §11.
