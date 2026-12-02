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
(table `trial_member`), not `Member`, to keep this per-trial-only record
distinct from the platform-wide `Account`/identity entity a future
Account & Session feature will introduce. Referred to as `memberId` in
foreign keys elsewhere in this document.

| Field | Type | Notes |
| --- | --- | --- |
| id | UUID | PK |
| trialId | UUID | FK → Trial |
| nickname | String | trial-scoped, not a platform identity |
| role | enum (`CREATOR`, `INVITEE`) | |
| readyAt | timestamp, nullable | set on readiness confirmation |
| joinedAt | timestamp | |

**Constraint**: at most 2 `TrialMember` rows per `trialId` (enforced at the
service layer before insert, inside the same transaction as the insert).

## Statement

A member's structured account of the situation — distinct from chat.

| Field | Type | Notes |
| --- | --- | --- |
| id | UUID | PK |
| trialId | UUID | FK → Trial |
| memberId | UUID | FK → TrialMember |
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
| trialId | UUID | FK → Trial |
| seq | BIGINT | per-`trialId` monotonic, DB-assigned at insert; unique on `(trialId, seq)` — same ordering rationale as `SystemMessage.seq` |
| memberId | UUID | FK → TrialMember |
| content | text | |
| sentAt | timestamp | |

## VerdictRequest

A pending mutual-consent poll for producing a verdict.

| Field | Type | Notes |
| --- | --- | --- |
| id | UUID | PK |
| trialId | UUID | FK → Trial |
| requestedByMemberId | UUID | FK → TrialMember |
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
