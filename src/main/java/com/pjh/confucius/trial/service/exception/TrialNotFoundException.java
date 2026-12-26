package com.pjh.confucius.trial.service.exception;

import com.pjh.confucius.platform.web.ApiException;
import org.springframework.http.HttpStatus;

public class TrialNotFoundException extends ApiException {

    public TrialNotFoundException() {
        super(HttpStatus.NOT_FOUND, "TRIAL_NOT_FOUND", "Trial not found");
    }
}
