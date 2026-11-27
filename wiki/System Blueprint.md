# System Blueprint

Status: draft, under active discussion.

This is the living source of truth for what Confucius is and how it's built.
Sections below are placeholders to be filled in as we debate each one.

## Tech Stack & Architecture

(TBD)

## Features

### Core Flow (Trial Lifecycle)

1. **Create Trial** — a member creates a trial by providing (a) an issue title and (b) a nickname to use inside this trial's chat. An invite link is generated to share with the other party.
2. **Join** — the invited member opens the link, provides their own nickname, and joins. Once both seats are filled, the trial has exactly 2 members.
3. **System message: member joined** — fired once per member on entry (creator on create, invitee on join).
4. **Ready confirmation** — once the room has 2 members, a system message asks both members to confirm readiness via a button rendered from that message's type. Each individual ready press is announced via its own system message. Once both are ready, a system message announces the trial is starting and asks each party to state their side of the situation.
5. **Statement submission** — each member submits their own account of the situation through a dialog (opened from a button on that system message). Statements are a distinct concept from chat messages, since they're the primary input to the eventual AI verdict.
6. **Reveal & free argument** — once both statements are submitted, both become visible to both members, and the two move into open, unstructured chat about each other's statements.
7. **Verdict request & mutual consent** — either member can issue a `/verdict-request`-style command in chat; this starts a lightweight poll. If the other member agrees, the trial proceeds to judgment; if not, free argument continues.
8. **AI verdict** — the full case history (both statements + the free-argument chat transcript) is sent to the AI judge, which returns a decision on who is more at fault and why.

### Account & Session

- **Sign up / log in**, including OAuth (Google, Kakao).
- **Account deletion**.
- **API cost control (daily quota)** — each member can create at most **one trial per day**, billed against the platform's own Claude API budget. (Assumes the platform's own Anthropic console keeps auto-reload disabled, so the prepaid credit balance is a hard ceiling rather than an open-ended bill.)

### Trial Management

- Trial/chat list on entry — analogous to a DM inbox: on login, the member immediately sees their trial history (ongoing + closed), not just whichever one they currently have open.
- Leave a trial.
