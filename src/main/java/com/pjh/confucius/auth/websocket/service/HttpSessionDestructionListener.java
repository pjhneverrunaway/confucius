package com.pjh.confucius.auth.websocket.service;

import org.springframework.context.event.EventListener;
import org.springframework.session.events.SessionDestroyedEvent;
import org.springframework.stereotype.Component;

/**
 * 004-auth research.md §6, §4 — listens for Spring Session's own
 * SessionDestroyedEvent (covers both SessionDeletedEvent and
 * SessionExpiredEvent), not the servlet-level HttpSessionDestroyedEvent:
 * with sessions living in Redis rather than the servlet container, the
 * container never fires its native session-destroyed callback, so the
 * usual HttpSessionEventPublisher bridge never applies here.
 */
@Component
public class HttpSessionDestructionListener {

    private final SingleSessionWebSocketHandlerDecoratorFactory decoratorFactory;

    public HttpSessionDestructionListener(SingleSessionWebSocketHandlerDecoratorFactory decoratorFactory) {
        this.decoratorFactory = decoratorFactory;
    }

    @EventListener
    public void onSessionDestroyed(SessionDestroyedEvent event) {
        decoratorFactory.kickByHttpSessionId(event.getSessionId());
    }
}
