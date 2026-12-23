package com.pjh.confucius.auth.service.exception;

import com.pjh.confucius.platform.web.ApiException;
import org.springframework.http.HttpStatus;

public class MemberAlreadyVerifiedException extends ApiException {

    public MemberAlreadyVerifiedException(String email) {
        super(HttpStatus.CONFLICT, "MEMBER_ALREADY_VERIFIED", "Member already verified: " + email);
    }
}
