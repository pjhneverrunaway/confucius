# Research: Member Authentication

## §1. Principal name = `Member.id`, not email

**Decision**: The Spring Security principal's name (`Authentication.getName()`)
is the `Member.id` UUID (as a string), not the email used to log in.

**Rationale**: Every other table in this system (`trial_member.member_id`,
`statement.member_id`, the Kafka Streams message/nonce stores) already keys
off the `memberId` UUID. If the principal's name were the email instead,
every downstream lookup (`TrialController`, `ReadAckController`, the WS
decorator factory) would need an extra email→UUID resolution step on every
request. `UserDetailsService.loadUserByUsername(String username)` is
looked up *by* whatever the login form submits (email) but the returned
`UserDetails` object's own `getUsername()` is free to be anything —
Spring Security never requires the two to match. `MemberUserDetailsService`
exploits exactly that: it looks the `Member` up by email, then returns
`User.withUsername(member.getId().toString())...build()`.

**Alternatives considered**: Email as principal name, with every consumer
resolving it to a `memberId` via a repository lookup — rejected as needless
indirection on every single request, for no benefit.

## §2. Login as a custom endpoint, not Spring Security's default form-login filter

**Decision**: `AuthController.login` builds a
`UsernamePasswordAuthenticationToken`, calls `authenticationManager.authenticate(...)`
directly, then manually: (a) sets `SecurityContextHolder`, (b) calls the
configured `SessionAuthenticationStrategy`'s `onAuthentication(...)` — the
same strategy object `maximumSessions(1)` registers — and (c) persists the
`SecurityContext` into the `HttpSession` via
`HttpSessionSecurityContextRepository.saveContext(...)`.

**Rationale**: This is a JSON API, not a browser form post — the default
`UsernamePasswordAuthenticationFilter` is designed around form submission
and redirects, which doesn't fit. Writing a plain controller method keeps
request/response shapes fully explicit. The cost is that concurrent-session
enforcement (`maximumSessions(1)`) is normally invoked *by* the default
filter chain, so bypassing it means this method must invoke the
`SessionAuthenticationStrategy` itself, or `maximumSessions(1)` would
silently never fire.

**Alternatives considered**: Configuring `.formLogin()` to accept JSON via
a custom `AuthenticationConverter` — more moving parts for the same result;
rejected in favor of the more explicit, more instructive manual approach
(Principle II).

**To verify during implementation**: confirm the exact `SessionAuthenticationStrategy`
bean Spring Security wires up when `.sessionManagement().maximumSessions(1)`
is configured (it composes `ConcurrentSessionControlAuthenticationStrategy`
+ `ChangeSessionIdAuthenticationStrategy` + `RegisterSessionAuthenticationStrategy`
internally) is reachable as an injectable bean, not just an internal filter
field — if it isn't exposed cleanly, the fallback is replicating the same
three strategies as an explicit `CompositeSessionAuthenticationStrategy` bean
shared by both the manual login path and whatever default wiring remains.

## §3. Unverified accounts rejected via `UserDetails.isEnabled() == false`

**Decision**: `MemberUserDetailsService` returns a `UserDetails` with
`enabled = (member.getVerifiedAt() != null)`. `DaoAuthenticationProvider`'s
built-in `AccountStatusUserDetailsChecker` already throws `DisabledException`
for a disabled account, before password comparison even happens.

**Rationale**: FR-009 requires a *distinguishable* reason for unverified
accounts, not a generic credentials failure — and this is Spring Security's
existing, built-in mechanism for exactly that distinction, rather than a
hand-rolled check. `AuthController.login` catches `DisabledException`
separately from `BadCredentialsException`/`UsernameNotFoundException` and
maps each to a different response body.

**Alternatives considered**: A manual `if (!verified) throw ...` check
before calling `authenticationManager.authenticate(...)` — works, but
duplicates a distinction Spring Security already models natively.

## §4. HTTP single-session enforcement: Spring Security + Redis-backed `SessionRegistry`

**Decision**: `.sessionManagement().maximumSessions(1).maxSessionsPreventsLogin(false)`,
backed by `spring-session-data-redis` so the `SessionRegistry` Spring
Security resolves is Redis-backed (`SpringSessionBackedSessionRegistry`)
rather than the default in-memory `SessionRegistryImpl`.

**Rationale**: Login/trial-list/other HTTP traffic is **not** pinned to one
server the way WS chat traffic is (that's a property only
`wiki/Chat Routing System Design.md`'s trial-routing gives, and only for
`/ws`) — any instance can serve any HTTP request, so the registry tracking
"does this member already have a session, and where" has to be shared
across instances. `maxSessionsPreventsLogin(false)` means the *new* login
wins and the old session is expired, matching spec.md Story 2's "logging in
on device B ends device A's session," not the other way around.

**Alternatives considered**: Default in-memory `SessionRegistryImpl` —
rejected outright, since it would only track sessions on the one instance
handling a given login, silently failing to detect a session that exists
on a different instance.

**Verified during implementation** (both items below resolved; no longer
open):

(a) Spring Boot's Redis session auto-configuration doesn't apply at
all on this project's Spring Boot version (4.2.0) —
`spring-boot-autoconfigure` ships no session-related auto-configuration
whatsoever (there is no `FindByIndexNameSessionRepository` bean without
further action), so `spring.session.redis.repository-type` would be a
no-op regardless of its value. The indexed repository
(`RedisIndexedSessionRepository`) is instead wired explicitly via
`@EnableRedisIndexedHttpSession` on `SecurityConfig`, which is itself
the YAML-equivalent declaration for this Spring Boot version — see that
class's own Javadoc.

(b) Confirmed lazy: `SessionInformation.expireNow()` (what
`maximumSessions(1)` triggers via `ConcurrentSessionControlAuthenticationStrategy`)
only flags the existing `SessionInformation` row — it does not delete
the Redis-backed session. The actual invalidation (and any event firing)
only happens once `ConcurrentSessionFilter` notices that flag, which
happens on the *next request the stale session itself makes* — left
as-is, a replaced device's WS connection could stay alive until that
device happens to make another request, not promptly (SC-003). So
`SessionEstablisher.establish()` takes the proactive-eviction path this
question anticipated: it deletes the member's other existing sessions
from the repository directly, first, before establishing the new one.
That delete is what actually publishes Spring Session's
`SessionDeletedEvent` synchronously (relative to the deleting request,
not lazily) — `HttpSessionDestructionListener` reacts to it immediately.
`maximumSessions(1)` + `ConcurrentSessionControlAuthenticationStrategy`/
`ConcurrentSessionFilter` stay configured as a defensive backstop, not
the primary mechanism anymore — and, given the delete-first order, they
are now structurally a no-op in this app's actual login flow (verified
against `spring-security-web` source: the strategy always sees a
session count of 0 for that principal by the time it runs, since the
delete already ran). Kept rather than removed: harmless, and the wiring
stays ready if a future feature (e.g. an admin force-logout action)
calls `SessionRegistry.expireNow()` directly. See `SessionEstablisher`'s
own Javadoc and `wiki/Auth Session Architecture.md` for the full
writeup.

## §5. WS single-connection enforcement: local in-process map, not Redis

**Decision**: `SingleSessionWebSocketHandlerDecoratorFactory` keeps its
`memberId -> WebSocketSession` map as a plain `ConcurrentHashMap` in one
JVM. No Redis, no pub/sub, no cross-node kick signal.

**Rationale**: This was the one point of real back-and-forth in this
feature's design discussion, and the resolution rests entirely on two
properties this system already has, independent of anything this feature
adds: `TrialService.rejectIfAlreadyOngoing` (FR-019) guarantees a member can
never have more than one *ongoing* trial, and `wiki/Chat Routing System
Design.md`'s same-server-locality design guarantees both members of any
given trial always resolve to the same owning server for that trial's
entire lifetime (`GET /api/chat/connect-info` resolves the owning instance
via Kafka Streams partition ownership before the client ever opens the
socket). Combined: a member's WS connections — however many tabs/devices
they open — can only ever target the one server already holding their one
possible ongoing trial. There is no cross-node case to handle, so adding
distributed coordination here would be manufacturing complexity against a
problem this architecture doesn't actually have.

**Alternatives considered**: A Redis-backed `memberId -> {nodeId, sessionId}`
registry with a pub/sub kick channel, generalized for arbitrary multi-node
WS fanout — this is the textbook answer for *generic* multi-room chat
systems, and was the first instinct here too, but it solves a problem this
specific 1:1, locality-pinned chat design was built from the ground up to
avoid (see `wiki/Chat Routing System Design.md`'s own "why broker-based
routing doesn't fit here"). Rejected as unnecessary infrastructure that
would just be re-litigating a decision already made for the chat system
itself.

## §6. Ending an HTTP session also ends its WS connection

**Decision**: `HttpSessionIdHandshakeInterceptor` stashes the upgrading
`HttpSession`'s id into the `WebSocketSession`'s attributes at handshake
time. `SingleSessionWebSocketHandlerDecoratorFactory` maintains a second
local map, `httpSessionId -> WebSocketSession`, populated/cleared alongside
the `memberId` map. `HttpSessionDestructionListener` listens for
`HttpSessionDestroyedEvent`, looks the dying session's id up in that map,
and closes the matching WS connection if one exists.

**Rationale**: Without this, a member's *existing* WS connection on device
A would keep running even after device B's login expires device A's HTTP
session (per §4) — the decorator factory's own memberId-keyed kick only
fires when a *new* WS connection is established, which only happens if
device A's browser happens to reconnect. Composite-keying by HTTP session
id (rather than only by memberId) closes that gap directly, per the
feature discussion that led to this design.

**Alternatives considered**: Leaving it as "eventually consistent" — the
old WS connection can't do anything meaningful once its HTTP session is
dead anyway, so it's a dead end, not a security hole. Considered reasonable
on its own, but rejected once raised, in favor of the more deterministic
behavior — see §4's open verification item about whether the destroyed
event even fires promptly enough for this to behave as intended.

## §7. Verification code format

**Decision**: 6-digit numeric code, stored as plain columns directly on
`Member` (`verification_code`, `verification_code_expires_at`), 15-minute
expiry, a resend overwrites and invalidates the previous code. No hashing
of the code, no resend cooldown/rate-limiting.

**Rationale**: A numeric code fits an API/SPA-driven app (typed into a
form) better than a clickable link (which would need its own browser-
rendered landing route). Storing it as plain `Member` columns rather than
a separate table matches the same YAGNI call already made for `credit` —
no resend history or multi-code need exists yet. Code hashing and abuse
rate-limiting are deliberately deferred to the later security-hardening
pass (spec.md Assumptions), not overlooked.

**Alternatives considered**: Magic-link verification — rejected, wrong fit
for this app's shape. A dedicated `VerificationCode` table — rejected for
now as premature, same reasoning as the credit-table deferral.

## §8. Password hashing: BCrypt via Spring Security's default delegating encoder

**Decision**: `PasswordEncoderFactories.createDelegatingPasswordEncoder()`.

**Rationale**: Zero new dependency, this is what Spring Security reaches
for by default, and it's already strong enough for this phase. Argon2id is
marginally more modern but adds a dependency for no concrete benefit here.

**Alternatives considered**: Argon2 via a manually configured `Argon2PasswordEncoder`
— rejected, no reason to deviate from the framework default yet.

## §9. Mail: `JavaMailSender` over Gmail SMTP; GreenMail for tests

**Decision**: `spring-boot-starter-mail`'s `JavaMailSender`, configured
against Gmail's SMTP endpoint (`smtp.gmail.com:587`, STARTTLS, an app
password rather than the account password since Gmail requires 2FA + an
app password for SMTP auth). Credentials come from environment variables,
not committed config. Integration tests run against GreenMail, an embedded
fake SMTP server, instead of hitting the real Gmail account.

**Rationale**: Matches the explicit "as simple as possible" infra
preference — no vendor SDK, no new account/domain-verification step beyond
generating one Gmail app password, and `JavaMailSender` makes any future
vendor swap (e.g. to SES if Gmail's ~500/day send cap is ever actually hit)
a config change, not a code change. GreenMail is the standard pairing for
testing `JavaMailSender` output without network calls or spamming a real
inbox.

**Alternatives considered**: AWS SES / SendGrid / Mailgun — all viable,
all rejected for now in favor of the zero-new-account-setup option, given
pre-launch volume.

## §10. Migrating existing `memberId`-trusting endpoints

**Decision**: `TrialController` (`create`, `join`, `ready`, `submitStatement`,
`get`) and `ReadAckController` (`acknowledge`) are modified to derive
`memberId` from the authenticated `Authentication`/STOMP `Principal`
instead of a client-supplied request field, which is removed from each
request record.

**Rationale**: Raised directly during planning — leaving these endpoints
trusting a client-supplied `memberId` after real login exists would mean
any logged-in member could still submit any other member's UUID and act as
them. The entire point of this feature is a real, server-vouched identity;
leaving the rest of the app not actually relying on that identity would
make it cosmetic. Confirmed in scope rather than deferred.

**Alternatives considered**: Defer the migration to a later feature and
ship auth alongside a known, documented spoofing gap — rejected; the user
explicitly chose to close it now rather than carry it forward.

## §11. `member_id` foreign keys added to `trial_member` and `statement`

**Decision**: `002-add-member-fk.sql` adds
`FOREIGN KEY (member_id) REFERENCES member(id)` to both `trial_member` and
`statement`, which previously had no FK target to reference.

**Rationale**: `Member.id` reuses the exact identifier space `memberId`
already occupied (FR-015) — this is the migration 001's data-model.md
explicitly pre-announced ("once Account & Session exists, today's
`memberId` values become real Account ids directly, no migration/backfill
needed"). Since there's no production data yet (pre-launch), adding the
constraint is a plain `ALTER TABLE`, not a backfill exercise.

**Alternatives considered**: Leaving `member_id` as an unconstrained UUID
column indefinitely — rejected now that a real `Member` table exists to
reference; there's no reason to leave referential integrity unenforced.

## §12. CSRF disabled

**Decision**: `SecurityConfig` disables CSRF protection for this API.

**Rationale**: This is a same-origin JSON API, not a server-rendered form
app — CSRF tokens are the standard mitigation for cookie-authenticated
*browser form* submissions, and the usual alternative mitigation
(`SameSite=Strict/Lax` cookies) is itself a hardening-pass decision, not
something to half-configure now. This is called out explicitly as a
deliberate, temporary gap for the already-planned later security pass, not
a silent oversight.

**Alternatives considered**: Configuring CSRF tokens now — rejected as
premature given the broader hardening pass is already planned and scoped
separately; doing it piecemeal now would mean revisiting it anyway.
