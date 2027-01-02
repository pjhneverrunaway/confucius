package com.pjh.confucius.chat.websocket.controller;

import com.pjh.confucius.chat.model.ReadSeqKey;
import com.pjh.confucius.chat.service.ReadSeqCache;
import com.pjh.confucius.chat.websocket.controller.dto.ReadAckRequest;
import java.security.Principal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;

/**
 * contracts/auth-api.md's /app/trials/{trialId}/read — used identically
 * whether the acknowledged entry was the member's own just-sent action or
 * anyone else's, with no special-casing (003-unread-tracking research.md
 * §7). As of 004-auth, memberId comes from the STOMP frame's
 * authenticated Principal instead of the payload (004-auth research.md §10).
 */
@Controller
@RequiredArgsConstructor
public class ReadAckController {

    private final ReadSeqCache readSeqCache;

    @MessageMapping("/trials/{trialId}/read")
    public void acknowledge(@DestinationVariable UUID trialId, @Payload ReadAckRequest request, Principal principal) {
        readSeqCache.recordRead(new ReadSeqKey(trialId, UUID.fromString(principal.getName())), request.seq());
    }
}
