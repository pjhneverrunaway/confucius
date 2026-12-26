package com.pjh.confucius.trial.service.trial.exception;

import com.pjh.confucius.platform.web.ApiException;
import org.springframework.http.HttpStatus;

public class TrialConflictException extends ApiException {

    public TrialConflictException(String message) {
        super(HttpStatus.CONFLICT, "TRIAL_CONFLICT", message);
    }
}
