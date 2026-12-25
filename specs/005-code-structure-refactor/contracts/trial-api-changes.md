# Trial API Contract Changes

This refactor is internal-structure-only (spec.md FR-006) with exactly
one externally observable response-shape change. Every other endpoint
in `trial/web/TrialController.java` (`POST /api/trials`,
`POST /api/trials/{trialId}/join`, `POST /api/trials/{trialId}/cancel`,
`POST /api/trials/{trialId}/ready`, `POST /api/trials/{trialId}/statements`)
is unchanged — same path, method, request body, status codes.

## GET /api/trials/{trialId}

**Before** (`TrialStateResponse`):

```json
{
  "trialId": "...",
  "issueTitle": "...",
  "status": "REVEALED",
  "members": [...],
  "statements": [
    { "memberId": "...", "content": "..." }
  ],
  "unreadCount": 0
}
```

**After**:

```json
{
  "trialId": "...",
  "issueTitle": "...",
  "status": "REVEALED",
  "members": [...],
  "unreadCount": 0
}
```

`statements` is removed (spec.md User Story 4 / FR-007). Once a trial
reaches `REVEALED`, both statements' content is instead carried by the
`STATEMENTS_REVEALED` system message already delivered over the
existing WebSocket transcript feed (`/topic/trials/{trialId}`) — this
endpoint no longer duplicates that content from Postgres.

**Accepted gap**: there is currently no REST endpoint to fetch past
transcript/system-message history (`TranscriptReader.readHistory` exists
but is not wired to any controller — spec.md User Story 4's "Accepted
gap" section). A client that reconnects after a reveal without having
received the live WebSocket push has no way to retrieve the statement
content via this API. Accepted deliberately: no frontend exists yet
(001's backend-only scope), so nothing currently depends on this path.
Building that endpoint is separate, future work.
