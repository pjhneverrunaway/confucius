package com.pjh.confucius.platform.security;

import java.io.IOException;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.ConcurrentSessionControlAuthenticationStrategy;
import org.springframework.security.web.authentication.session.RegisterSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.session.SessionInformationExpiredEvent;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.data.redis.config.annotation.web.http.EnableRedisIndexedHttpSession;
import org.springframework.session.security.SpringSessionBackedSessionRegistry;

/**
 * 004-auth research.md §2 (custom login endpoint, not the default
 * form-login filter — see AuthController), §4 (maximumSessions(1) backed
 * by a Redis-indexed SessionRegistry so it works across instances, not
 * just the default in-memory one), §8 (BCrypt via the default delegating
 * encoder), §12 (CSRF disabled — a deliberate, documented gap for the
 * later hardening pass, not an oversight).
 *
 * <p>@EnableRedisIndexedHttpSession, not Spring Boot's
 * spring.session.store-type=redis auto-configuration: as of Spring Boot
 * 4.2.0, spring-boot-autoconfigure ships no session-related
 * auto-configuration at all (verified while implementing — there's no
 * FindByIndexNameSessionRepository bean without this), so the indexed
 * Redis session repository SpringSessionBackedSessionRegistry depends on
 * has to be wired explicitly instead.
 */
@Configuration
@EnableWebSecurity
@EnableRedisIndexedHttpSession
public class SecurityConfig {

    @Bean
    public SpringSessionBackedSessionRegistry<? extends Session> sessionRegistry(
            FindByIndexNameSessionRepository<? extends Session> sessionRepository) {
        return new SpringSessionBackedSessionRegistry<>(sessionRepository);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, SessionRegistry sessionRegistry)
            throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/**", "/error").permitAll()
                        .anyRequest().authenticated())
                // Spring Security's default entry point when no .httpBasic()/
                // .formLogin() is configured is Http403ForbiddenEntryPoint —
                // 403 for "never authenticated at all", not just "authenticated
                // but forbidden". Explicit 401 instead, matching contracts/auth-api.md.
                .exceptionHandling(exceptions ->
                        exceptions.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .sessionManagement(session -> session
                        .maximumSessions(1)
                        .sessionRegistry(sessionRegistry)
                        .maxSessionsPreventsLogin(false)
                        // Spring Security's own default here is a 200 OK with a
                        // plain-text body, which would look like success to the
                        // replaced device (004-auth FR-014) — made explicit instead.
                        .expiredSessionStrategy(this::writeSessionReplaced));
        return http.build();
    }

    private void writeSessionReplaced(SessionInformationExpiredEvent event) throws IOException {
        event.getResponse().setStatus(HttpStatus.UNAUTHORIZED.value());
        event.getResponse().setContentType("application/json");
        event.getResponse().getWriter().write("{\"error\":\"SESSION_REPLACED\"}");
    }

    /**
     * Configuring .sessionManagement() on the filter chain wires up
     * ConcurrentSessionFilter (checks each request's session against
     * sessionRegistry and kills it if marked expired) but does NOT publish
     * a SessionAuthenticationStrategy bean — that composite stays internal
     * to the filter chain, built around whichever AuthenticationFilter
     * triggers it. Since login/verify (AuthController, bypassing the
     * default filter entirely — 004-auth research.md §2) are the only places a
     * session ever gets established here, this bean IS the real
     * registration mechanism, not a backup; SessionEstablisher calls it
     * directly.
     *
     * <p>Verified against spring-security-web source: given
     * SessionEstablisher deletes the member's existing session BEFORE
     * calling this strategy, ConcurrentSessionControlAuthenticationStrategy
     * always sees a session count of 0 for that principal by the time it
     * runs (always below maximumSessions(1)), so it returns immediately
     * and never reaches its "mark excess sessions expired" branch;
     * ConcurrentSessionFilter correspondingly never finds anything
     * isExpired() in this app's actual login flow. Both are structurally
     * inert here — kept anyway, not removed, since they're harmless and
     * the wiring stays ready for a plausible future feature (e.g. an admin
     * action that force-expires one specific session via
     * SessionRegistry.expireNow() directly, bypassing this strategy —
     * ConcurrentSessionFilter would be what actually enforces that).
     */
    @Bean
    public SessionAuthenticationStrategy sessionAuthenticationStrategy(SessionRegistry sessionRegistry) {
        ConcurrentSessionControlAuthenticationStrategy concurrencyControl =
                new ConcurrentSessionControlAuthenticationStrategy(sessionRegistry);
        concurrencyControl.setMaximumSessions(1);
        concurrencyControl.setExceptionIfMaximumExceeded(false);

        return new CompositeSessionAuthenticationStrategy(List.of(
                concurrencyControl,
                new ChangeSessionIdAuthenticationStrategy(),
                new RegisterSessionAuthenticationStrategy(sessionRegistry)));
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }
}
