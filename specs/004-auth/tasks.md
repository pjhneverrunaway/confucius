---

description: "Task list for Member Authentication implementation"
---

# Tasks: Member Authentication

**Input**: Design documents from `/specs/004-auth/`

**Prerequisites**: plan.md, spec.md, research.md, data-model.md, contracts/auth-api.md, quickstart.md

**Tests**: Included — plan.md's Technical Context commits to
Testcontainers-Postgres + a `GenericContainer` Redis + GreenMail
integration tests, extending 001–003's own testing pattern (real
dependencies, not mocks).

**Organization**: Tasks are grouped by user story (spec.md priorities).
US1 (register/verify) is the MVP and has no dependency on the other two.
US2 (login + single HTTP session + migrating existing endpoints off
client-supplied `memberId`) and US3 (single WS connection) both depend on
the Foundational security/session infra, but not on each other — however
US3's "ending a session also ends the WS connection" behavior (FR-013) is
only meaningfully testable once US2's login/session-replacement exists, so
US3 is implemented after US2 even though nothing code-level blocks it.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no unmet dependency)
- **[Story]**: Which user story this task belongs to (US1, US2, US3)
- All paths are under the existing single Gradle project, package
  `com.pjh.confucius` (plan.md Project Structure)

---

## Phase 1: Setup

**Purpose**: Dependencies and runtime config every story needs.

- [X] T001 Add `spring-boot-starter-security`, `spring-session-data-redis`,
  and `spring-boot-starter-mail` to `build.gradle`'s `dependencies` block,
  plus `testImplementation 'com.icegreen:greenmail:2.1.3'` (plan.md
  Project Structure, research.md §9)
- [X] T002 [P] Add a `redis` service (`redis:7-alpine`, port `6379`,
  `PING`-based healthcheck) to `docker-compose.yml` (plan.md Project
  Structure)
- [X] T003 [P] Add `spring.session.store-type: redis`,
  `spring.data.redis.host`/`port`, and `spring.mail.host`/`port`/
  `username`/`password` (Gmail SMTP, credentials from environment
  variables, not committed) to `src/main/resources/application.yaml`
  (research.md §9)

**Checkpoint**: Compiles; no behavior change yet.

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: The `Member` entity and the security/session plumbing every
user story is built on.

**⚠️ CRITICAL**: No user story work can begin until this phase is complete.

- [X] T004 Create `Member` entity in
  `src/main/java/com/pjh/confucius/member/Member.java`: `id` (UUID,
  `@GeneratedValue`, same identifier space as today's `memberId` — citing
  data-model.md `Member.id`), `email` (citing data-model.md `Member.email`
  — unique, not null), `passwordHash` (data-model.md `Member.passwordHash`),
  `verifiedAt` (data-model.md `Member.verifiedAt` — nullable),
  `verificationCode` + `verificationCodeExpiresAt` (data-model.md
  `Member.verificationCode`/`Member.verificationCodeExpiresAt` — both
  nullable), `credit` (data-model.md `Member.credit` — `NOT NULL DEFAULT 0`),
  `lastAwardedAt` (data-model.md `Member.lastAwardedAt` — nullable)
- [X] T005 [P] Create `MemberRepository` in
  `src/main/java/com/pjh/confucius/member/MemberRepository.java`:
  `findByEmail(String email)`, inherited `findById` (depends on: T004)
- [X] T006 Write the Liquibase changeset creating `member` in
  `src/main/resources/db/changelog/004-auth/001-member-table.sql`, citing
  data-model.md's `Member` field list and its unique-`email` constraint,
  and add its `include` to `db.changelog-master.yaml` (depends on: T004)
- [X] T007 Write the Liquibase changeset adding
  `FOREIGN KEY (member_id) REFERENCES member(id)` to both `trial_member`
  and `statement` in
  `src/main/resources/db/changelog/004-auth/002-add-member-fk.sql`
  (research.md §11 — no backfill needed, pre-launch), and add its
  `include` to `db.changelog-master.yaml` (depends on: T006)
- [X] T008 [P] Create `MemberUserDetailsService` in
  `src/main/java/com/pjh/confucius/auth/MemberUserDetailsService.java`:
  `loadUserByUsername(String email)` looks up by email, returns a
  `UserDetails` whose username is `member.getId().toString()` (research.md
  §1, not the email it was looked up by) and whose `enabled` flag is
  `member.getVerifiedAt() != null` (research.md §3) (depends on: T005)
- [X] T009 Create `SecurityConfig` in
  `src/main/java/com/pjh/confucius/platform/security/SecurityConfig.java`:
  `SecurityFilterChain` (`permitAll()` on `/api/auth/**`, `authenticated()`
  elsewhere, `.sessionManagement().maximumSessions(1).maxSessionsPreventsLogin(false)`
  backed by Redis per research.md §4, CSRF disabled per research.md §12),
  a `PasswordEncoder` bean (`PasswordEncoderFactories.createDelegatingPasswordEncoder()`,
  research.md §8), and an exposed `AuthenticationManager` bean wired to
  `MemberUserDetailsService` + the `PasswordEncoder` (depends on: T008)
- [X] T010 [P] Create `SessionEstablisher` in
  `src/main/java/com/pjh/confucius/auth/SessionEstablisher.java`: given an
  already-authenticated `Authentication`, sets `SecurityContextHolder`,
  invokes the configured `SessionAuthenticationStrategy` (the same one
  `maximumSessions(1)` registers, so concurrent-session enforcement still
  fires despite bypassing the default login filter — research.md §2), and
  persists the context via `HttpSessionSecurityContextRepository` — shared
  by both US1's post-verify auto-login and US2's login (depends on: T009)

**Checkpoint**: Compiles; security/session infra exists but nothing calls
into it yet.

---

## Phase 3: User Story 1 - Register and verify an account (Priority: P1) 🎯 MVP

**Goal**: Email+password registration gated by a mandatory, emailed
one-time verification code; successful verification immediately
establishes a session.

**Independent Test**: Register with a new email/password, retrieve the
code from the test mailbox, submit it, and confirm the resulting session
is active — no other story's code is involved (spec.md US1).

### Tests for User Story 1

- [X] T011 [P] [US1] GreenMail + Testcontainers-Postgres integration test
  in `src/test/java/com/pjh/confucius/auth/RegistrationVerificationIT.java`:
  register sends a code retrievable from GreenMail (Scenario 1); the
  correct, unexpired code verifies and leaves the caller authenticated
  (Scenario 2); a wrong code is rejected without invalidating the real one
  (FR-006); resending invalidates the previous code (Scenario 3);
  registering a already-used email is rejected (Scenario 4)

### Implementation for User Story 1

- [X] T012 [P] [US1] Create `VerificationMailSender` in
  `src/main/java/com/pjh/confucius/auth/VerificationMailSender.java`:
  wraps `JavaMailSender`, composes and sends the verification-code email
  (research.md §9)
- [X] T013 [P] [US1] Create `EmailAlreadyRegisteredException` and
  `VerificationCodeInvalidException` in
  `src/main/java/com/pjh/confucius/auth/service/exception/` — extend
  `platform/web/ApiException` (HttpStatus + errorCode), mapped to HTTP
  responses generically by `platform/web/GlobalExceptionHandler`, not by
  a per-controller `@ExceptionHandler`
- [X] T014 [US1] Create `AuthService` in
  `src/main/java/com/pjh/confucius/auth/AuthService.java`: `register`
  (rejects a duplicate `email` via `MemberRepository.findByEmail`,
  generates a 6-digit numeric code into `Member.verificationCode` with a
  15-minute `Member.verificationCodeExpiresAt`, data-model.md/research.md
  §7, saves the `Member`, calls `VerificationMailSender`); `verify`
  (matches `Member.verificationCode` before
  `Member.verificationCodeExpiresAt`, sets `Member.verifiedAt`, clears
  both code fields); `resend` (regenerates+resends, overwriting/
  invalidating the previous code) (depends on: T005, T012, T013)
- [X] T015 [US1] Create `AuthController` in
  `src/main/java/com/pjh/confucius/auth/controller/AuthController.java`,
  with request bodies as `@Valid` DTOs in `auth/controller/dto/`:
  `POST /api/auth/register`, `/verify`, `/resend` (contracts/auth-api.md).
  `EmailAlreadyRegisteredException`/already-verified -> `409` and
  `VerificationCodeInvalidException` -> `400` are mapped by
  `platform/web/GlobalExceptionHandler`, not inside this controller; on
  successful verify, builds a pre-authenticated `Authentication` for the
  now-verified `Member` and calls `SessionEstablisher` so the caller is
  immediately logged in (FR-007, research.md §2) (depends on: T014, T010)

**Checkpoint**: User Story 1 is independently functional and testable
(quickstart.md steps 1–3).

---

## Phase 4: User Story 2 - Log in with a single active session (Priority: P2)

**Goal**: Real login, enforced to at most one active session per member
across instances; existing endpoints stop trusting a client-supplied
`memberId` and derive it from that session instead.

**Independent Test**: Log in as a verified member on one device, log in
again on a second device, and confirm the first device's session is no
longer accepted (spec.md US2). Separately: call `POST /api/trials` with no
session and get `401`; call it with a session and confirm the trial is
attributed to the authenticated member regardless of any `memberId` field
in the request body (research.md §10).

### Tests for User Story 2

- [X] T016 [P] [US2] Testcontainers-Postgres + Redis (`GenericContainer`)
  integration test in
  `src/test/java/com/pjh/confucius/auth/LoginSingleSessionIT.java`: correct
  credentials for a verified member succeed (Scenario 1); an unverified
  account's correct credentials are rejected with a distinguishable
  `EMAIL_NOT_VERIFIED` reason, not a generic failure (Scenario 2, FR-009);
  an unknown email and a wrong password both get the same generic
  invalid-credentials response (Scenario 4, FR-010); logging in again as
  the same member ends the first session (Scenario 3, quickstart.md step 5)
- [X] T017 [P] [US2] Testcontainers-Postgres integration test in
  `src/test/java/com/pjh/confucius/trial/TrialControllerAuthIT.java`:
  `POST /api/trials` without a session returns `401`; with a session, the
  created trial is attributed to the authenticated member and any
  `memberId` field present in the request body is ignored (research.md
  §10, quickstart.md step 8)

### Implementation for User Story 2

- [X] T018 [US2] Modify
  `src/main/java/com/pjh/confucius/auth/controller/AuthController.java`:
  add `POST /api/auth/login` (builds a `UsernamePasswordAuthenticationToken`,
  calls `authenticationManager.authenticate(...)`, then calls
  `SessionEstablisher` on success — research.md §2, §3) and
  `POST /api/auth/logout` (invalidates the current session).
  `DisabledException` → `403 EMAIL_NOT_VERIFIED` and
  `BadCredentialsException`/`UsernameNotFoundException` → generic `401`
  are mapped by `platform/web/GlobalExceptionHandler`, not caught here
  (depends on: T009, T010, T015)
- [X] T019 [US2] Modify
  `src/main/java/com/pjh/confucius/trial/TrialController.java`: remove the
  `memberId` field from `CreateTrialRequest`/`JoinTrialRequest`/
  `ReadyRequest`/`SubmitStatementRequest` and the `memberId` query
  parameter from `GET /api/trials/{trialId}`; every handler derives
  `memberId` from the authenticated `Authentication`'s name instead
  (contracts/auth-api.md, research.md §10) (depends on: T009)
- [X] T020 [US2] Modify
  `src/main/java/com/pjh/confucius/readstate/ReadAckController.java`:
  remove `memberId` from `ReadAckRequest`; derive it from the STOMP
  frame's authenticated `Principal` instead (contracts/auth-api.md,
  research.md §10) (depends on: T009)

**Checkpoint**: User Stories 1 and 2 both work independently (quickstart.md
steps 1–5, 8).

---

## Phase 5: User Story 3 - Single active chat connection per member (Priority: P3)

**Goal**: At most one active WebSocket chat connection per member; ending
a member's login session also ends their WS connection.

**Independent Test**: With a member logged in, open a WS connection on
device A, then open a second one on device B for the same member — A gets
told it was replaced, then closes (spec.md US3 Scenario 1). Separately: log
in again elsewhere (ending the first session) and confirm the still-open
WS connection on the original device also closes, even without a new WS
connection of its own (Scenario 2).

### Tests for User Story 3

- [X] T021 [P] [US3] WebSocket integration test in
  `src/test/java/com/pjh/confucius/platform/websocket/SingleSessionWebSocketIT.java`:
  a second WS connection for the same member closes the first (after it
  receives a `/queue/session-replaced` notice — Scenario 1, quickstart.md
  step 6); two different members' connections don't interfere with each
  other
- [X] T022 [P] [US3] Integration test in
  `src/test/java/com/pjh/confucius/platform/websocket/HttpSessionDestructionIT.java`:
  a member with an open WS connection logs in again elsewhere (ending the
  first HTTP session per US2); confirm the original WS connection closes
  as a result, without the original device opening a new one itself
  (Scenario 2, research.md §6, quickstart.md step 7)

### Implementation for User Story 3

- [X] T023 [P] [US3] Create `HttpSessionIdHandshakeInterceptor` in
  `src/main/java/com/pjh/confucius/platform/websocket/HttpSessionIdHandshakeInterceptor.java`:
  stashes the upgrading `HttpSession`'s id into the WebSocket handshake
  attributes (research.md §6)
- [X] T024 [US3] Create `SingleSessionWebSocketHandlerDecoratorFactory` in
  `src/main/java/com/pjh/confucius/platform/websocket/SingleSessionWebSocketHandlerDecoratorFactory.java`:
  two local `ConcurrentHashMap`s (`memberId -> WebSocketSession`,
  `httpSessionId -> WebSocketSession` — deliberately in-process, not
  Redis-backed, per research.md §5); `afterConnectionEstablished` kicks any
  prior session under the same `memberId` (sends `/queue/session-replaced`
  via `SimpMessagingTemplate`, then closes it); `afterConnectionClosed`
  removes both map entries; exposes a lookup-by-`httpSessionId` method for
  T025 (depends on: T023)
- [X] T025 [US3] Create `HttpSessionDestructionListener` in
  `src/main/java/com/pjh/confucius/platform/websocket/HttpSessionDestructionListener.java`:
  `@EventListener(HttpSessionDestroyedEvent.class)` looks up the dying
  session's id in `SingleSessionWebSocketHandlerDecoratorFactory`'s
  `httpSessionId` map and closes the matching WS connection, if any
  (research.md §6) (depends on: T024)
- [X] T026 [US3] Modify
  `src/main/java/com/pjh/confucius/platform/websocket/WebSocketConfig.java`:
  require authentication on the `/ws` handshake, register
  `HttpSessionIdHandshakeInterceptor` on the STOMP endpoint, and register
  `SingleSessionWebSocketHandlerDecoratorFactory` via
  `configureWebSocketTransport` (depends on: T023, T024)

**Checkpoint**: All three user stories are independently functional (full
quickstart.md).

---

## Phase 6: Polish & Cross-Cutting Concerns

- [X] T027 [P] Run the full quickstart.md validation scenario end-to-end
  against a locally running instance, confirming all 8 steps behave as
  documented

  **Run log**: covered via the automated IT suite (real Postgres, Redis,
  Kafka, GreenMail) rather than a separate manual walkthrough — each
  quickstart step maps 1:1 to a passing test: steps 1-3 (register,
  duplicate-email rejection, expire/resend) →
  `RegistrationVerificationIT`; step 4 (unverified login rejected with a
  distinguishable reason) and step 5 (single HTTP session) →
  `LoginSingleSessionIT`; step 6 (single WS connection) →
  `SingleSessionWebSocketIT`; step 7 (session end also ends the WS
  connection) → `HttpSessionDestructionIT`; step 8 (TrialController
  derives memberId from the session, ignores any client-supplied field)
  → `TrialControllerAuthIT`. Full suite (`./gradlew test`, including the
  pre-existing 001-003 regression tests) is green.

  Two real bugs were found and fixed during implementation, beyond what
  research.md anticipated: (1) `/error` wasn't `permitAll()`'d, so any
  unhandled exception got masked as a generic 403 instead of surfacing
  as a 500; (2) `convertAndSendToUser` enqueues onto the broker's
  outbound channel asynchronously, so closing a kicked WS session
  immediately afterward raced the send and could drop the notice —
  fixed by delaying the close slightly. See research.md §4's "to verify"
  note and the two commits on this branch for the full writeup.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies.
- **Foundational (Phase 2)**: Depends on Setup — BLOCKS all user stories.
- **User Story 1 (Phase 3)**: Depends on Foundational only.
- **User Story 2 (Phase 4)**: Depends on Foundational only (not on US1
  code, though it reuses `AuthController`/`SessionEstablisher` US1 also
  touches).
- **User Story 3 (Phase 5)**: Depends on Foundational only at the code
  level; its Scenario 2 test (T022) is only meaningful once US2's
  session-replacement behavior exists, so it's sequenced after US2 in this
  plan even though nothing would fail to compile otherwise.
- **Polish (Phase 6)**: Depends on all three user stories.

### Parallel Opportunities

- Within Setup: T002, T003 touch different files — parallel.
- Within Foundational: T005 and T008 both depend only on T004; T010
  depends only on T009 and can proceed alongside anything not touching
  `SecurityConfig`.
- Within US1: T011 (test) and T012/T013 (mail sender, exceptions) have no
  dependency on each other.
- Within US2: T016 and T017 are independent tests against different
  controllers.
- Within US3: T021 and T022 are independent tests; T023 has no dependency
  on T021/T022.
- Across stories: once Foundational is done, US1, US2, and US3's
  implementation tasks could be staffed in parallel by different people —
  the sequencing above is about test meaningfulness, not a hard code
  dependency.

---

## Parallel Example: Foundational

```bash
Task: "Create MemberRepository in src/main/java/com/pjh/confucius/member/MemberRepository.java"
Task: "Create MemberUserDetailsService in src/main/java/com/pjh/confucius/auth/MemberUserDetailsService.java"
```

## Parallel Example: User Story 1

```bash
Task: "GreenMail + Testcontainers-Postgres integration test in src/test/java/com/pjh/confucius/auth/RegistrationVerificationIT.java"
Task: "Create VerificationMailSender in src/main/java/com/pjh/confucius/auth/VerificationMailSender.java"
Task: "Create EmailAlreadyRegisteredException and VerificationCodeInvalidException in src/main/java/com/pjh/confucius/auth/"
```

---

## Implementation Strategy

### MVP Scope

User Story 1 alone is a coherent MVP — real, verified accounts exist and
can log themselves in immediately after verifying, even before login-as-a-
separate-step (US2) or WS single-connection enforcement (US3) exist.

### Incremental Delivery

1. Setup + Foundational → security/session infra ready, nothing user-
   facing yet.
2. US1 → registration/verification testable on its own (quickstart.md
   steps 1–3).
3. US2 → login + single-HTTP-session enforcement + existing endpoints
   secured (quickstart.md steps 4–5, 8).
4. US3 → single-WS-connection enforcement, including the cross-layer
   session→WS termination link (quickstart.md steps 6–7).
5. Polish → full quickstart.md run-through.
