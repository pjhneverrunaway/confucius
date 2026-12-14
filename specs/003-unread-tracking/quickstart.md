# Quickstart: Unread Tracking

Validation guide for the SystemMessage cutover and per-member unread
tracking.

## Prerequisites

- JDK 17
- Docker (for Postgres + Kafka + Kafka Connect)

## Setup

```bash
docker compose up -d postgres kafka connect
docker compose run --rm liquibase
docker compose run --rm connect-setup
./gradlew bootRun
```

`connect` (Kafka Connect running the Debezium Postgres connector) and the
one-shot `connect-setup` (registers `debezium/outbox-connector.json`
against it) are required now, not optional — Scenario 1 below depends on
the outbox → Debezium → `OutboxRelayProcessor` relay actually running.
`connect-setup` must run after `liquibase` — the connector's publication
can't be created against a table (`outbox_event`) that doesn't exist yet.

## Validation scenario (mirrors spec.md's acceptance scenarios)

1. **System messages go through the shared store, not Postgres** (User
   Story 1, Scenario 1): create a trial, join it as a second member —
   each produces a `MEMBER_JOINED` system message. Confirm via the
   running app's logs/metrics that no insert against the (now-removed)
   `system_message` table occurs, and that both messages still arrive in
   real time over `/topic/trials/{trialId}` exactly as before.

2. **Restart survives** (Scenario 3, reusing 002's own US2 guarantee):
   restart the server process; re-subscribe and re-fetch — the trial's
   system messages are unchanged in content and order.

3. **Unread count reflects an unseen event** (User Story 2, Scenario 2):
   with two members in a trial, have member A confirm readiness (member
   B never acknowledges). `GET /api/trials/{trialId}?memberId={B}` shows
   `unreadCount >= 1`.

4. **Acknowledging clears it** (Scenario 1): member B sends
   `SEND /app/trials/{trialId}/read {"memberId":"{B}","seq":<current last_seq>}`,
   wait up to 15s for the next scheduled flush (or disconnect B's session
   to force an immediate flush), then re-`GET` — `unreadCount` is `0`.

5. **Own action never counts as unread for the actor** (Scenario 3):
   have member A confirm readiness; A's own client receives the push
   back over `/topic/trials/{trialId}` (same as it would for B's
   actions) and sends the same `/app/trials/{trialId}/read`
   acknowledgment in response — no server-side special case. After that
   ack flushes, `GET ...?memberId={A}` shows their own unread count
   unaffected.

6. **Disconnect doesn't change the count** (Scenario 4): with B's unread
   count at some value `N` (not yet acknowledged), forcibly drop B's
   WebSocket connection (no explicit read-ack sent) and reconnect; `GET`
   still shows `N` — a disconnect/reconnect cycle alone neither clears
   nor inflates it.

7. **Nonce cleanup follows acknowledgment** (research.md §10): have
   member A send a chat message with a nonce (once 001's chat send path
   exists to exercise this against — otherwise exercise directly via a
   `ChatMessageRequested` produced to the input topic in a test), confirm
   the nonce is present in `nonceStore` immediately after, then have A
   acknowledge up to that seq and wait for a flush. Confirm the nonce
   entry is gone afterward, and that resending the identical nonce at
   that point is treated as a cache-miss (would be assigned a new seq)
   rather than the old dedup/repair path — expected, since the whole
   point is that a client which already confirmed receipt has no
   legitimate reason to resend that nonce again.

## What this quickstart deliberately does not cover

The free-argument chat send path and verdict-request/consent flow
(001-trial-lifecycle's remaining User Story 4 and User Story 3) — not
built by this feature. An optimized "fetch only what was missed"
reconnect path — deferred to a later feature (see spec.md Assumptions).
