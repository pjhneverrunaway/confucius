# Data Model: Trial Lifecycle

## Trial

The central case/dispute record.

| Field | Type | Notes |
| --- | --- | --- |
| id | UUID | PK |
| issueTitle | String | provided at creation |
| status | enum | see State Machine below |
| inviteToken | String | unique, used in the invite link |
| createdAt | timestamp | |

**Relationships**: has exactly 0–2 `TrialMember`s, 0–2 `Statement`s, many
`SystemMessage`s, many `ChatMessage`s, 0–1 `VerdictRequest`, 0–1 `Verdict`.

### State Machine

```
WAITING_FOR_SECOND_MEMBER --(2nd member joins)--> WAITING_FOR_READY
WAITING_FOR_READY --(both members ready)--> STATEMENTS_PENDING
STATEMENTS_PENDING --(both statements submitted)--> REVEALED
REVEALED --(verdict request + mutual consent)--> JUDGED   [terminal]
```

No transition moves backward. `REVEALED` is also where free-argument chat
is allowed (FR requires reveal before chat). A pending verdict request that
is declined or unanswered does not change `status` — the trial remains
`REVEALED` (free argument / further requests remain possible).

**Cancel (FR-017) is not a status.** It only applies while
`WAITING_FOR_SECOND_MEMBER` (before any second member exists), and at that
point the only data in existence is this `Trial` row, the creator's single
`TrialMember` row, and its `MEMBER_JOINED` system message — nothing worth
preserving a tombstone for. Cancel performs a **hard delete** of the
`Trial` row, cascading to that one `TrialMember` and its system message(s).
A deleted trial is simply not found afterward, which already satisfies "the
invite link becomes invalid" — no separate `CANCELLED` status or
`cancelledAt` column is needed. (Deleting/closing a trial *after* both
members have joined is a different, harder problem — reconciling real
statement/chat data — and is explicitly not covered by FR-017 or this
spec.)

## TrialMember

A participant inside exactly one trial. Deliberately named `TrialMember`
(table `trial_member`), not `Member`, to keep this record distinct from the
platform-wide `Account`/identity entity a future Account & Session feature
will introduce. `memberId` is a client-generated UUID with no login/
credentials/server-issued session behind it today — but it is deliberately
the *same identifier space* that future Account's `id` will use: once
Account & Session exists, today's `memberId` values become real Account
ids directly, no migration/backfill needed to link existing `TrialMember`
rows to accounts. For now it exists only to answer "is this the same
member as before" across trials, for FR-019's one-ongoing-trial rule.

**Key**: composite `(trialId, memberId)` — there is no separate surrogate
`id`. `memberId` is not unique per row on its own (the same member has one
row per trial, across however many trials they've been in over time); the
pair is.

| Field | Type | Notes |
| --- | --- | --- |
| trialId | UUID | FK → Trial, part of PK |
| memberId | UUID | client-supplied, part of PK — see FR-019 |
| nickname | String | trial-scoped display name, not a platform identity |
| role | enum (`CREATOR`, `INVITEE`) | |
| readyAt | timestamp, nullable | set on readiness confirmation |
| joinedAt | timestamp | |

**Constraints**:
- at most 2 `TrialMember` rows per `trialId` (enforced at the service layer
  before insert, inside the same transaction as the insert).
- a given `memberId` may have at most one row whose `Trial.status <>
  JUDGED` at a time (FR-019) — checked before both create and join, via a
  join against `Trial.status` (no separate column needed; cancelled trials
  are hard-deleted and so never block, per the Cancel note above).

## Statement

A member's structured account of the situation — distinct from chat.

| Field | Type | Notes |
| --- | --- | --- |
| id | UUID | PK |
| trialId | UUID | FK → Trial; FK (trialId, memberId) → TrialMember |
| memberId | UUID | FK (trialId, memberId) → TrialMember's composite key |
| content | text | |
| submittedAt | timestamp | |

**Constraint**: exactly one `Statement` per `(trialId, memberId)`. Neither
statement is readable by either member via any API until both rows exist
for that `trialId` (enforced at the service/query layer, not just the
client).

## SystemMessage

An automated, trial-scoped announcement — distinct from statements and
chat.

| Field | Type | Notes |
| --- | --- | --- |
| id | UUID | PK |
| trialId | UUID | FK → Trial |
| seq | BIGINT | per-`trialId` monotonic, DB-assigned at insert; unique on `(trialId, seq)` — ordering must not rely on `id` (UUID, not time-ordered) or `createdAt` (clock-skew/tie risk) |
| type | enum (`MEMBER_JOINED`, `MEMBER_READY`, `TRIAL_STARTED`, `VERDICT_REQUESTED`, `VERDICT_CONSENT_PENDING`, `VERDICT_PRODUCED`, ...) | |
| payload | JSON | type-specific detail (e.g. which member) |
| createdAt | timestamp | |

## ChatMessage

Ordinary free-argument chat, only possible after `REVEALED`.

| Field | Type | Notes |
| --- | --- | --- |
| id | UUID | PK |
| trialId | UUID | FK → Trial; FK (trialId, memberId) → TrialMember |
| seq | BIGINT | per-`trialId` monotonic, DB-assigned at insert; unique on `(trialId, seq)` — same ordering rationale as `SystemMessage.seq` |
| memberId | UUID | FK (trialId, memberId) → TrialMember's composite key |
| content | text | |
| sentAt | timestamp | |

## VerdictRequest

A pending mutual-consent poll for producing a verdict.

| Field | Type | Notes |
| --- | --- | --- |
| id | UUID | PK |
| trialId | UUID | FK → Trial; FK (trialId, requestedByMemberId) → TrialMember |
| requestedByMemberId | UUID | FK (trialId, requestedByMemberId) → TrialMember's composite key |
| consentStatus | enum (`PENDING`, `CONSENTED`, `DECLINED`) | |
| requestedAt | timestamp | |
| respondedAt | timestamp, nullable | |

**Constraint**: a trial may have at most one `VerdictRequest` with
`consentStatus = PENDING` at a time. A new request may be issued again
after a prior one resolves to `DECLINED` (per spec.md edge case: decline/
no-response leaves the trial open for further discussion/requests).

## Verdict

The AI judge's decision — produced once from the trial's full case history.

| Field | Type | Notes |
| --- | --- | --- |
| id | UUID | PK |
| trialId | UUID | FK → Trial (unique — one verdict per trial) |
| decision | text | who is more at fault |
| reasoning | text | |
| producedAt | timestamp | |

Produced by calling the `VerdictJudge` port (interface only in this
feature — see plan.md/research.md) with both `Statement`s and the full
`ChatMessage` transcript for the trial. On failure/timeout, no `Verdict` row
is written; the error is surfaced to both members and either may retry the
request manually (FR-018 — no automatic retry).
