# API Contract: Trial Lifecycle

Backend-only feature: REST for state-changing actions + fetching current
state, WebSocket/STOMP for real-time push. No client UI in scope.

## REST

`memberId` in every request below is a client-generated UUID with no
login/credentials behind it yet — but it's the same identifier space the
future Account entity will use as its id (see spec.md's Assumptions and
FR-019). The client generates it once and resends the same value on every
subsequent call for that member, including the very first `create`/`join`
call.

### `POST /api/trials`
Create a trial.
- Request: `{ "issueTitle": string, "nickname": string, "memberId": uuid }`
- Response `201`: `{ "trialId": uuid, "inviteLink": string }`
- Response `409`: `memberId` already has an ongoing (not yet judged) trial
  (FR-019)
- Creates the `Trial` (status `WAITING_FOR_SECOND_MEMBER`) and the creator's
  `TrialMember` row, and emits a `MEMBER_JOINED` `SystemMessage`.

### `POST /api/trials/{trialId}/join`
Join via invite link.
- Request: `{ "nickname": string, "memberId": uuid }`
- Response `200`: empty body — the caller already knows its own `memberId`
- Response `409`: trial already has 2 members, or `memberId` already has an
  ongoing trial (FR-019)
- Response `404`: no such trial — either the id/token never existed, or the
  trial was cancelled (hard-deleted) before this join; both look identical
- On success: trial moves to `WAITING_FOR_READY`; emits `MEMBER_JOINED`.

### `POST /api/trials/{trialId}/cancel`
Cancel while still waiting for a second member (creator only).
- Response `200`: the trial row is **hard-deleted**, cascading to the
  creator's `TrialMember` row and its system message(s) — see
  data-model.md's Trial section for why no `CANCELLED` status is used
- Response `409`: trial already has 2 members (cannot cancel past this point)

### `POST /api/trials/{trialId}/ready`
- Request: `{ "memberId": uuid }`
- Response `200`: records this member's readiness; emits `MEMBER_READY`.
  If both members are now ready, trial moves to `STATEMENTS_PENDING` and a
  `TRIAL_STARTED` `SystemMessage` is emitted.

### `POST /api/trials/{trialId}/statements`
- Request: `{ "memberId": uuid, "content": string }`
- Response `200`: stores the statement. Response body never includes either
  statement's content unless both are now submitted — if both are
  submitted, trial moves to `REVEALED` and the response (and the WebSocket
  push, see below) includes both statements.
- Response `409`: this member already submitted a statement for this trial.

### `GET /api/trials/{trialId}`
Fetch current state (for initial load or reconnect-hydration).
- Response `200`: trial status, members, system messages, statements (only
  if revealed), chat transcript (only if revealed), verdict (if produced).

### `POST /api/trials/{trialId}/verdict-requests`
- Request: `{ "memberId": uuid }`
- Response `200`: `{ "verdictRequestId": uuid }`; emits
  `VERDICT_REQUESTED`/`VERDICT_CONSENT_PENDING`.
- Response `409`: a `PENDING` verdict request already exists, or trial is
  not yet `REVEALED`.

### `POST /api/trials/{trialId}/verdict-requests/{requestId}/consent`
- Request: `{ "memberId": uuid, "decision": "ACCEPT" | "DECLINE" }`
- On `ACCEPT`: calls the `VerdictJudge` port with both statements + the full
  chat transcript; on success, stores `Verdict`, moves trial to `JUDGED`,
  emits `VERDICT_PRODUCED`. On judge failure/timeout: returns an error,
  trial stays `REVEALED`, no automatic retry (member may re-issue a new
  verdict request manually).
- On `DECLINE`: request resolves to `DECLINED`; trial stays `REVEALED`.

## WebSocket (STOMP)

- **Connect**: `/ws`
- **Subscribe**: `/topic/trials/{trialId}` — receives, as they occur:
  `SystemMessage`s, the reveal event (both statements, once both
  submitted), `ChatMessage`s, and the final `Verdict`.
- **Send**: `/app/trials/{trialId}/chat.send` — `{ "memberId": uuid,
  "content": string }`. Server rejects (no-op + error frame) if the trial
  is not yet `REVEALED`.

All of the above are served by one running instance for this feature — no
cross-instance routing (see plan.md's Technical Context / research.md §7).
