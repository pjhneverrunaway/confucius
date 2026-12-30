package com.pjh.confucius.chat.websocket.controller.dto;

/** STOMP payload for /app/trials/{trialId}/read (contracts/auth-api.md). */
public record ReadAckRequest(long seq) {
}
