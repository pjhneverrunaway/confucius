# Feature Specification: Trial Lifecycle

**Feature Branch**: `001-trial-lifecycle`

**Created**: 2026-11-27

**Status**: Draft

**Input**: User description: "Core Flow from wiki/System Blueprint.md — a member creates a trial (issue title + nickname), an invited member joins via link (bringing the trial to exactly two members), both confirm readiness, each submits a statement of the situation, statements are revealed to both and they move into free argument chat, either party can request a verdict which requires the other's mutual consent, and the AI judge then returns a decision on who is more at fault and why."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Create Trial & Join (Priority: P1)

A member creates a trial by providing an issue title and a nickname to use
inside that trial's chat, and receives a shareable invite link. The invited
member opens the link, provides their own nickname, and joins — bringing the
trial to exactly two members. A system message announces each member's entry.

**Why this priority**: Nothing else in the product can happen without a trial
existing and both parties present in it. This is the foundation every other
story builds on.

**Independent Test**: Can be fully tested by creating a trial, sharing the
invite link, having a second user join through it, and verifying the trial now
has exactly two members with join system-messages recorded — delivers value by
proving two strangers/partners can actually get into a shared room together.

**Acceptance Scenarios**:

1. **Given** no existing trial, **When** a member submits an issue title and a
   nickname, **Then** a new trial is created with that member as its first
   member, and an invite link is generated.
2. **Given** a trial with one member waiting, **When** the invited member opens
   the invite link and submits their own nickname, **Then** they become the
   trial's second member and a system message announces their entry.
3. **Given** a trial that already has two members, **When** a third person
   opens the same invite link, **Then** the system rejects the join attempt.
4. **Given** a trial with only one member still waiting for the second to
   join, **When** the creator cancels the trial, **Then** the trial is closed
   and its invite link becomes invalid.

---

### User Story 2 - Readiness Confirmation & Statement Submission (Priority: P1)

Once both seats are filled, a system message asks both members to confirm
readiness. Each individual ready press is announced via its own system
message. Once both are ready, a system message announces the trial is
starting and asks each member to submit their own statement of the situation
through a dedicated dialog. A statement is a distinct concept from an ordinary
chat message — it is the primary structured input to the eventual AI verdict.

**Why this priority**: The statements are the core evidentiary input the
entire judging flow depends on; without them there is nothing for an AI judge
to evaluate later.

**Independent Test**: Given a trial already at two members (Story 1), can be
tested by having both members press ready and submit statements, and verifying
both statements are recorded as a distinct data type from chat messages.

**Acceptance Scenarios**:

1. **Given** a trial with exactly two members, **When** both members press the
   ready button, **Then** a system message announces the trial is starting and
   prompts both members to submit a statement.
2. **Given** a trial that has started, **When** a member submits their
   statement through the statement dialog, **Then** the statement is stored as
   a statement record, not as a chat message.
3. **Given** only one of the two members has submitted a statement, **When**
   the other member has not yet submitted theirs, **Then** neither statement is
   revealed to either member yet.

---

### User Story 3 - Verdict Request & AI Verdict (Priority: P1)

Either member can request a verdict. This starts a lightweight poll; if the
other member agrees, the trial proceeds to judgment. The full case history
(both statements, plus whatever chat transcript exists at that point) is sent
to the AI judge, which returns a decision on who is more at fault and why.

**Why this priority**: Delivering an AI judgment is the entire reason this
product exists — a trial that can be created and discussed but never judged
delivers no value.

**Independent Test**: Given a trial with both statements already submitted
(Story 2), can be tested end-to-end by having one member request a verdict,
the other member consenting, and verifying an AI verdict is produced referencing
both statements.

**Acceptance Scenarios**:

1. **Given** both statements have been submitted, **When** one member issues a
   verdict request, **Then** the other member is asked to consent via a poll.
2. **Given** a pending verdict request, **When** the other member declines or
   does not respond, **Then** the trial remains open for further discussion and
   no verdict is produced.
3. **Given** both members have consented to a verdict request, **When** the
   request is finalized, **Then** the full case history is sent to the AI judge
   and a verdict (decision + reasoning) is returned and shown to both members.

---

### User Story 4 - Reveal & Free Argument (Priority: P2)

Once both statements are submitted, both become visible to both members, and
the two move into open, unstructured chat about each other's statements.

**Why this priority**: This is valuable context-building before judgment, but
a minimal end-to-end flow (statements straight to verdict) is already usable
without it — so it is prioritized below the stories that make up that minimal
flow.

**Independent Test**: Given a trial where both statements have been submitted
(Story 2), can be tested by verifying both statements become visible to both
members, and that both members can exchange ordinary chat messages afterward.

**Acceptance Scenarios**:

1. **Given** both statements have just been submitted, **When** the second
   statement is submitted, **Then** both statements become visible to both
   members simultaneously.
2. **Given** both statements are revealed, **When** either member sends a chat
   message, **Then** the other member receives it as an ordinary chat message,
   distinct from a statement.

---

### Edge Cases

- What happens when a third person opens an invite link after the trial
  already has two members? → join attempt is rejected (see Story 1, Scenario 3).
- What happens when a member presses ready but the other member never does? →
  trial remains in the waiting-for-ready state indefinitely; no statement
  prompt is sent until both are ready.
- What happens when one member requests a verdict but the other never
  responds to the consent poll? → no verdict is produced; free argument (or
  waiting) continues (see Story 3, Scenario 2).
- What happens if the AI judge call fails or times out? → the failure is
  surfaced to both members as an error; either member can manually retry the
  verdict request (no automatic retry).
- What happens to a trial where the invited member never joins at all? → the
  creator can cancel the trial while it is still waiting for a second member,
  which closes the trial and invalidates its invite link.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST allow a member to create a trial by providing an
  issue title and a nickname for that trial.
- **FR-002**: System MUST generate a shareable invite link for every newly
  created trial.
- **FR-003**: System MUST allow exactly one invited member to join a trial via
  its invite link, providing their own nickname on entry.
- **FR-004**: System MUST reject any join attempt on a trial that already has
  two members.
- **FR-005**: System MUST emit a system message each time a member enters a
  trial (on creation for the creator, on join for the invitee).
- **FR-006**: System MUST only prompt both members to confirm readiness once
  the trial has exactly two members.
- **FR-007**: System MUST emit a system message for each individual member's
  readiness confirmation.
- **FR-008**: System MUST prompt both members to submit a statement only after
  both have confirmed readiness.
- **FR-009**: System MUST store statements as a data type distinct from chat
  messages.
- **FR-010**: System MUST withhold both statements from both members until
  both statements have been submitted.
- **FR-011**: System MUST reveal both statements to both members as soon as
  the second statement is submitted.
- **FR-012**: System MUST allow either member to issue a verdict request after
  both statements are revealed.
- **FR-013**: System MUST require the non-requesting member's explicit consent
  before a verdict request proceeds to judgment.
- **FR-014**: System MUST send the full case history (both statements and the
  free-argument chat transcript) to the AI judge once a verdict request is
  mutually consented to.
- **FR-015**: System MUST present the AI judge's decision (who is more at
  fault, and why) to both members once returned.
- **FR-016**: System MUST enforce that a trial has exactly two members at all
  times once joined (couple-oriented scope; not a group/multi-party feature).
- **FR-017**: System MUST allow the creator to cancel a trial while it is
  still waiting for a second member to join, which closes the trial and
  invalidates its invite link.
- **FR-018**: System MUST surface AI judge call failures or timeouts to both
  members as an error, and allow either member to manually retry the verdict
  request (no automatic retry).
- **FR-019**: System MUST reject a create or join attempt from a member who
  already has an ongoing (not yet judged) trial — a member may be in at most
  one ongoing trial at a time.

### Key Entities

- **Trial**: The central case/dispute record. Has an issue title, exactly two
  member slots, a lifecycle state (waiting for second member / cancelled /
  waiting for ready / statements pending / revealed / verdict pending /
  judged), and owns the system messages, statements, chat transcript, and
  eventual verdict belonging to it.
- **Member**: A participant inside exactly one trial, identified within that
  trial by a nickname chosen on entry (not a platform-wide identity).
- **Statement**: A member's own structured account of the situation, distinct
  from chat messages, submitted once per member per trial and hidden until
  both are submitted.
- **System Message**: An automated, trial-scoped announcement (member joined,
  member ready, trial started, verdict requested, etc.), distinct from both
  statements and ordinary chat messages.
- **Verdict**: The AI judge's decision for a trial — who is more at fault, and
  the reasoning behind it — produced once from the trial's full case history.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Two members can go from trial creation to a produced AI verdict
  without any manual/admin intervention.
- **SC-002**: No trial ever has more than two members at once (verified by
  rejecting 100% of join attempts beyond the second).
- **SC-003**: Statements are never visible to either member before both have
  been submitted (verified: zero early-reveal occurrences).
- **SC-004**: A verdict is only ever produced when both members have
  explicitly consented to the verdict request (zero unilateral verdicts).

## Assumptions

- The AI judge is an external call (e.g. an LLM); its specific prompting
  strategy, cost controls, and justification-detail requirements are left to a
  later feature/plan, not fixed here (per earlier discussion, these are
  deliberately deferred implementation details).
- Nicknames are scoped per trial, not platform-wide identities. What's out
  of scope for this spec is specifically the login/credential/session
  mechanism (sign-up, password, session issuance) — not identity itself.
  FR-019's one-ongoing-trial rule needs a `memberId` that correlates "the
  same member" across trials, and this identifier is intentionally
  forward-compatible: it's a client-generated UUID today (no auth behind
  it), chosen so that when the future Account & Session feature arrives,
  the same value can become that Account's id directly — no migration or
  backfill mapping required to link existing `TrialMember` rows to real
  accounts.
- Leaving a trial mid-way, and the trial/chat list on login, are also separate
  features (per wiki's "Trial Management" section) and out of scope here.
- Invite links do not expire for this version — no time-based expiry was
  specified and the project is explicitly in an early, simplicity-first phase.