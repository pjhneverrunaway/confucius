# Internal Contract: Trial Message Store

Not a public REST/WebSocket contract — this feature exposes no new HTTP
endpoints of its own. It's an internal boundary between this feature's
Kafka Streams topology and 001-trial-lifecycle's existing code, expressed
as a Kafka topic schema (producer side) plus a plain Java read interface
(consumer side). See research.md §9.

## Produce: input topic (name TBD at implementation — e.g. `transcript-entries-requested`)

Keyed by `trialId` (so both record shapes for the same trial always land
on the same partition/task — required for ordering and for the dedup/seq
logic in research.md §3-4 to be correct).

### SystemMessageRequested

Produced by 001-trial-lifecycle's `SystemMessageService` once rewired
(currently writes Postgres directly — see research.md §9).

```json
{ "trialId": "uuid", "type": "MEMBER_JOINED", "payload": { "...": "..." } }
```

### ChatMessageRequested

Produced by 001-trial-lifecycle's chat-send endpoint (deferred User
Story 4 — implemented directly against this feature, never against
Postgres).

```json
{
  "trialId": "uuid",
  "memberId": "uuid",
  "content": "string",
  "nonce": "client-generated string, unique per send attempt from that member"
}
```

- No response is returned synchronously by producing to this topic — the
  caller learns the outcome via the downstream forward (below) delivered
  over the existing WebSocket mechanism, same as any other event.
- Producing MUST NOT be retried silently by this feature on failure
  (FR-005) — a produce failure surfaces to 001's caller, who decides
  whether to retry (matching 001's own no-automatic-retry posture
  elsewhere, e.g. verdict-judge failures).

## Forward: downstream record (name TBD — e.g. `transcript-entries-recorded`)

Produced by this feature once per genuinely-new or genuinely-repaired
write (never for a pure already-stored duplicate resend — data-model.md).
Carries the full `TranscriptEntry` (`SystemMessageEntry` or
`ChatMessageEntry`, data-model.md), keyed by `trialId`. Consumed today by
001-trial-lifecycle's WebSocket push; consumed later by the separate
unread-count feature (research.md §11).

## Read: `TranscriptReader` (Java interface, called in-process by 001)

```java
public interface TranscriptReader {
    List<TranscriptEntry> readHistory(UUID trialId) throws StoreRestoringException;
}
```

- Returns the full ordered history for a trial (`TranscriptEntry`s in
  ascending `seq` order), read directly from the local `messageStore` —
  no network round-trip to Postgres (FR-003).
- Throws `StoreRestoringException` (a dedicated, retryable exception — see
  research.md §8) if the local store is still restoring from the Kafka
  changelog after a restart, rather than blocking or returning partial
  data (FR-004, spec.md Clarifications). The caller (001's
  `GET /api/trials/{trialId}`) decides how to surface this — e.g. a 503
  with a `Retry-After` hint.
- Called by 001-trial-lifecycle's `GET /api/trials/{trialId}` once its
  message-history portion is rewired onto this feature, replacing the
  Postgres-backed `SystemMessageRepository` read for that purpose.
