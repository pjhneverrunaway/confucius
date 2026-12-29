package com.pjh.confucius.chat.readstate.listener;

import com.pjh.confucius.chat.readstate.ReadSeqCache;
import com.pjh.confucius.chat.readstate.ReadSeqFlushScheduler;
import com.pjh.confucius.chat.readstate.model.ReadSeqKey;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/**
 * Defensive, not semantic (003-unread-tracking research.md §6): disconnect is a
 * network-layer event only, never a signal the member "stopped
 * reading" — this just persists whatever ReadSeqCache already holds
 * sooner than the next scheduled tick would.
 */
@Component
@RequiredArgsConstructor
public class TrialDisconnectListener {

    private final SessionTrialMemberRegistry registry;
    private final ReadSeqCache readSeqCache;
    private final ReadSeqFlushScheduler readSeqFlushScheduler;

    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        ReadSeqKey key = registry.remove(event.getSessionId());
        if (key == null) {
            return;
        }
        Long seq = readSeqCache.get(key.trialId(), key.memberId());
        if (seq == null) {
            return;
        }
        readSeqFlushScheduler.flushOne(key, seq);
    }
}
