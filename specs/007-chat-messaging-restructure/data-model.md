# Data Model: Chat Package Flattening

No persisted schema changes (spec.md FR-006) — no new table, column, or
Liquibase changeset, and no Kafka Streams state-store schema change. No field
added, removed, or renamed on any record. This document records package
relocations and the handful of records newly extracted from a nested
position, not any field or storage change.

## chat/model/ (flattened from transcript/model/, nonce/model/, readstate/model/)

**Location**: `com.pjh.confucius.chat.transcript.model.{TranscriptKey,
TranscriptEntry, ChatMessageEntry, SystemMessageEntry, SystemMessageType}`,
`com.pjh.confucius.chat.nonce.model.NonceKey`, and
`com.pjh.confucius.chat.readstate.model.ReadSeqKey` all move to
`com.pjh.confucius.chat.model.*`. Package move only — `TranscriptKey.serde()`,
`TranscriptEntry.serde(ObjectMapper)`, and `NonceKey.serde()` stay exactly as
written (research.md §6), including their Kafka `Serde` imports. No Kafka
Streams state-store name change (`TranscriptProcessor.MESSAGE_STORE_NAME`/
`NONCE_STORE_NAME` are unaffected strings).

## chat/service/ (flattened from transcript/service/, readstate/ root)

**Location**: `com.pjh.confucius.chat.transcript.service.{SystemMessageService,
TranscriptReader, StoreRestoringException}` move to
`com.pjh.confucius.chat.service.*` (`StoreRestoringException` specifically to
`chat/service/exception/`). `com.pjh.confucius.chat.readstate.{ReadSeqCache,
ReadSeqFlushScheduler}` move to `com.pjh.confucius.chat.service.*`. Package
move only — no change to `SystemMessageService.append()`'s
`Propagation.MANDATORY` contract, `TranscriptReader`'s Interactive Query
logic, `ReadSeqCache`'s merge-max semantics, or `ReadSeqFlushScheduler`'s 15s
flush interval.

## chat/websocket/controller/ (relocated from readstate/ root)

**Location**: `com.pjh.confucius.chat.readstate.ReadAckController` moves to
`com.pjh.confucius.chat.websocket.controller.ReadAckController`. No change to
its `/app/trials/{trialId}/read` STOMP mapping or `Principal`-sourced
`memberId` handling.

**New type**: `chat/websocket/controller/dto/ReadAckRequest.java` — extracted
verbatim (same single field, `long seq`) from being a nested `record` inside
`ReadAckController`. `ReadAckController` imports it instead.

## chat/event/ (new package, relocated from readstate/listener/)

**Location**: `com.pjh.confucius.chat.readstate.listener.{SessionTrialMemberRegistry,
TrialDisconnectListener}` move to `com.pjh.confucius.chat.event.*`. Package
move only — no change to either class's `@EventListener` handling of
`SessionSubscribeEvent`/`SessionDisconnectEvent`, and no change to
`TrialDisconnectListener`'s dependency on `ReadSeqCache`/`ReadSeqFlushScheduler`
(both now in `chat/service/`, import path only).

## chat/messaging/kafka/consumer/ (relocated from readstate/listener/)

**Location**: `com.pjh.confucius.chat.readstate.listener.LastSeqUpdateListener`
moves to `com.pjh.confucius.chat.messaging.kafka.consumer.LastSeqUpdateListener`.
Package move only — no change to its `@KafkaListener(topics =
TranscriptTopology.OUTPUT_TOPIC, groupId = "confucius-last-seq-update")`
annotation or its `TrialRepository.advanceLastSeqIfGreater` call.

## chat/messaging/kafka/streams/processor/dto/ (new scoped dto/, consolidating 3 existing + 2 newly-extracted records)

**Location**: `ChatMessageRequested`, `SystemMessageRequested`,
`NonceEvictionRequested` move from their current (intermediate, WIP)
`chat/dto/` location into this processor-scoped `dto/` folder (research.md
§1, §4) — same fields, same JSON shape, no change.

**New types**: `SystemMessagePush` and `ChatMessagePush` — extracted
verbatim (same fields: `trialId`/`seq`/`type or memberId`/`payload or
content`/`createdAt`) from being package-private nested records inside
`TranscriptProcessor`, into standalone top-level classes.
`TranscriptProcessor` imports both instead of declaring them; their
package-private visibility is preserved at the top level (still asserted on
directly by `TranscriptProcessorPushIT`, now via an import rather than a
qualified nested-class reference).

## chat/messaging/kafka/streams/processor/ (already relocated in a prior commit on this branch)

No further change in this plan beyond the dto extraction above.
`TranscriptProcessor`'s `processSystemMessageRequested`/
`processChatMessageRequested` methods — seq assignment via `SeqCache`, the
three-way nonce dedup/repair branch, `pushSafely` — are unchanged in
substance (research.md §5); only their imports change to reference the
newly-extracted dto types.
