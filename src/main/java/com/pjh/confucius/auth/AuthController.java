package com.pjh.confucius.auth;

import com.pjh.confucius.member.Member;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** contracts/auth-api.md — registration/verification/login REST surface. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final SessionEstablisher sessionEstablisher;
    private final AuthenticationManager authenticationManager;

    public AuthController(
            AuthService authService, SessionEstablisher sessionEstablisher, AuthenticationManager authenticationManager) {
        this.authService = authService;
        this.sessionEstablisher = sessionEstablisher;
        this.authenticationManager = authenticationManager;
    }

    public record RegisterRequest(String email, String password) {
    }

    public record VerifyRequest(String email, String code) {
    }

    public record ResendRequest(String email) {
    }

    public record LoginRequest(String email, String password) {
    }

    public record ErrorResponse(String error) {
    }

    @PostMapping("/register")
    public ResponseEntity<Void> register(@RequestBody RegisterRequest request) {
        authService.register(request.email(), request.password());
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    /** 004-auth FR-007 — verifying immediately establishes a session, no separate login call. */
    @PostMapping("/verify")
    public ResponseEntity<Void> verify(
            @RequestBody VerifyRequest request, HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        Member member = authService.verify(request.email(), request.code());
        sessionEstablisher.establish(authenticationFor(member), httpRequest, httpResponse);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/resend")
    public ResponseEntity<Void> resend(@RequestBody ResendRequest request) {
        authService.resend(request.email());
        return ResponseEntity.ok().build();
    }

    /** 004-auth FR-008/FR-009/FR-010 — DisabledException (unverified) vs BadCredentialsException (everything else) distinguish the reason (004-auth research.md §3). */
    @PostMapping("/login")
    public ResponseEntity<Void> login(
            @RequestBody LoginRequest request, HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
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

    @ExceptionHandler(EmailAlreadyRegisteredException.class)
    public ResponseEntity<Void> handleEmailAlreadyRegistered() {
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }

    @ExceptionHandler(MemberAlreadyVerifiedException.class)
    public ResponseEntity<Void> handleAlreadyVerified() {
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }

    @ExceptionHandler(VerificationCodeInvalidException.class)
    public ResponseEntity<Void> handleInvalidCode() {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
    }

    @ExceptionHandler(DisabledException.class)
    public ResponseEntity<ErrorResponse> handleUnverifiedLogin() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ErrorResponse("EMAIL_NOT_VERIFIED"));
    }

    @ExceptionHandler({BadCredentialsException.class, UsernameNotFoundException.class})
    public ResponseEntity<Void> handleBadCredentials() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }
}
