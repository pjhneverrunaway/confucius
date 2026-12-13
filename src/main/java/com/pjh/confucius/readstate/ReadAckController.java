package com.pjh.confucius.readstate;

import java.util.UUID;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;

/**
 * contracts/unread-tracking-api.md's /app/trials/{trialId}/read — used
 * identically whether the acknowledged entry was the member's own
 * just-sent action or anyone else's, with no special-casing
 * (research.md §7).
 */
@Controller
public class ReadAckController {

    public record ReadAckRequest(UUID memberId, long seq) {
    }

    private final ReadSeqCache readSeqCache;

    public ReadAckController(ReadSeqCache readSeqCache) {
        this.readSeqCache = readSeqCache;
    }

    @MessageMapping("/trials/{trialId}/read")
    public void acknowledge(@DestinationVariable UUID trialId, @Payload ReadAckRequest request) {
        readSeqCache.recordRead(trialId, request.memberId(), request.seq());
    }
}
