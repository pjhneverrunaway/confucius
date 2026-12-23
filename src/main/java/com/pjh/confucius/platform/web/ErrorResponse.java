package com.pjh.confucius.platform.web;

/** Generic error body — {@code error} is a stable, machine-readable code, not a human message. */
public record ErrorResponse(String error) {
}
