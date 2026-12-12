# Feature Specification: Unread Tracking

**Feature Branch**: `003-unread-tracking`

**Created**: 2026-12-09

**Status**: Draft

**Input**: User description: "Complete the SystemMessage storage cutover that
002-trial-message-store deferred, and add the data needed to compute
per-member unread counts for a trial. SystemMessageService produces a
SystemMessageRequested event to Kafka instead of writing to Postgres
directly; the existing SystemMessage JPA entity/table/repository are
removed once this is done. Add a Trial.last_seq column (highest seq ever
recorded for a trial) and a TrialMember.read_seq column (per-member, seq
read up to) — no stored unread_count, always computed as
last_seq - read_seq at read time. Explicitly out of scope: 001's remaining
ChatMessage/free-argument-chat and verdict-request user stories (done
afterward, reusing this feature's event-recording pattern), and an
optimized 'fetch only what was missed since disconnect' read path
(deferred to a later feature)."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - System messages recorded through the shared transcript store (Priority: P1)

Members already see system messages (member joined, ready confirmed,
trial started, etc.) delivered in real time inside a trial. Today these
are written directly to a relational database as a side effect of
001-trial-lifecycle's original implementation, while chat messages (once
built) are meant to go through 002-trial-message-store's durable event
store instead — meaning a single trial's events would otherwise be split
across two different storage mechanisms with two different
durability/ordering stories. This story finishes moving system messages
onto the same shared store chat messages will use, so a trial's full
event history always lives in one place, in one consistent order.

**Why this priority**: Nothing else — including 001-trial-lifecycle's own
remaining user stories — can treat "a trial's transcript" as one coherent,
ordered sequence until this is true. It's the foundation the rest of this
feature (and the next one) builds on.

**Independent Test**: Create a trial and proceed through readiness
confirmation (which produces system messages), then verify every one of
those system messages is retrievable from the shared transcript store, in
order, including after a server restart — not from the relational
database.

**Acceptance Scenarios**:

1. **Given** a trial in progress, **When** any action that previously
   produced a system message occurs (member joins, confirms ready, etc.),
   **Then** that system message is recorded through the shared transcript
   store rather than a direct database write.
2. **Given** system messages recorded before this feature existed,
   **When** this feature is deployed, **Then** no migration or backfill of
   that historical data is attempted.
3. **Given** the server process restarts, **When** a trial's system
   messages are read again afterward, **Then** they come back in the same
   order as before the restart, with none missing.

---

### User Story 2 - Members can tell whether they've missed anything since they last looked (Priority: P1)

When a member returns to a trial, they should be able to tell at a glance
whether anything new happened while they were away — a new system message,
or a new chat message — without re-reading the whole transcript to find
out.

**Why this priority**: Valuable primarily once there's an actual
multi-trial list to show this on, but the underlying tracking has to be
correct and in place before any such list can trust the number it
displays — so it's built now, ahead of that list.

**Independent Test**: Given a trial with two members, have one member
trigger an event (e.g. confirm readiness) while the other has not yet
acknowledged seeing the trial's current state; verify the second member's
unread count reflects that unseen event, and drops to zero only once they
explicitly acknowledge having seen it.

**Acceptance Scenarios**:

1. **Given** a member has acknowledged the trial up to its most recent
   event, **When** no new event has occurred since, **Then** their unread
   count for that trial is zero.
2. **Given** a member has not acknowledged an event that occurred after
   their last acknowledgment, **When** their unread count is requested,
   **Then** it reflects exactly how many events they have not yet
   acknowledged.
3. **Given** a member sends a message or takes an action that produces an
   event, **When** their own unread count is next requested, **Then** it
   does not count that just-produced event as unread for them.
4. **Given** a member's connection drops and later reconnects, **When**
   they have not explicitly acknowledged new events in the meantime,
   **Then** their unread count still accurately reflects what they have
   and haven't seen — a dropped connection neither clears nor inflates it
   by itself.

---

### Edge Cases

- What happens if a member's device loses connectivity right after they've
  seen new events but before that acknowledgment is durably recorded? →
  Acceptable to lose a few seconds of "last acknowledged" progress in that
  narrow window; unlike the trial's actual event content (never allowed to
  be lost, per 002-trial-message-store), losing a brief sliver of
  read-acknowledgment just means the unread count is briefly one or two
  events higher than ideal — self-corrects on the member's next
  acknowledgment.
- What happens to system messages written under the old, pre-cutover
  storage mechanism? → Out of scope; no retroactive migration, matching
  002-trial-message-store's own precedent for its storage cutover.
- What happens if two members act at almost the same instant? → Unread
  tracking is driven by the transcript's own assigned order, never by
  wall-clock timestamps, so the result is always deterministic regardless
  of timing.
- What happens if the component relaying a produced system message to
  the durable event store is temporarily unavailable right after the
  triggering action's database change commits? → The database change and
  the event are never allowed to diverge (FR-001a) — the event is
  guaranteed to eventually arrive once the relay recovers, even if
  delivery is delayed; it must never be silently dropped.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST record every system message through the same
  durable, ordered event store used for chat messages, rather than writing
  it directly to a relational database.
- **FR-001a**: The action that produces a system message (e.g. a member
  joining) and the event actually reaching the durable event store MUST
  succeed or fail together — system MUST NOT allow the originating
  database change to be saved while silently failing to produce the
  corresponding event (and vice versa). A transient failure to relay the
  event MUST delay delivery, never lose it.
- **FR-002**: System MUST NOT perform any migration or backfill of system
  messages recorded before this feature existed.
- **FR-003**: System MUST track, per trial, the highest-ordered event
  recorded for that trial so far.
- **FR-004**: System MUST track, per member per trial, the
  highest-ordered event that member has acknowledged having seen.
- **FR-005**: System MUST be able to report, for a given member and
  trial, how many recorded events that member has not yet acknowledged.
- **FR-006**: System MUST allow a member to acknowledge having seen events
  up to the most recent one, at any time.
- **FR-007**: System MUST ensure a member's own newly produced event does
  not remain counted as unread for them once their own client has
  confirmed it was successfully recorded — via the same acknowledgment
  mechanism used for any other event, not a special case.
- **FR-008**: System's handling of acknowledgment MUST NOT depend on a
  member's connection remaining continuously open — a connection dropping
  and later re-establishing MUST NOT, by itself, change what is or isn't
  considered acknowledged.

### Key Entities *(include if feature involves data)*

- **Trial transcript position**: the highest-ordered event recorded so
  far for a trial — grows monotonically as the trial progresses, shared
  across system messages and chat messages (one position, not one per
  event type).
- **Member acknowledgment position**: per member per trial, the
  highest-ordered event that member has acknowledged seeing — never ahead
  of the trial transcript position; combined with it to compute an unread
  count, which is never itself stored.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A trial's full event history (system messages, and chat
  messages once 001-trial-lifecycle's remaining work builds them) is
  always retrievable as a single ordered sequence, regardless of which
  action produced each event.
- **SC-002**: A member's unread count is zero immediately after they
  acknowledge the trial's current state, and accurately reflects the
  number of unacknowledged events at any other time.
- **SC-003**: A member never sees their own just-produced event counted
  among their own unread events.
- **SC-004**: A connection interruption followed by a normal reconnect
  never, by itself, changes a member's unread count.
- **SC-005**: Zero occurrences of a database change committing while its
  corresponding system message never reaches the durable event store
  (verified by design via FR-001a's mechanism, not by chance).

## Assumptions

- Per the project's Learning-Value-Driven Technical Choices principle, the
  concrete mechanism for keeping the trial transcript position and member
  acknowledgment positions up to date — including how acknowledgments are
  batched or persisted — is a deliberate implementation choice made
  outside this spec (see plan.md), not a requirement to evaluate
  alternatives here.
- No stored, precomputed "unread count" value is kept — it is always
  derived from the trial's current transcript position and the member's
  acknowledgment position at read time, per the project's
  simplicity-first posture.
- Displaying unread counts across a member's full list of trials (an
  inbox-style view) is a separate, already-deferred feature
  (001-trial-lifecycle's spec.md Assumptions, "Trial Management" section).
  This feature only makes the per-trial, per-member number correct and
  retrievable — not any screen that shows many trials at once.
- The free-argument chat send path and the verdict-request/consent flow
  (001-trial-lifecycle's remaining User Story 4 and User Story 3) are
  explicitly out of scope here. They are completed afterward, reusing
  whatever durable-event-recording pattern this feature establishes for
  system messages, but are not this feature's deliverable.
- An optimized "fetch only what was missed while disconnected" read path
  is explicitly out of scope. A reconnecting member already gets a
  correct (if unoptimized) view once 001-trial-lifecycle's remaining chat
  history read path exists, since it re-reads the full transcript; this
  feature does not need to solve that, and a leaner version is
  deliberately deferred to a later feature.
