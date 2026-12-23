package com.pjh.confucius.auth;

import com.pjh.confucius.member.Member;
import com.pjh.confucius.member.MemberRepository;
import java.util.List;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/**
 * Looks members up by email (what the login form submits) but returns a
 * UserDetails whose own username is the Member's id, not the email it was
 * looked up by — Spring Security never requires those to match
 * (004-auth research.md §1). enabled mirrors verifiedAt so DaoAuthenticationProvider
 * throws DisabledException for unverified accounts automatically
 * (004-auth research.md §3).
 */
@Service
public class MemberUserDetailsService implements UserDetailsService {

    private final MemberRepository memberRepository;

    public MemberUserDetailsService(MemberRepository memberRepository) {
        this.memberRepository = memberRepository;
    }

    @Override
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        Member member = memberRepository.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("No member with that email"));
        return User.builder()
                .username(member.getId().toString())
                .password(member.getPasswordHash())
                .disabled(!member.isVerified())
                .authorities(List.of())
                .build();
    }
}
