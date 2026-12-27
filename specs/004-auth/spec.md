# Feature Specification: Member Authentication

**Feature Branch**: `004-auth`

**Created**: 2026-12-15

**Status**: Draft

**Input**: User description: "Email+password authentication with mandatory email verification, a real Member identity (continuing the existing anonymous member identifier so trial history isn't lost), enforcement of at most one active login session per member and at most one active chat connection per member, and credit/reward-timestamp fields reserved on the Member record for a future judgment-request quota — without wiring up that quota's actual behavior yet. OAuth, account deletion, password reset, and further security hardening are explicitly out of scope."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Register and verify an account (Priority: P1)

A prospective member signs up with an email address and password, receives a one-time verification code by email, and submits it to activate their account. This is the entry gate for everything else in this feature — no other story is reachable without it.

**Why this priority**: Without a verified identity, there is no real member to log in, protect with single-session enforcement, or eventually grant credit to. It's the foundation the rest of the feature depends on.

**Independent Test**: Can be fully tested by submitting the registration form with a new email/password, retrieving the code sent to that email, and submitting it — delivering a verified, usable account with no other part of the system involved.

**Acceptance Scenarios**:

1. **Given** no existing account for an email address, **When** a prospective member registers with that email and a password, **Then** an account is created in an unverified state and a one-time verification code is sent to that email.
2. **Given** an unverified account with a valid, unexpired verification code, **When** the member submits that code, **Then** the account becomes verified and the member is immediately signed in without a separate login step.
3. **Given** an unverified account whose verification code has expired, **When** the member requests a new code, **Then** a new code is sent and the previous code no longer works.
4. **Given** an email address that is already registered, **When** someone attempts to register with that same email again, **Then** the registration is rejected and no second account is created.

---

### User Story 2 - Log in with a single active session (Priority: P2)

A verified member logs in with their email and password. If they log in again from a different device or browser, their earlier session ends automatically — at most one login session is ever active per member.

**Why this priority**: Real login is what makes identity trustworthy going forward (distinct from today's self-asserted, spoofable identifier), and single-session enforcement is the behavior that gives that identity real meaning rather than something share-able across devices at once.

**Independent Test**: Can be fully tested by logging in as a verified member on one device, then logging in again on a second device, and observing that the first device's session has ended — deliverable and verifiable without involving chat at all.

**Acceptance Scenarios**:

1. **Given** a verified account, **When** the member logs in with the correct email and password, **Then** they are granted an active session.
2. **Given** an unverified account, **When** someone attempts to log in with its correct email and password, **Then** login is rejected and the member is told the reason is an unverified email, not incorrect credentials.
3. **Given** a member with an active session on device A, **When** that same member logs in on device B, **Then** device A's session ends and device B's session becomes the sole active one.
4. **Given** a login attempt with an email that isn't registered, or a registered email with the wrong password, **Then** login is rejected with a generic invalid-credentials message.

---

### User Story 3 - Single active chat connection per member (Priority: P3)

While a member is signed in, they may have at most one active chat connection at a time. Opening chat from a second device, browser, or tab ends the earlier chat connection. If a member's login session itself ends (because they logged in elsewhere, per Story 2), any chat connection tied to that session ends too.

**Why this priority**: This closes the loop between "one person, one login" and "one person, one live presence in their trial" — without it, a member could still end up with two simultaneously active views into the same trial even though only one login session is supposed to exist.

**Independent Test**: Can be fully tested by having a signed-in member open chat on one device, then open chat again on a second device (or a second tab), and observing that the first chat connection ends — and separately, by logging in elsewhere and observing any previously open chat connection also ends.

**Acceptance Scenarios**:

1. **Given** a member with an active chat connection on device A, **When** the same member opens chat on device B, **Then** device A's chat connection ends and device B's becomes the sole active one.
2. **Given** a member with an active chat connection tied to their current login session, **When** that login session ends because they logged in elsewhere, **Then** the chat connection also ends.
3. **Given** a member whose chat connection was just ended because of a newer connection or a session replacement, **When** they look at the device that got disconnected, **Then** they can tell it was ended because of activity elsewhere, not a silent failure.

---

### Edge Cases

- What happens if a member requests a new verification code for an email that's already verified? The request is rejected — there is nothing left to verify.
- What happens if a member submits a verification code that doesn't match what was sent? The attempt is rejected and the account remains unverified; the existing code is not consumed or invalidated by a wrong guess.
- What happens if a member's chat connection drops unexpectedly (network loss) rather than being replaced by a new one? That is not an "ended by replacement" case — the existing per-trial chat/session lifecycle already handles ordinary disconnects.
- What happens to a member's trial history from *before* they registered, if any exists? Not a concern this feature needs to solve — see Assumptions; no anonymous trial data is expected to exist before this feature ships. From the moment of registration onward, though, the member's `Member` identity is the single, stable identifier for all their trial history (past and ongoing trials, statements, messages, read state) — it never splits into a second, disconnected identity again.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST allow a prospective member to register with an email address and a password.
- **FR-002**: System MUST reject registration if the email address is already registered.
- **FR-003**: System MUST send a one-time verification code to the email address at registration time, and MUST NOT grant an active, usable account until that code is confirmed.
- **FR-004**: Verification codes MUST expire a fixed, short time after being issued (see Assumptions for the default).
- **FR-005**: System MUST allow a member to request a new verification code, which invalidates any previously issued code for that account.
- **FR-006**: System MUST reject a verification attempt whose submitted code does not match the current, unexpired code for that account, without invalidating the correct code.
- **FR-007**: Successfully verifying an account MUST immediately grant that member an active login session, with no separate login step required.
- **FR-008**: System MUST allow a verified member to log in using their email and password.
- **FR-009**: System MUST reject login for an account that has not completed email verification, and MUST communicate that the reason is an unverified email rather than incorrect credentials.
- **FR-010**: System MUST reject login for incorrect credentials (unknown email, or known email with wrong password) with a generic invalid-credentials message that does not reveal which part was wrong.
- **FR-011**: System MUST permit at most one active login session per member; logging in on a new device/browser MUST end any previously active session for that same member.
- **FR-012**: System MUST permit at most one active chat connection per member; opening chat on a new device/browser/tab MUST end any previously active chat connection for that same member.
- **FR-013**: Ending a member's login session (per FR-011) MUST also end any active chat connection tied to that session.
- **FR-014**: A member whose session or chat connection is ended due to replacement by a newer one elsewhere MUST be able to tell that this is what happened, as distinct from an ordinary disconnect or failure.
- **FR-015**: Once a member registers, their `Member` identity MUST remain the single, stable identifier for all their trial history from that point forward — it MUST NOT split into a second, disconnected identity later. (Carrying over any *pre*-registration anonymous history is explicitly not required — see Assumptions.)
- **FR-016**: System MUST record, per member, a credit balance and the timestamp credit was last granted, in preparation for a future judgment-request quota — this feature does not grant, spend, or otherwise enforce that balance.

### Key Entities

- **Member**: A registered individual. Identified by a persistent identifier in the same UUID space `TrialMember`/`Statement` already key off — this feature is what gives that identifier a real, authenticated account behind it, stable from the moment of registration onward. Carries an email address, a password, a verification status, and a credit balance plus last-granted timestamp reserved for future quota enforcement.
- **Verification Code**: A short-lived, single-use code tied to one Member's registration, sent to their email and used to confirm they control that address before the account becomes usable.
- **Session**: The authenticated connection representing a Member being logged in. At most one is active per Member at any time; a new one replaces the previous.
- **Chat Connection**: The live connection representing a Member being present in a trial's chat. At most one is active per Member at any time; a new one replaces the previous, and it's also ended when the Session it belongs to ends.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A new member can go from submitting registration to being verified and signed in, including retrieving and submitting the emailed code, in under 2 minutes under normal conditions.
- **SC-002**: 100% of login attempts against unverified accounts are rejected with a reason that tells the member what to do next (verify or resend), rather than a generic failure.
- **SC-003**: When a member logs in from a second device, the first device's session is no longer usable within 10 seconds.
- **SC-004**: When a member opens chat from a second device or tab, the first device's chat connection is ended within 5 seconds.
- **SC-005**: Zero duplicate accounts can ever exist for the same email address.
- **SC-006**: 100% of a member's trial history from the moment they register onward remains attributed to that one, stable `Member` identity, with no gaps or loss.

## Assumptions

- Verification codes expire 15 minutes after being issued; requesting a new one invalidates the old one immediately.
- A minimum password length of 8 characters is a reasonable baseline for this phase; stronger password policy (complexity rules, breach-list checks) and rate-limiting abuse protections are deferred to a later, dedicated security-hardening pass the team already intends to do before this feature is treated as complete.
- OAuth sign-in (e.g. Google, Kakao), account deletion, and password-reset are explicitly out of scope for this feature and will be addressed as separate, later features.
- No anonymous trial data exists prior to this feature shipping (the service hasn't launched yet) — continuity of any pre-registration anonymous history is explicitly not a requirement this feature needs to satisfy. `Member.id` is freshly server-generated at registration rather than adopted from any pre-existing client-held identifier.
- The credit balance and last-granted timestamp are introduced now purely so the Member record doesn't need a schema change later; no behavior that grants, spends, or gates on that balance is part of this feature — it depends on the judgment/verdict flow, which doesn't exist yet.
- How a replaced session or chat connection is surfaced to the affected device (e.g. a specific notice vs. simply going unresponsive) is a presentation detail to be settled during planning, not a business requirement here.
