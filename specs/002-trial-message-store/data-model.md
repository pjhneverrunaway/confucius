# Data Model: Trial Message Store

Two Kafka-Streams-managed, RocksDB-backed, changelog-backed `KeyValueStore`s.
Both durable and fault-tolerant via Kafka Streams' standard mechanism —
see research.md §5.

## TranscriptKey (composite key — `messageStore`)

| Field | Type | Notes |
| --- | --- | --- |
| trialId | UUID | first 16 bytes, raw |
| seq | long | next 8 bytes, big-endian — research.md §2 |

Fixed-width binary encoding so byte-lexicographic order matches numeric
order, enabling `range(trialId+0, trialId+MAX)` for ordered, paginated
per-trial reads.

## TranscriptEntry (sealed value type — `messageStore`)

The stored record at a `TranscriptKey`. A sealed interface with two
concrete, independently-shaped records — not one generic envelope —
since a system message and a chat message genuinely differ (only the
latter carries a `memberId`/`content`/nonce-dedup concern). "Transcript"
reuses 001-trial-lifecycle's existing term (`contracts/api.md`'s "chat
transcript") rather than introducing new generic "event" vocabulary.

```java
sealed interface TranscriptEntry permits SystemMessageEntry, ChatMessageEntry {}
```

### SystemMessageEntry

| Field | Type | Notes |
| --- | --- | --- |
| trialId | UUID | redundant with the key, kept for self-describing records |
| seq | long | redundant with the key, same reason |
| type | enum (001's `SystemMessage.Type`: `MEMBER_JOINED`, `MEMBER_READY`, `TRIAL_STARTED`, `VERDICT_REQUESTED`, `VERDICT_CONSENT_PENDING`, `VERDICT_PRODUCED`) | |
| payload | JSON | same shape as 001's `SystemMessage.payload` |
| recordedAt | timestamp | |

### ChatMessageEntry

| Field | Type | Notes |
| --- | --- | --- |
| trialId | UUID | redundant with the key, kept for self-describing records |
| seq | long | redundant with the key, same reason |
| memberId | UUID | |
| content | text | |
| recordedAt | timestamp | |

**Constraint**: unique per `(trialId, seq)` by construction — the key
itself enforces this; no separate uniqueness check needed.

## NonceKey (composite key — `nonceStore`)

| Field | Type | Notes |
| --- | --- | --- |
| trialId | UUID | |
| memberId | UUID | scopes the nonce to one member — two different members in the same trial may independently reuse the same nonce value without collision |
| nonce | string (client-generated) | |

## nonceStore value

| Field | Type | Notes |
| --- | --- | --- |
| seq | long | the seq assigned to the chat message this nonce produced — used both to detect duplicates and to drive the repair path (research.md §4) |

**Constraint** (FR-007/FR-008): at most one `seq` per `NonceKey`, assigned
exactly once, on the first time that nonce is seen for that
`(trialId, memberId)`. A later lookup that finds the key present never
re-assigns a new seq — see research.md §4's three-way branch
(absent / present+stored / present+missing-repair).

## SeqCache (in-memory, not a Kafka Streams store)

`HashMap<UUID, Long>` mapping `trialId -> currentMaxSeq`, local to one
task instance. Not durable, not changelog-backed, never needs to be — any
loss is repaired by one `seekForPrev`-style read against `messageStore` on
the next access for that trialId (research.md §3). Not part of this
feature's durability story; purely a performance layer.

## Input topic record (produced by callers — see contracts/)

Two shapes, sharing a Kafka key of `trialId`:

### SystemMessageRequested

| Field | Type | Notes |
| --- | --- | --- |
| trialId | UUID | Kafka record key |
| type | enum (001's `SystemMessage.Type`) | |
| payload | JSON | |

No nonce — server-generated, not subject to client resend, no dedup
needed (research.md §9).

### ChatMessageRequested

| Field | Type | Notes |
| --- | --- | --- |
| trialId | UUID | Kafka record key |
| memberId | UUID | |
| content | text | |
| nonce | string | client-generated, unique per send attempt from that member |

## Downstream forward record (produced by this feature — see contracts/)

A `TranscriptEntry` (`SystemMessageEntry` or `ChatMessageEntry`, as
above), forwarded once per genuinely-new or
genuinely-repaired write — never forwarded again for a pure
already-stored duplicate resend (research.md §4, branch 2). Consumed by
001-trial-lifecycle's WebSocket push and, later, the separate unread-count
feature.
