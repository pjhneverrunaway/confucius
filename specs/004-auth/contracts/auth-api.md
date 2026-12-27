# API Contract: Member Authentication

New REST surface for registration/verification/login, plus changes to
existing endpoints that previously trusted a client-supplied `memberId`.

## New: `/api/auth/**`

### `POST /api/auth/register`
- Request: `{ "email": string, "password": string }`
- Response `201`: empty body. Creates an unverified `Member` and sends a
  6-digit verification code to `email`.
- Response `409`: `email` is already registered (FR-002).

### `POST /api/auth/verify`
- Request: `{ "email": string, "code": string }`
- Response `200`: account becomes verified, and the response establishes
  an active session immediately (FR-007) — no separate login call needed.
- Response `400`: code doesn't match, or has expired (FR-006). The
  existing code is not invalidated by a wrong guess.
- Response `409`: account is already verified — nothing to do.

### `POST /api/auth/resend`
- Request: `{ "email": string }`
- Response `200`: a new code is generated and sent, invalidating the
  previous one (FR-005).
- Response `409`: account is already verified.

### `POST /api/auth/login`
- Request: `{ "email": string, "password": string }`
- Response `200`: establishes an active session (FR-008).
- Response `401`: unknown email or wrong password — generic message, does
  not reveal which (FR-010).
- Response `403` (`EMAIL_NOT_VERIFIED`): credentials are correct but the
  account hasn't completed verification yet (FR-009) — distinguishable
  from `401` specifically so the client can offer "resend code" instead of
  "try your password again."

### `POST /api/auth/logout`
- Response `200`: ends the caller's current session.

## Changed: existing endpoints drop client-supplied `memberId`

Every request below previously included a `memberId` field supplied by
the client. As of this feature, that field is removed — the server derives
the member from the authenticated session/principal instead (research.md
§10). All of these now require an active session; an unauthenticated
request gets `401`.

- `POST /api/trials` — request becomes `{ "issueTitle": string, "nickname": string }`
- `POST /api/trials/{trialId}/join` — request becomes `{ "nickname": string }`
- `POST /api/trials/{trialId}/ready` — request becomes empty body
- `POST /api/trials/{trialId}/statements` — request becomes `{ "content": string }`
- `GET /api/trials/{trialId}` — `memberId` query parameter removed; the
  requesting member comes from the session instead
- `SEND /app/trials/{trialId}/read` (STOMP) — payload becomes `{ "seq": long }`;
  `memberId` comes from the STOMP frame's authenticated `Principal`
  instead of the payload

No other change to these endpoints' behavior, status codes, or response
shapes.
