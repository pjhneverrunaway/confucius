package com.pjh.confucius.chat.readstate.listener;

import com.pjh.confucius.chat.readstate.model.ReadSeqKey;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;

/**
 * SessionDisconnectEvent only carries a session ID — this registry lets
 * TrialDisconnectListener resolve that back to (trialId, memberId),
 * captured here when the client subscribes to /topic/trials/{trialId}
 * (003-unread-tracking research.md §11). The client already knows both values at that point
 * — it must have joined the trial to subscribe at all.
 */
@Component
public class SessionTrialMemberRegistry {

    private final ConcurrentHashMap<String, ReadSeqKey> sessions = new ConcurrentHashMap<>();

    @EventListener
    public void onSubscribe(SessionSubscribeEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String trialId = accessor.getFirstNativeHeader("trialId");
        String memberId = accessor.getFirstNativeHeader("memberId");
        if (trialId == null || memberId == null) {
            return;
        }
        sessions.put(accessor.getSessionId(), new ReadSeqKey(UUID.fromString(trialId), UUID.fromString(memberId)));
    }

    /** Null if the session disconnected before ever subscribing — nothing to flush. */
    public ReadSeqKey remove(String sessionId) {
        return sessions.remove(sessionId);
    }
}
