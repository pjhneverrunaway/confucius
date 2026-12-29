package com.pjh.confucius.chat.readstate.model;

import java.util.UUID;

/** Composite key for ReadSeqCache (data-model.md ReadSeqCache). */
public record ReadSeqKey(UUID trialId, UUID memberId) {
}
