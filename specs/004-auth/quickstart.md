# Quickstart: Member Authentication

Validation guide for registration/verification, login with single-session
enforcement, and single-WS-connection enforcement.

## Prerequisites

- JDK 17
- Docker (for Postgres + Redis; Kafka/Connect only needed if also
  exercising 001–003's chat flows)
- A Gmail account with an app password generated, exported as
  `GMAIL_USERNAME` / `GMAIL_APP_PASSWORD` — or skip real mail entirely and
  read the code straight from the app log in dev (see Setup)

## Setup

```bash
docker compose up -d postgres redis
docker compose run --rm liquibase
GMAIL_USERNAME=... GMAIL_APP_PASSWORD=... ./gradlew bootRun
```

## Validation scenarios (mirror spec.md's acceptance scenarios)

1. **Register and verify** (User Story 1, Scenarios 1–2):
   `POST /api/auth/register {"email":"a@example.com","password":"password123"}`
   → `201`. Check `a@example.com`'s inbox for the 6-digit code, then
   `POST /api/auth/verify {"email":"a@example.com","code":"<code>"}` →
   `200`, with an active session now established (check the response's
   session cookie, or immediately call an authenticated endpoint like
   `GET /api/trials/{trialId}` and confirm it isn't rejected).

2. **Duplicate email rejected** (Scenario 4): register the same email
   again → `409`.

3. **Expired/resent code** (Scenario 3): wait past 15 minutes (or just
   use a wrong code once to confirm it doesn't consume the real one),
   then `POST /api/auth/resend {"email":"a@example.com"}`, confirm the
   old code no longer verifies and the new one does.

4. **Unverified login rejected with a distinguishable reason** (Story 2,
   Scenario 2): register a second account and attempt
   `POST /api/auth/login` before verifying it → `403 EMAIL_NOT_VERIFIED`,
   not a generic `401`.

5. **Single HTTP session per member** (Story 2, Scenario 3): log in as
   the verified member from one client (device A), note the session is
   active (e.g. `GET /api/trials/{trialId}` succeeds). Log in again as
   the same member from a second client (device B). Re-check device A's
   session — it's no longer accepted.

6. **Single WS connection per member** (Story 3, Scenario 1): with the
   member logged in, open a WebSocket to `/ws` and subscribe to a trial's
   topic from device A. Open a second WS connection for the same member
   (device B). Device A's socket receives a `/queue/session-replaced`
   message and is then closed.

7. **Ending the session ends the chat connection too** (Story 3,
   Scenario 2): with device A holding an open WS connection, log in again
   from device B (per step 5). Confirm device A's WS connection closes
   even though device A never opened a new one itself — this is the
   `HttpSessionDestroyedEvent`-driven path (research.md §6), not the
   new-connection-replaces-old path from step 6.

8. **Existing trial endpoints no longer trust a client-supplied memberId**
   (research.md §10): attempt `POST /api/trials` with a `memberId` field
   in the body — confirm it's ignored/rejected by the request shape, and
   that the trial is created under the caller's authenticated identity
   instead. Attempt the same call with no session at all → `401`.
