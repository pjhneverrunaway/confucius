# Auth Session Architecture

How Spring Session, Spring Security's concurrent-session control, and this project's own WebSocket-kill requirement fit together — and why one of Spring Security's own mechanisms ends up a structural no-op here, kept anyway.

## Spring Session takes session handling away from Tomcat

Using Spring Session, `SessionRepositoryFilter` wraps the servlet session so that every operation on it is redirected to a `SessionRepository` backed by Redis or JDBC instead of the container's own in-memory session.

`SessionRepositoryFilter` and the `SessionRepository` abstraction it uses are registered by the `spring-session-core` library itself. Adding `spring-session-data-redis` supplies the concrete implementation, `RedisIndexedSessionRepository`. From this point on, Tomcat no longer manages the session at all — Spring Session does.

## Two reasons to integrate with Spring Security

Integrating Spring Session with Spring Security serves two distinct purposes:

1. Authorization backed by the `SecurityContext` — Security needs to know who the current request belongs to.
2. Using Security's own session-management features — maximum concurrent sessions, kicking out older logins, and similar policies.

Moving session storage itself to a central store (Redis) is fully solved by Spring Session alone. But implementing things like "maximum session count" or "only one concurrent login" needs Spring Security's session-management features on top of that — and that's where a subtlety needs attention.

## The SessionRegistry pitfall

When `.sessionManagement().maximumSessions(...)` is enabled in the security filter chain, Spring Security builds a `ConcurrentSessionControlAuthenticationStrategy` (and related strategies) and starts managing sessions through it.

With plain Spring Boot + Spring Security alone, the bookkeeping needed for this — how many sessions a given user currently has — is stored in a `SessionRegistry`, and each `SessionAuthenticationStrategy` reads from that registry to do its job. The default `SessionRegistry` implementation stores this **in local memory**.

This is the subtlety: even after switching session storage itself to Redis, the session-*management* bookkeeping still lives in each server's own memory by default. That's fine for a single server, but concurrent-session control breaks under horizontal scaling — each instance only sees its own, incomplete view of a user's sessions.

The fix is to swap out this registry, via `.sessionRegistry(sessionRegistry)` in the filter chain's session-management configuration. `SpringSessionBackedSessionRegistry` is the `SessionRegistry` implementation Spring Session Core provides specifically to solve this — swapping it in makes Security pull session information from Redis (or JDBC) to control concurrent sessions, instead of maintaining its own separate local map. The plain `SessionRegistry` managed everything through a local map; since the session data already lives in Redis, this implementation is built to manage sessions based on that instead.

## How Spring Security normally creates and stores a session

By default, Security authenticates inside an authentication filter such as `AbstractAuthenticationProcessingFilter` (typically `UsernamePasswordAuthenticationFilter`). On success, it has to persist the `SecurityContext` somewhere — most commonly via `HttpSessionSecurityContextRepository`, and this is the point where a session actually gets created and the context gets saved into it.

This doesn't just happen immediately on success, though — it's driven by whichever `SessionAuthenticationStrategy` is configured. Concurrency control specifically is `ConcurrentSessionControlAuthenticationStrategy`'s responsibility within that strategy.

## Why this project bypasses the authentication filter

This project doesn't go through Security's authentication filter at all. The login endpoint is handled directly in the controller: it authenticates via `AuthenticationManager` integrated with a `UserDetailsService`, then calls `SessionEstablisher` directly to establish the session.

As noted above, an authentication filter normally invokes `ConcurrentSessionControlAuthenticationStrategy` (as part of the composite `SessionAuthenticationStrategy`) automatically on successful authentication, to create and manage the session. Since there is no such filter here, `SessionEstablisher` injects that strategy directly and invokes it itself.

The reason this matters: when someone logs in from a new session, this app has to terminate that member's chat WebSocket session too — so a new login needs to be recognized immediately, not eventually.

## The problem: it expires, it doesn't delete

Discovered while implementing this: `ConcurrentSessionControlAuthenticationStrategy` does not delete the existing session — it marks it expired instead.

When this strategy is used, `ConcurrentSessionFilter` is also registered in the filter chain alongside it. The division of labor:

- The strategy: checks the existing session count for the principal, and flags any excess session as expired.
- The filter: on each incoming request, checks whether *that* request's session has been flagged expired, and if so, handles the logout.

The strategy only flags a session as expired — the actual `SessionExpiredEvent` only fires once the filter notices that flag, which happens on the *next request the stale session itself makes*. In other words, a new login isn't recognized the moment it happens; it's only recognized after the user logs in and the old (now-stale) session happens to send another request.

## The fix: delete directly instead of expiring

To recognize a new login immediately, `SessionEstablisher` deletes the member's existing session directly — rather than marking it expired and waiting — before establishing the new one:

```mermaid
sequenceDiagram
    participant Member
    participant SessionEstablisher
    participant Redis
    participant HttpSessionDestructionListener
    participant OldWebSocket as Old device's WebSocket

    Member->>SessionEstablisher: new login
    SessionEstablisher->>Redis: deleteById(oldSessionId)
    Redis-->>Redis: keyspace notification fires almost immediately
    Redis-->>HttpSessionDestructionListener: SessionDestroyedEvent (not lazy)
    HttpSessionDestructionListener->>OldWebSocket: kick / invalidate
```

This gives near-instant termination of the replaced device's session, instead of depending on that stale session happening to send another request.

## Finding: the strategy and filter are now a no-op — kept intentionally

Given the delete-first order above, `ConcurrentSessionControlAuthenticationStrategy` and `ConcurrentSessionFilter` no longer have anything to act on in this app's actual login flow. Verified against `spring-security-web:7.2.0` source:

- `ConcurrentSessionControlAuthenticationStrategy.onAuthentication()` checks `sessionRegistry.getAllSessions(principal, false).size()` against the configured maximum. Since `deleteExistingSessionsFor()` already ran first, that count is always `0` by the time this check runs — always below `maximumSessions(1)` — so it returns immediately and never reaches the "mark excess sessions expired" branch.
- `ConcurrentSessionFilter` only acts when `sessionRegistry.getSessionInformation(session.getId())` returns a non-null entry with `isExpired() == true`. Since nothing ever calls `expireNow()` in this flow, that never happens. When the lookup returns `null` (because the session was deleted), the filter does nothing at all and simply passes the request through.

Both components are therefore structurally inert, given this app's actual flow. Decision: keep them configured anyway, rather than removing them — they cause no harm, and the wiring stays available for a plausible future need: if a feature like an admin forcing a specific session to log out is ever built using `SessionRegistry.expireNow()` directly, `ConcurrentSessionFilter` is what would actually detect and enforce that on the session's next request.
