package com.pjh.confucius.readstate;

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
public class TrialDisconnectListener {

    private final SessionTrialMemberRegistry registry;
    private final ReadSeqCache readSeqCache;
    private final ReadSeqFlushScheduler readSeqFlushScheduler;

    public TrialDisconnectListener(
            SessionTrialMemberRegistry registry, ReadSeqCache readSeqCache, ReadSeqFlushScheduler readSeqFlushScheduler) {
        this.registry = registry;
        this.readSeqCache = readSeqCache;
        this.readSeqFlushScheduler = readSeqFlushScheduler;
    }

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
