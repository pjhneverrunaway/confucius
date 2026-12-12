# Contract: Unread Tracking API

Delta on top of 001-trial-lifecycle's `contracts/api.md` — only what this
feature adds or changes is documented here.

## `GET /api/trials/{trialId}` — response gains `unreadCount`

Existing response shape (001's `TrialStateResponse`) gains one field,
requiring the caller's own `memberId` as a query parameter since unread
count is per-member:

```
GET /api/trials/{trialId}?memberId={memberId}
```

```json
{
  "trialId": "...",
  "issueTitle": "...",
  "status": "REVEALED",
  "members": [...],
  "statements": [...],
  "unreadCount": 2
}
```

`unreadCount` is `Trial.lastSeq - TrialMember.readSeq` for the requesting
`memberId`, computed at request time — see data-model.md. `404` if
`memberId` doesn't match an existing `TrialMember` of this trial (same
not-found posture as every other member-scoped lookup in this project).

## `/app/trials/{trialId}/read` — new STOMP destination

A member acknowledges having seen the trial up to a given seq:

```
SEND /app/trials/{trialId}/read
{"memberId": "...", "seq": 42}
```

No response frame. Updates `ReadSeqCache` only — not written to Postgres
until the next scheduled flush or a disconnect. The server does not
reject a seq ahead of what it currently knows as `last_seq`: the push
over `/topic/trials/{trialId}` happens synchronously inside
`TranscriptProcessor`, *before* `last_seq`'s own update even runs (that's
a separate `LastSeqUpdateListener`, reacting to the forwarded record
afterward — see research.md §1/§4) — so a client can legitimately report
a seq that's genuinely already recorded, but momentarily ahead of
`Trial.last_seq`'s currently-*persisted* Postgres value. The cache simply
stores whatever is reported; `last_seq`'s own flush always catches up
shortly after (consumer lag only, typically milliseconds), so this never
persists. `GET /api/trials/{trialId}`'s `unreadCount` MUST clamp at zero
rather than go negative during that narrow window
(`Math.max(0, lastSeq - readSeq)`) — a cheap defensive guard, not a
correctness mechanism this feature depends on.

## `/topic/trials/{trialId}` — wire shape unchanged

Existing subscribers see no change. Per research.md §3, the payload
pushed by `TranscriptProcessor` (directly, after `messageStore.put()` —
see research.md §1) matches the field shape
`SystemMessageService` already pushed directly (`trialId`, `seq`, `type`,
`payload`, `createdAt`) — the storage mechanism moved, the contract
didn't.
