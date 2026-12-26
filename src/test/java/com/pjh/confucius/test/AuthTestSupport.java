package com.pjh.confucius.test;

import com.pjh.confucius.member.domain.Member;
import com.pjh.confucius.member.domain.MemberRepository;
import java.time.Instant;
import org.springframework.http.HttpHeaders;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.client.RestClient;

/**
 * Seeds a verified Member directly, bypassing the register/verify HTTP
 * flow, for tests whose focus is elsewhere (trial/read-seq mechanics) but
 * which still need a real Member row to satisfy the member_id FK
 * (004-auth research.md §11), and/or a real session to call endpoints
 * that now require authentication (004-auth research.md §10).
 */
public final class AuthTestSupport {

    private AuthTestSupport() {
    }

    public static Member createVerifiedMember(
            MemberRepository memberRepository, PasswordEncoder passwordEncoder, String email, String rawPassword) {
        Member member = Member.register(email, passwordEncoder.encode(rawPassword));
        member.issueVerificationCode("000000", Instant.now().plusSeconds(900));
        member.markVerified();
        return memberRepository.save(member);
    }

    /** Logs in via the real endpoint and returns a "name=value" Cookie header value for subsequent calls. */
    public static String login(RestClient restClient, String email, String password) {
        record LoginRequest(String email, String password) {
        }
        var response = restClient
                .post()
                .uri("/api/auth/login")
                .body(new LoginRequest(email, password))
                .retrieve()
                .toBodilessEntity();
        String setCookie = response.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        return setCookie.split(";", 2)[0];
    }
}
