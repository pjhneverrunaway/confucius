# Trial API Contract Changes

This refactor is internal-structure-only (spec.md FR-006) with six
externally observable changes: one endpoint removal and two response-
body removals eliminate content duplicated by the WebSocket transcript
feed; one standardizes error bodies; one adds request validation where
none existed before; one narrows two column widths accordingly. None
of the remaining endpoints change path, method, or status code for a
well-formed request.

## GET /api/trials/{trialId} — removed entirely

This endpoint (and `TrialStateResponse`/`MemberView`) no longer exists.
It returned:

```json
{
  "trialId": "...",
  "issueTitle": "...",
  "status": "REVEALED",
  "members": [...],
  "unreadCount": 0
}
```

(`statements` was already removed from this shape earlier in this same
refactor — see below — before the endpoint itself was removed on
further review.) Every field here — `status`, `members`, `unreadCount`
— is derivable from the same WebSocket transcript feed every other
piece of trial state already comes from (`MEMBER_JOINED`, `MEMBER_READY`,
`TRIAL_STARTED`, `STATEMENTS_REVEALED`, etc. carry status/membership
transitions as they happen); a client was never going to maintain two
separate state-sync paths — one polled/fetched over REST, one pushed
over WebSocket — for the same data. `TrialService.findOrThrow()`,
`TrialController`'s `TrialMemberRepository` dependency, and the
`TrialStateResponse`/`MemberView` DTOs are all deleted as dead code
following the endpoint's removal.

**Accepted gap (widened)**: there is currently no REST endpoint to
fetch *any* current or past trial state — not statement content (as
already noted below), and now not status/membership/unread-count
either. `TranscriptReader.readHistory(trialId)` exists and already
reads full ordered history from the `messageStore`, but no controller
calls it. A client that connects (or reconnects) without having
received every relevant WebSocket push since a trial started has no
REST fallback for any of this. Also gone with the endpoint: the
authorization check that rejected an authenticated member who wasn't
actually part of the given trial with 404 — there is no longer a
single-trial read endpoint for that check to guard. Accepted
deliberately, same reasoning as before: no frontend exists yet (001's
backend-only scope), so nothing currently depends on any of these
paths. A `GET` history/state endpoint backed by `TranscriptReader` (or
an initial-state WebSocket push on subscribe) is real, separate future
work, scoped as its own feature when a frontend actually needs it.

## POST /api/trials/{trialId}/statements

**Before** (`SubmitStatementResponse`):

```json
{
  "revealed": true,
  "statements": [
    { "memberId": "...", "content": "..." }
  ]
}
```

**After**: no response body (`ResponseEntity<Void>`, same pattern as
`join`/`cancel`/`ready`). Success/failure is conveyed by HTTP status
alone (200, or 404/409 — see below); statement content — for both the
`STATEMENT_SUBMITTED` (one submitted) and `STATEMENTS_REVEALED` (both
revealed) cases — is only ever delivered via the WebSocket transcript
feed. A frontend was never going to build UI state by reading a POST
response body instead of the transcript it already has to subscribe to
for every other system message, so returning the same content twice
(once here, once over the socket) had no consumer. Same removal logic
as `GET /api/trials/{trialId}`'s `statements` field above, extended to
this endpoint's response on review.

## Trial error responses (404 / 409)

**Before**: `TrialNotFoundException`/`TrialConflictException` were
plain `RuntimeException`s, mapped to a bodiless 404/409 by two
`@ExceptionHandler` methods living in `TrialController` itself —
duplicating a mapping mechanism (`platform/web/ApiException` +
`GlobalExceptionHandler`) the `auth` module already uses for its own
domain exceptions (`EmailAlreadyRegisteredException`,
`MemberAlreadyVerifiedException`, `VerificationCodeInvalidException`).

**After**: both now extend `ApiException`
(`trial/service/trial/exception/TrialNotFoundException.java`,
`TrialConflictException.java`), handled generically by the existing
`GlobalExceptionHandler` — no per-controller `@ExceptionHandler` left in
`TrialController`. Status codes are unchanged (404, 409); the response
body changes from empty to `ErrorResponse` carrying a stable error code:

```json
// 404, was empty, now:
{ "error": "TRIAL_NOT_FOUND" }

// 409, was empty, now:
{ "error": "TRIAL_CONFLICT" }
```

`TRIAL_CONFLICT` is shared across every `TrialConflictException` call
site (seating limit, one-ongoing-trial rule, duplicate statement
submission) — same as before, only the message text (log-only, never
sent to the client) varied per call site; the error code sent to the
client was never differentiated and still isn't.

## Request validation (new)

**Before**: `CreateTrialRequest`, `JoinTrialRequest`, and
`SubmitStatementRequest` had zero Bean Validation annotations — a
blank `issueTitle`/`nickname`/`content`, or a title/nickname longer
than the `VARCHAR(255)` columns they're persisted into
(`001-foundational-trial-tables.sql`), would either silently persist a
blank value or fail at the database with a generic 500, never a
client-actionable 400.

**After**: `issueTitle` gets `@NotBlank @Size(max = 50)`, `nickname`
gets `@NotBlank @Size(max = 16)` (both revised on further review, see
"Column width narrowing" below — originally `@Size(max = 255)`,
matching the columns' original, unreasoned `VARCHAR(255)` default);
`content` gets `@NotBlank` only (its `statement.content` column is
unbounded `TEXT`, so no `@Size`). Every `@RequestBody` parameter in
`TrialController` is now `@Valid`. A blank or oversized field now
yields the same `400 VALIDATION_FAILED` `auth/web/dto/`'s request DTOs
already produce (`GlobalExceptionHandler.handleValidation()`) — this is
a new, previously-impossible 400 response for input that used to
either pass through or 500, matching the one validation convention
`auth` already established rather than leaving `trial` as the one
module without it.

## Column width narrowing (new)

**Before**: `trial.issue_title` and `trial_member.nickname` were both
`VARCHAR(255)` — the generic default from `001-trial-lifecycle`'s
foundational migration, never a reasoned limit.

**After**: `issue_title` is `VARCHAR(50)`, `nickname` is `VARCHAR(16)`
(`005-code-structure-refactor/001-narrow-issue-title-and-nickname.sql`).
No path/method/status-code change; a title or nickname longer than the
new limit now fails Bean Validation (400) before ever reaching the
database, instead of being silently truncated or accepted at 255
characters.
