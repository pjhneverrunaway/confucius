# Data Model: Chat Feature Structure Refactor

No persisted schema changes (spec.md FR-003) — no new table, column, or
Liquibase changeset, and no Kafka Streams state-store schema change. This
document records package relocations and the one behavioral addition
(`TranscriptTopology`'s own `@Bean` method), not any field or storage
change.

## chat/transcript/ (merged from message/ + systemmessage/)

**Location**: `com.pjh.confucius.message.*` → `com.pjh.confucius.chat.transcript.*`
for `TranscriptTopology`, `TranscriptProcessor`, `OutboxRelayProcessor`,
`TranscriptReader`, `TranscriptKey`, `TranscriptEntry`, `ChatMessageEntry`,
`SystemMessageEntry`, `ChatMessageRequested`, `SystemMessageRequested`,
`SeqCache`, `StoreRestoringException`. `com.pjh.confucius.systemmessage.*`
→ `com.pjh.confucius.chat.transcript.*` for `SystemMessageService`,
`SystemMessageType`. Package move only — no field, no Kafka Streams
state-store name change (`TranscriptProcessor.MESSAGE_STORE_NAME`/
`NONCE_STORE_NAME` are unaffected strings, unchanged by this refactor).

**New method**: `TranscriptTopology.topology()` — `@Bean public Topology
topology() { return build(); }`, added directly to the class (research.md
§5). Replaces `platform/kafka/KafkaStreamsConfig`'s former
`topology(TranscriptTopology transcriptTopologyBuilder)` bridge bean,
which is deleted. No change to `build()` itself or to the `Topology` it
produces.

**Constructor change**: `TranscriptTopology`, `TranscriptProcessor`,
`OutboxRelayProcessor`, `TranscriptReader` — hand-written constructors
become Lombok `@RequiredArgsConstructor` (research.md §4). No change to
which dependencies are injected.

## chat/nonce/ (merged from message/)

**Location**: `com.pjh.confucius.message.NonceEvictionProcessor`,
`NonceEvictionRequestProducer`, `NonceEvictionRequested`, `NonceKey` →
`com.pjh.confucius.chat.nonce.*`. Package move only — `NONCE_EVICTION_TOPIC`
and the key/value shapes produced into it are unchanged.

**Constructor change**: `NonceEvictionProcessor`,
`NonceEvictionRequestProducer` — hand-written constructors become Lombok
`@RequiredArgsConstructor`.

## chat/readstate/ (merged from readstate/)

**Location**: `com.pjh.confucius.readstate.*` → `com.pjh.confucius.chat.readstate.*`
for all seven classes (`ReadSeqCache`, `ReadSeqFlushScheduler`,
`ReadSeqKey`, `LastSeqUpdateListener`, `SessionTrialMemberRegistry`,
`TrialDisconnectListener`, `ReadAckController`). Package move only — no
change to the 15s flush interval, the STOMP header contract
(`trialId`/`memberId` native headers), or `ReadAckController`'s
`/app/trials/{trialId}/read`-shaped STOMP mapping.

**Constructor change**: `ReadSeqFlushScheduler`, `LastSeqUpdateListener`,
`TrialDisconnectListener`, `ReadAckController` — hand-written constructors
become Lombok `@RequiredArgsConstructor`. `ReadSeqCache` and
`SessionTrialMemberRegistry` are unchanged (zero constructor dependencies
— research.md §4).

## chat/config/kafka/ChatKafkaConfig (new class)

Not an entity — a `@Configuration` class. Holds the four `NewTopic` beans
(`transcriptEntriesRequestedTopic`, `transcriptEntriesRecordedTopic`,
`outboxCdcTopic`, `nonceEvictionRequestedTopic`) and
`transcriptKafkaTemplate`, moved verbatim from
`platform/kafka/KafkaStreamsConfig.java` (research.md §5) — same topic
names, same 6-partition/replication-factor-1 configuration, same
`UUIDSerializer`/`StringSerializer` KafkaTemplate wiring. No new bean, no
renamed bean.

## platform/kafka/KafkaStreamsConfig (slimmed, not moved)

Loses the four `NewTopic` beans, `transcriptKafkaTemplate`, and the
`topology(...)` bridge bean (and its `TranscriptTopology` import).
Retains `kafkaStreams` and `startKafkaStreams` unchanged — both are
generic (take whatever `Topology` bean exists; no reference to
`TranscriptTopology` or any topic name).

## auth/websocket/service/ (merged from platform/websocket/)

**Location**: `com.pjh.confucius.platform.websocket.SingleSessionWebSocketHandlerDecoratorFactory`,
`HttpSessionIdHandshakeInterceptor`, `HttpSessionDestructionListener` →
`com.pjh.confucius.auth.websocket.service.*`. Package move only — no
field or behavior change. `WebSocketConfig.java` is explicitly excluded
and stays in `platform/websocket/`.
