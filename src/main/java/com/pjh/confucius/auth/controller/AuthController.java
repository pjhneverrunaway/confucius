package com.pjh.confucius.auth.controller;

import com.pjh.confucius.auth.controller.dto.*;
import com.pjh.confucius.auth.service.AuthService;
import com.pjh.confucius.auth.service.SessionEstablisher;
import com.pjh.confucius.member.Member;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * contracts/auth-api.md — registration/verification/login REST surface.
 * Exception-to-response mapping lives in platform/web/GlobalExceptionHandler,
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final SessionEstablisher sessionEstablisher;
    private final AuthenticationManager authenticationManager;

    @PostMapping("/register")
    public ResponseEntity<Void> register(@Valid @RequestBody RegisterRequest request) {
        authService.register(request.email(), request.password());
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    /** 004-auth FR-007 — verifying immediately establishes a session, no separate login call. */
    @PostMapping("/verify")
    public ResponseEntity<Void> verify(
            @Valid @RequestBody VerifyRequest request, HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        Member member = authService.verify(request.email(), request.code());
        sessionEstablisher.establish(authenticationFor(member), httpRequest, httpResponse);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/resend")
    public ResponseEntity<Void> resend(@Valid @RequestBody ResendRequest request) {
        authService.resend(request.email());
        return ResponseEntity.ok().build();
    }

    /** 004-auth FR-008/FR-009/FR-010 — DisabledException (unverified) vs BadCredentialsException (everything else) distinguish the reason (004-auth research.md §3). */
    @PostMapping("/login")
    public ResponseEntity<Void> login(
            @Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        Authentication authenticated = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(request.email(), request.password()));
        sessionEstablisher.establish(authenticated, httpRequest, httpResponse);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest httpRequest) {
        HttpSession session = httpRequest.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        return ResponseEntity.ok().build();
    }

    private Authentication authenticationFor(Member member) {
        return UsernamePasswordAuthenticationToken.authenticated(member.getId().toString(), null, List.of());
    }
}
