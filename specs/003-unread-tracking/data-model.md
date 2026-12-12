# Data Model: Unread Tracking

## `Trial.lastSeq` (modified entity)

Maps spec.md's **Trial transcript position**.

| Field | Type | Notes |
|---|---|---|
| `lastSeq` | `long` | New column `last_seq BIGINT NOT NULL DEFAULT 0`. The highest `seq` ever recorded for this trial across both `SystemMessageEntry` and `ChatMessageEntry` (one shared seq space, per 002's `TranscriptKey`) — never decreases. Updated only via `TranscriptRecordedListener`'s idempotent `GREATEST(last_seq, :incomingSeq)` write; never written anywhere else. |

No change to `Trial.status`, `issueTitle`, `inviteToken`, `createdAt`, or
the state machine — this feature adds a column, not a transition.

## `TrialMember.readSeq` (modified entity)

Maps spec.md's **Member acknowledgment position**.

| Field | Type | Notes |
|---|---|---|
| `readSeq` | `long` | New column `read_seq BIGINT NOT NULL DEFAULT 0`. The highest `seq` this member has acknowledged seeing for this trial. Always `<= Trial.lastSeq` in steady state (never enforced by a DB constraint — see Constraints below — but true by construction, since nothing ever sets it ahead of what's actually been recorded). Written only via `ReadSeqFlushScheduler`'s periodic flush or `TrialDisconnectListener`'s defensive flush, both using the same idempotent `GREATEST(read_seq, :incomingSeq)` write; the authoritative, up-to-the-moment value for a *connected* member lives in `ReadSeqCache`, not this column, until the next flush. |

**Constraint note**: no DB-level check that `read_seq <= last_seq` is
added. A connected member's cached value can legitimately be read before
a flush writes it, and cross-table constraints spanning `trial` and
`trial_member` add real complexity (triggers, or re-fetching `last_seq`
on every write) for a property that's already guaranteed by how the
value is produced — nothing ever sets `read_seq` to anything other than
a `seq` that was itself derived from an already-recorded (and therefore
already-reflected-in-`last_seq`-or-about-to-be) entry. Same
simplicity-first posture 001/002 already use for their own
service-layer-enforced (not DB-enforced) invariants.

## Unread count (derived, never stored)

`unreadCount(trialId, memberId) = max(0, Trial.lastSeq - TrialMember.readSeq)`

Clamped at zero: the WebSocket push and the `last_seq` flush are
independent (contracts/unread-tracking-api.md), so a client can briefly
report a `read_seq` ahead of `last_seq`'s currently-persisted value —
self-corrects within the `last_seq` consumer's lag, but the clamp avoids
ever surfacing a nonsensical negative count in that narrow window.

Computed at read time in `TrialController`'s `GET /api/trials/{trialId}`
handler. Not a column, not cached beyond the request that computes it —
per spec.md's Assumptions, this project's simplicity-first posture, and
because the two inputs it's derived from already have their own,
independently-justified staleness windows (a connected member's true
`read_seq` can be ahead of what's flushed to this column by design).

## `ReadSeqCache` (in-memory, not persisted)

Not a database entity — a `ConcurrentHashMap<ReadSeqKey, Long>` living in
application memory on whichever instance owns a trial's WebSocket
sessions (same-server locality guarantees this is always the correct,
single instance to hold it).

| Key | Value |
|---|---|
| `ReadSeqKey(trialId, memberId)` | highest seq that member has told the server (over STOMP) they've seen, not yet flushed |

Lifecycle: written on every `ReadAckController` STOMP message (cheap, no
I/O); read and cleared-or-left-as-is by `ReadSeqFlushScheduler` (periodic,
all entries) and `TrialDisconnectListener` (on-demand, one entry, on
disconnect). Losing this cache entirely (process crash before a flush) is
an accepted, bounded staleness window — see spec.md's Edge Cases — not a
correctness failure, unlike anything in 002's transcript store itself.

## `nonceStore` lifecycle change (existing 002 state store, not new)

No schema change — `nonceStore` already exists (002's
`(trialId, memberId, nonce) -> seq` dedup store). What changes is that
entries now get deleted, which never happened before: whenever a flush
genuinely advances a member's persisted `TrialMember.read_seq`, every
nonce entry of theirs with a stored seq `<= that new read_seq` is
removed, via a new `NonceEvictionProcessor` sharing the store (see
research.md §10; plan.md's Project Structure). `TranscriptProcessor`'s
own read/write access to `nonceStore` for dedup/repair (002's FR-008) is
unchanged — eviction only ever removes entries that already served their
purpose.

## Removed: `SystemMessage` (entity, table, repository)

`src/main/java/com/pjh/confucius/systemmessage/SystemMessage.java` and
`SystemMessageRepository.java` are deleted; the `system_message` Postgres
table is dropped via Liquibase. Superseded entirely by 002's
`SystemMessageEntry` (already live in the Kafka Streams state store) —
nothing reads or writes the old table once `SystemMessageService` is
rewired.
