package com.pjh.confucius.auth;

import com.pjh.confucius.member.Member;
import com.pjh.confucius.member.MemberRepository;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registration/verification/resend domain logic (data-model.md Member,
 * 004-auth research.md §7) — no Spring Security types here; establishing a session
 * after a successful register/verify is the caller's (AuthController's)
 * job via SessionEstablisher.
 */
@Service
public class AuthService {

    private static final Duration CODE_TTL = Duration.ofMinutes(15);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final MemberRepository memberRepository;
    private final PasswordEncoder passwordEncoder;
    private final VerificationMailSender verificationMailSender;

    public AuthService(
            MemberRepository memberRepository,
            PasswordEncoder passwordEncoder,
            VerificationMailSender verificationMailSender) {
        this.memberRepository = memberRepository;
        this.passwordEncoder = passwordEncoder;
        this.verificationMailSender = verificationMailSender;
    }

    @Transactional
    public Member register(String email, String password) {
        if (memberRepository.findByEmail(email).isPresent()) {
            throw new EmailAlreadyRegisteredException(email);
        }
        Member member = Member.register(email, passwordEncoder.encode(password));
        issueAndSendCode(member);
        return memberRepository.save(member);
    }

    @Transactional
    public Member verify(String email, String code) {
        Member member = findByEmailOrThrow(email);
        if (member.isVerified()) {
            throw new MemberAlreadyVerifiedException(email);
        }
        if (!member.verificationCodeMatches(code, Instant.now())) {
            throw new VerificationCodeInvalidException();
        }
        member.markVerified();
        return member;
    }

    @Transactional
    public void resend(String email) {
        Member member = findByEmailOrThrow(email);
        if (member.isVerified()) {
            throw new MemberAlreadyVerifiedException(email);
        }
        issueAndSendCode(member);
    }

    private void issueAndSendCode(Member member) {
        String code = generateCode();
        member.issueVerificationCode(code, Instant.now().plus(CODE_TTL));
        verificationMailSender.sendVerificationCode(member.getEmail(), code);
    }

    private Member findByEmailOrThrow(String email) {
        // Same rejection as a wrong code, not a distinct 404 — doesn't
        // reveal whether that email is registered at all.
        return memberRepository.findByEmail(email).orElseThrow(VerificationCodeInvalidException::new);
    }

    private String generateCode() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }
}
