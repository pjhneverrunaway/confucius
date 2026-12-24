# Implementation Plan: Member Authentication

**Branch**: `004-auth` | **Date**: 2026-12-16 | **Spec**: [spec.md](./spec.md)

## Summary

Turns today's self-asserted, client-generated `memberId` into a real,
authenticated `Member` account — email + password registration gated by a
mandatory emailed verification code, login backed by Spring Security, and
two independent single-active-connection rules: at most one HTTP login
session per member (enforced across instances via a Redis-backed
`SessionRegistry`, since login traffic isn't pinned to any one server), and
at most one active WebSocket chat connection per member (enforced with a
plain in-process map in a `WebSocketHandlerDecoratorFactory`, which is
sufficient — not a distributed concern — because `wiki/Chat Routing System
Design.md`'s same-server locality plus FR-019's one-ongoing-trial-per-member
rule already guarantee every WS connection for a given member lands on the
same JVM). Ending a login session also ends that member's WS connection,
via an `HttpSessionDestroyedEvent` listener. Every existing endpoint that
currently trusts a client-supplied `memberId` (`TrialController`,
`ReadAckController`) is migrated to derive it from the authenticated
principal instead — this feature isn't done until that spoofing path is
actually closed, not just until login exists alongside it. `Member` also
gains `credit`/`lastAwardedAt` columns now, purely so the schema doesn't
need to change again later — no behavior reads or writes them yet; that
depends on the verdict flow (core flow 7/8), which doesn't exist.

## Technical Context

**Language/Version**: Java 17 (matches 001–003)

**Primary Dependencies**: Spring Boot 4.2.0 (existing). NEW:
`spring-boot-starter-security`, `spring-session-data-redis` (pulls in
`spring-boot-starter-data-redis`), `spring-boot-starter-mail`. Reuses
existing `spring-boot-starter-websocket`, `-data-jpa`. No change to the
Kafka/Kafka-Streams stack — this feature doesn't touch the transcript
pipeline.

**Storage**: Postgres (existing) — new `member` table; `trial_member` and
`statement`'s existing `member_id` columns gain a real FK to `member.id`
now that there's something to reference (research.md §11). Redis (NEW) —
exclusively as the Spring Session-backed HTTP session store / concurrent-
session registry (research.md §4); deliberately NOT used for the WS
single-connection rule (research.md §5).

**Testing**: JUnit 5; Testcontainers-Postgres (existing) plus a plain
`GenericContainer` running `redis:7-alpine` (no new Testcontainers module
needed — `GenericContainer` already ships in testcontainers-core, already a
transitive dependency via the existing Kafka/Postgres modules).
GreenMail (NEW test dependency) as an embedded fake SMTP server, so
verification-email tests assert against a real inbox without touching
Gmail (research.md §9).

**Target Platform**: Linux server (matches 001–003). Designed to remain
correct under multiple app instances for the HTTP-session side (Redis-
backed registry); the WS side's correctness depends on the existing
same-server-locality guarantee, not on this feature adding new
multi-instance machinery of its own.

**Project Type**: web-service (extends the existing single Gradle project)

**Performance Goals**: SC-003 (session replaced within 10s), SC-004 (WS
connection replaced within 5s) — both intentionally loose, matching
spec.md's informal UX targets rather than a throughput/latency SLO.

**Constraints**:
- `Member.id` reuses the existing `memberId` UUID identifier space (FR-015)
  — no backfill/migration needed, since there is no production data yet
  (pre-launch; see spec.md Assumptions).
- The Security principal's name MUST be the `Member.id` UUID, not the
  email used to log in, to stay consistent with how every other table
  already keys off `memberId` (research.md §1).
- The WS single-connection rule MUST stay a local, in-process map — no
  Redis pub/sub, no cross-node signaling — justified by same-server
  locality + one-ongoing-trial-per-member (research.md §5). Introducing
  distributed WS-session coordination here would be solving a problem this
  system's existing architecture already doesn't have.
- Ending an HTTP session (via `maximumSessions(1)` replacement) MUST also
  end that member's WS connection if one exists (research.md §6).
- `TrialController` and `ReadAckController` MUST stop accepting
  client-supplied `memberId` and derive it from the authenticated
  principal instead (research.md §10) — in scope for this feature, not
  deferred.
- Verification codes are 6-digit numeric, expire 15 minutes after issue,
  and a resend invalidates the previous code. Codes are stored in plain
  text and are not rate-limited — both are explicitly deferred to the
  later security-hardening pass already planned (spec.md Assumptions).
- CSRF protection is disabled for this API (research.md §12) — a
  deliberate, documented gap for the same later hardening pass, not an
  oversight.

**Scale/Scope**: Same handful-of-concurrent-two-member-trials scale as
001–003; this feature's multi-instance-safety work is about correctness
under *any* instance count, not about handling new load.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **Principle I (Legal-Metaphor Domain Consistency)**: PASS. `Member`
  already exists as an established domain term (`TrialMember`, `memberId`)
  — this feature is what turns it into a real account, not a new noun.
  `Session`, `Verification Code`, and `Credit` are account/infrastructure
  vocabulary, not courtroom-metaphor concepts — same exemption category
  002's and 003's own Constitution Checks already established for
  `seq`/`nonce`/changelog terms (infra/tracking terms sit outside the
  Trial/Verdict/Judge/Statement metaphor by design, not by oversight).
- **Principle II (Learning-Value-Driven Technical Choices)**: PASS. This
  feature deliberately takes on Spring Security's session-concurrency
  machinery, a Redis-backed distributed `SessionRegistry`, and a
  hand-rolled `WebSocketHandlerDecoratorFactory` tied to HTTP-session
  lifecycle events — a materially more instructive design than the
  simplest viable alternative (e.g. a single long-lived token with no
  revocation, or skipping concurrent-session enforcement entirely), and
  feasible solo.

No violations — Complexity Tracking table is not needed. Re-checked
post-Phase 1 design: no change — data-model.md and the contract introduce
no new domain vocabulary or unjustified technology choice beyond what
Phase 0 already covers.

## Project Structure

### Documentation (this feature)

```text
specs/004-auth/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md         # Phase 1 output
├── quickstart.md         # Phase 1 output
├── contracts/            # Phase 1 output
│   └── auth-api.md
└── tasks.md              # Phase 2 output (/speckit-tasks — not yet created)
```

### Source Code (repository root)

Same single Gradle project as 001–003, package-by-domain. One new business
package (`auth/`, for the registration/verification/login use cases this
feature owns), one new entity added to the existing `member/` package
(alongside `TrialMember`, since `Member` is the same domain, just the real
account this feature introduces), and new infrastructure under the
existing `platform/` package (`platform/security/`, plus additions to
`platform/websocket/`):

```text
src/main/java/com/pjh/confucius/
├── member/
│   ├── Member.java                     # NEW — id (UUID, @GeneratedValue, same identifier space as today's memberId — FR-015), email (unique), passwordHash, verifiedAt, verificationCode + verificationCodeExpiresAt, credit, lastAwardedAt (data-model.md)
│   ├── MemberRepository.java           # NEW — findByEmail, findById
│   ├── TrialMember.java                 # UNCHANGED — still the trial-scoped participant row; its memberId column now has a real Member to point to, but the entity itself doesn't change
│   └── TrialMemberRepository.java       # UNCHANGED
├── auth/                                # NEW — registration/verification/login use cases, split controller/service/dto like 001–003's other feature packages
│   ├── controller/
│   │   ├── AuthController.java          # POST /api/auth/register, /verify, /resend (delegate to AuthService), /login (builds a UsernamePasswordAuthenticationToken, calls AuthenticationManager, then SessionEstablisher — research.md §2), /logout (invalidates the HttpSession). No @ExceptionHandler methods here — mapping lives in platform/web/GlobalExceptionHandler instead
│   │   └── dto/
│   │       ├── RegisterRequest.java, LoginRequest.java, VerifyRequest.java, ResendRequest.java  # @Valid request bodies (Bean Validation: @NotBlank/@Email/@Size), extracted out of AuthController into their own package
│   ├── service/
│   │   ├── AuthService.java             # register (rejects duplicate email, generates code, saves Member, sends mail), verify (checks code+expiry, sets verifiedAt, clears code), resend (regenerates+resends, invalidating the prior code) — domain logic only, no Spring Security types
│   │   ├── SessionEstablisher.java       # shared by /verify and /login: persists the SecurityContext into the HttpSession and runs the configured SessionAuthenticationStrategy (research.md §2)
│   │   ├── MemberUserDetailsService.java # implements UserDetailsService; loadUserByUsername(email) returns a UserDetails whose username is member.getId().toString() (research.md §1) and whose enabled flag is verifiedAt != null (research.md §3, so DaoAuthenticationProvider throws DisabledException for unverified accounts automatically)
│   │   ├── VerificationMailSender.java   # wraps JavaMailSender; composes and sends the verification-code email (research.md §9)
│   │   └── exception/
│   │       └── EmailAlreadyRegisteredException.java, MemberAlreadyVerifiedException.java, VerificationCodeInvalidException.java  # extend platform/web/ApiException (HttpStatus + errorCode), handled generically by GlobalExceptionHandler rather than per-controller @ExceptionHandler methods
├── platform/security/                   # NEW infra package
│   └── SecurityConfig.java              # SecurityFilterChain (permitAll on /api/auth/**, authenticated elsewhere, .sessionManagement().maximumSessions(1).sessionRegistry(...).setExceptionIfMaximumExceeded(false), CSRF disabled — research.md §12), @EnableRedisIndexedHttpSession + SpringSessionBackedSessionRegistry bean (Spring Boot 4.2.0 ships no session auto-configuration, so the indexed Redis session repository has to be wired explicitly), PasswordEncoder bean (BCrypt via PasswordEncoderFactories.createDelegatingPasswordEncoder()), AuthenticationManager bean exposure
├── platform/web/                        # NEW infra package — generalized past just this feature
│   ├── ApiException.java                # abstract base: HttpStatus + errorCode, kept separate from getMessage() so messages containing PII (e.g. an email address) never leak onto the wire
│   ├── ErrorResponse.java               # { errorCode } — the one response shape every mapped exception below returns
│   └── GlobalExceptionHandler.java       # @RestControllerAdvice: ApiException subclasses handled generically via their own status/errorCode; DisabledException -> 403 EMAIL_NOT_VERIFIED, BadCredentialsException/UsernameNotFoundException -> 401 INVALID_CREDENTIALS (both indistinguishable per FR-010), MethodArgumentNotValidException -> 400 VALIDATION_FAILED
├── platform/websocket/
│   ├── WebSocketConfig.java                        # MODIFIED — registerStompEndpoints now requires authentication on the handshake; adds HttpSessionIdHandshakeInterceptor; configureWebSocketTransport registers SingleSessionWebSocketHandlerDecoratorFactory
│   ├── HttpSessionIdHandshakeInterceptor.java       # NEW — HandshakeInterceptor that stashes the upgrading HttpSession's id into the WebSocketSession's attributes, so the decorator factory can key on it (research.md §6)
│   ├── SingleSessionWebSocketHandlerDecoratorFactory.java  # NEW — two local ConcurrentHashMaps (memberId -> session, httpSessionId -> session); afterConnectionEstablished kicks any prior session under the same memberId (one tab/device wins, the other is told via /queue/session-replaced then closed — research.md §5); afterConnectionClosed removes both entries
│   └── HttpSessionDestructionListener.java          # NEW — @EventListener(HttpSessionDestroyedEvent) looks up the dying session's id in the decorator factory's httpSessionId map and kicks the matching WS connection, if any (research.md §6)
├── trial/
│   └── TrialController.java             # MODIFIED — CreateTrialRequest/JoinTrialRequest/ReadyRequest/SubmitStatementRequest drop their memberId field; every handler reads memberId from the authenticated Authentication/Principal instead (research.md §10)
└── readstate/
    └── ReadAckController.java           # MODIFIED — ReadAckRequest drops memberId; reads it from the STOMP frame's Principal instead (research.md §10)

src/main/resources/
└── db/changelog/004-auth/
    ├── 001-member-table.sql             # id UUID PK, email VARCHAR UNIQUE NOT NULL, password_hash, verified_at (nullable), verification_code + verification_code_expires_at (nullable), credit INT NOT NULL DEFAULT 0, last_awarded_at (nullable)
    └── 002-add-member-fk.sql            # ALTER trial_member / statement: ADD CONSTRAINT ... FOREIGN KEY (member_id) REFERENCES member(id) — research.md §11, no data migration needed (pre-launch, no existing rows to violate it)

docker-compose.yml                       # MODIFIED — new redis service (redis:7-alpine, port 6379, PING healthcheck)
build.gradle                             # MODIFIED — adds spring-boot-starter-security, spring-session-data-redis, spring-boot-starter-mail; testImplementation 'com.icegreen:greenmail'
src/main/resources/application.yaml      # MODIFIED — spring.session.store-type: redis, spring.data.redis.host/port, spring.mail.host/port/username/password (Gmail SMTP, credentials from env vars — research.md §9)

src/test/java/com/pjh/confucius/auth/
└── (Testcontainers-Postgres + GenericContainer-Redis + GreenMail integration tests — real end-to-end: register -> retrieve the emailed code from GreenMail -> verify -> confirm auto-login; resend invalidates the prior code; login rejected for an unverified account with a distinguishable reason; a second login for the same member ends the first HTTP session; opening a second WS connection for the same member ends the first; ending an HTTP session via replacement also ends its WS connection)
```

**Structure Decision**: Same single Spring Boot/Gradle project,
package-by-domain, consistent with 001–003's precedent: this feature's
own use cases get a new package (`auth/`), its one new entity joins the
existing domain package it belongs to (`member/`), and its infrastructure
additions extend the existing `platform/` package rather than inventing a
new top-level convention. No new Docker service beyond `redis` — no
mail-catcher container, since Gmail SMTP directly (matching the user's
explicit "as simple as possible" preference) is used for both dev and
production, with GreenMail covering the automated-test case instead of a
local SMTP catcher.

## Complexity Tracking

*No Constitution Check violations — not applicable.*
