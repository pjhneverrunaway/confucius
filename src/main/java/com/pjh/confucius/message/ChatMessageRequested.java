package com.pjh.confucius.message;

import java.util.UUID;

/**
 * nonce is client-generated, unique per send attempt from that member
 * (data-model.md) — drives the dedup/repair branch in research.md §4.
 */
public record ChatMessageRequested(UUID trialId, UUID memberId, String content, String nonce) {
}
