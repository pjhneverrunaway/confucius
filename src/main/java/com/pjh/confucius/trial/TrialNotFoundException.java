package com.pjh.confucius.trial;

public class TrialNotFoundException extends RuntimeException {

    public TrialNotFoundException() {
        super("Trial not found");
    }
}
