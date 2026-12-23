package com.pjh.confucius.auth.service.exception;

import com.pjh.confucius.platform.web.ApiException;
import org.springframework.http.HttpStatus;

public class EmailAlreadyRegisteredException extends ApiException {

    public EmailAlreadyRegisteredException(String email) {
        super(HttpStatus.CONFLICT, "EMAIL_ALREADY_REGISTERED", "Email already registered: " + email);
    }
}
