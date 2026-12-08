# Quickstart: Trial Lifecycle

Validation guide for the end-to-end flow. Single instance, no Kafka/CDC —
see `research.md` §7 for what's intentionally not here yet.

## Prerequisites

- JDK 17
- Docker (for Postgres)

## Setup

```bash
docker compose up -d postgres

# Applies all changesets — research.md §5: Liquibase is only ever run via
# the official Docker image/CLI, never auto-run by Spring Boot. The
# container fetches its own Postgres JDBC driver on startup, so no other
# setup step is needed.
docker compose run --rm liquibase

./gradlew bootRun
```

## Validation scenario (mirrors spec.md's acceptance scenarios)

1. **Create trial** (User Story 1, Scenario 1):
   ```bash
   curl -X POST localhost:8080/api/trials \
     -H 'Content-Type: application/json' \
     -d '{"issueTitle":"Who forgot the anniversary","nickname":"A","memberId":"<uuid>"}'
   ```
   Expect `201` with `trialId` and `inviteLink`.

2. **Join** (User Story 1, Scenario 2):
   ```bash
   curl -X POST localhost:8080/api/trials/{trialId}/join \
     -H 'Content-Type: application/json' -d '{"nickname":"B","memberId":"<uuid>"}'
   ```
   Expect `200` with `memberId`. A third join attempt should return `409`
   (Scenario 3).

3. **Ready confirmation** (User Story 2, Scenario 1): both members call
   `POST /api/trials/{trialId}/ready`. After the second call, expect a
   `TRIAL_STARTED` system message delivered via WebSocket to subscribers of
   `/topic/trials/{trialId}`.

4. **Submit statements** (User Story 2, Scenarios 2–3): both members call
   `POST /api/trials/{trialId}/statements`. Verify via `GET
   /api/trials/{trialId}` that after only one submission, no statement
   content is visible; after both, both are visible and trial status is
   `REVEALED`.

5. **Free chat** (User Story 4): after reveal, send via STOMP `/app/trials/
   {trialId}/chat.send`; verify the other member's subscription receives it.

6. **Verdict request & consent** (User Story 3): one member calls `POST
   .../verdict-requests`; the other calls `.../verdict-requests/{id}/
   consent` with `ACCEPT`. Since `VerdictJudge` has no concrete
   implementation in this feature, expect this call to surface a clear
   "not yet implemented" error rather than a produced verdict — this
   confirms the mutual-consent gate works correctly up to the judge
   boundary, which is exactly this feature's scope (see plan.md).

7. **Cancel path** (User Story 1, Scenario 4): create a second trial, don't
   join it, call `POST /api/trials/{trialId}/cancel` as the creator; verify
   the invite link now returns `404` on join (the trial row is gone, same
   as if it had never existed).

## What this quickstart deliberately does not cover

Outbox/CDC delivery guarantees, multi-instance routing, and a real AI
judge call — all deferred to later features per `research.md` §7.
