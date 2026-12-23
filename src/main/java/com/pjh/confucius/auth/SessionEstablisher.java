package com.pjh.confucius.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;

/**
 * 004-auth research.md §2 — shared by AuthController's post-verify auto-login
 * (US1) and login (US2), both of which bypass Spring Security's default
 * login filter and so must drive session establishment manually.
 *
 * <p>004-auth research.md §4 flagged an open question: does
 * SessionInformation.expireNow() (what maximumSessions(1) uses) delete
 * the old Redis-backed session immediately, or just mark it for lazy
 * reaping on its own next request? Verified during implementation: it's
 * lazy — SpringSessionBackedSessionRegistry only flags an attribute on
 * the existing session row, it doesn't delete it. Left as-is, a replaced
 * device's WS connection (and its old HTTP session) could stay alive
 * until that device happens to make another request, not "promptly"
 * (SC-003). So establish() deletes the member's other existing sessions
 * from the repository directly, first — that delete is what actually
 * publishes Spring Session's SessionDeletedEvent synchronously
 * (HttpSessionDestructionListener), giving immediate termination instead
 * of relying on the lazy default. maximumSessions(1) stays configured as
 * a defensive backstop, not the primary mechanism anymore.
 */
@Component
public class SessionEstablisher {

    private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
    private final FindByIndexNameSessionRepository<? extends Session> sessionRepository;
    private final SecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();

    public SessionEstablisher(
            SessionAuthenticationStrategy sessionAuthenticationStrategy,
            FindByIndexNameSessionRepository<? extends Session> sessionRepository) {
        this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
        this.sessionRepository = sessionRepository;
    }

    public void establish(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        deleteExistingSessionsFor(authentication.getName());
        sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
    }

    private void deleteExistingSessionsFor(String principalName) {
        List.copyOf(sessionRepository.findByPrincipalName(principalName).keySet())
                .forEach(sessionRepository::deleteById);
    }
}
