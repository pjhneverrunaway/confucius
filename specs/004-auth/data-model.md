# Data Model: Member Authentication

## Member

The real, authenticated account behind what used to be a bare,
client-supplied `memberId`. `Member.id` occupies the same UUID space
`TrialMember`/`Statement` already key off (FR-015, research.md §11), so
it's a real FK target for them going forward — but it is **freshly
server-generated at registration**, not adopted from any pre-existing
client-held `memberId` value. There is no continuity guarantee with
*pre*-registration anonymous activity (spec.md Assumptions — no such data
exists yet, the service hasn't launched); the guarantee this feature
actually provides is that, from the moment of registration onward, a
member's `Member.id` is the one stable identifier for all their trial
history — it never splits into a second identity afterward.

| Field | Type | Notes |
| --- | --- | --- |
| id | UUID | PK, server-generated at registration (not client-supplied, unlike pre-auth `memberId` — see spec.md Assumptions) |
| email | String | unique, not null |
| passwordHash | String | BCrypt, not null |
| verifiedAt | timestamp, nullable | null = unverified; set once on successful verification, never cleared afterward |
| verificationCode | String(6), nullable | current one-time numeric code; null once verified or never-yet-issued-again |
| verificationCodeExpiresAt | timestamp, nullable | 15 minutes after issue; a resend overwrites both this and `verificationCode` together |
| credit | int | NOT NULL DEFAULT 0 — reserved for a future judgment-request quota (FR-016); nothing in this feature grants, spends, or checks it |
| lastAwardedAt | timestamp, nullable | reserved alongside `credit`; null until some future feature ever grants credit |

**Constraints**:
- `email` is unique — a duplicate registration attempt is rejected (FR-002).
- Login is rejected while `verifiedAt IS NULL` (FR-009), via
  `UserDetails.isEnabled()` (research.md §3) — not a separate query-time
  check.
- A verification attempt only succeeds against the current
  `verificationCode`, before `verificationCodeExpiresAt`, and a wrong
  guess does not clear/invalidate the correct one (FR-006).

**Relationships**: `trial_member.member_id` and `statement.member_id` both
carry a real FK to `Member.id` as of this feature (research.md §11) — no
change to either entity's own shape, just the constraint.

## Session (not a JPA entity)

The authenticated HTTP login session. Not modeled as an application table
— it's Spring Session's own Redis-backed session record, indexed by
principal name (`Member.id`) so at most one can be active per member
(FR-011, research.md §4). Listed here because spec.md names it as a Key
Entity, not because it has a schema of its own.

## Chat Connection (not persisted at all)

The live WebSocket connection representing a member being present in a
trial's chat. Exists only as in-process state — two local maps inside
`SingleSessionWebSocketHandlerDecoratorFactory` (`memberId -> session`,
`httpSessionId -> session`, research.md §5/§6) — never written to
Postgres or Redis. At most one is active per member (FR-012); it's
replaced the moment a newer one is established for the same member, and
it's torn down if the Session it belongs to ends (FR-013).

## Verification Code (not a separate entity)

Deliberately *not* modeled as its own table — see research.md §7. It's
just the `verificationCode`/`verificationCodeExpiresAt` pair on `Member`
above, included here only because spec.md lists it as a Key Entity in its
own right.
