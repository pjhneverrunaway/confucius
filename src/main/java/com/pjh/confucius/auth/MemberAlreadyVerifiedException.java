package com.pjh.confucius.auth;

public class MemberAlreadyVerifiedException extends RuntimeException {

    public MemberAlreadyVerifiedException(String email) {
        super("Member already verified: " + email);
    }
}
