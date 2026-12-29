package com.pjh.confucius.auth.websocket.service;

import java.security.Principal;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;

/**
 * At most one active WS connection per member (004-auth FR-012) and a
 * hook for HttpSessionDestructionListener to close the matching
 * connection when its HTTP session dies (004-auth FR-013, 004-auth
 * research.md §6). Deliberately local, in-process maps — not
 * Redis-backed — justified by same-server locality +
 * one-ongoing-trial-per-member (004-auth research.md §5): a member's WS
 * connections can only ever land on this one JVM.
 */
@Component
public class SingleSessionWebSocketHandlerDecoratorFactory implements WebSocketHandlerDecoratorFactory {

    // ObjectProvider, not a direct SimpMessagingTemplate field: this
    // factory is consumed by WebSocketConfig.configureWebSocketTransport
    // while @EnableWebSocketMessageBroker is still building the broker
    // infrastructure brokerMessagingTemplate itself is part of -- eagerly
    // injecting SimpMessagingTemplate here is a circular bean dependency.
    private final ObjectProvider<SimpMessagingTemplate> messagingTemplateProvider;
    private final Map<String, WebSocketSession> byMemberId = new ConcurrentHashMap<>();
    private final Map<String, WebSocketSession> byHttpSessionId = new ConcurrentHashMap<>();
    // convertAndSendToUser enqueues the frame onto the broker's own outbound
    // channel asynchronously (a different thread pool than this caller) --
    // closing the session immediately afterward races the async send and can
    // win, dropping the notice before it reaches the wire (verified via
    // TRACE logging: "Closing ..." logged before "Sending TextMessage ..." on
    // a different thread). A short delay gives that send a chance to flush.
    private final ScheduledExecutorService closeScheduler = Executors.newSingleThreadScheduledExecutor();

    public SingleSessionWebSocketHandlerDecoratorFactory(ObjectProvider<SimpMessagingTemplate> messagingTemplateProvider) {
        this.messagingTemplateProvider = messagingTemplateProvider;
    }

    @Override
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {

            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                Principal principal = session.getPrincipal();
                if (principal != null) {
                    WebSocketSession previous = byMemberId.put(principal.getName(), session);
                    if (previous != null && !previous.getId().equals(session.getId())) {
                        closeSession(previous, principal.getName(), "REPLACED_BY_NEW_CONNECTION");
                    }
                }
                httpSessionId(session).ifPresent(id -> byHttpSessionId.put(id, session));
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
                Principal principal = session.getPrincipal();
                if (principal != null) {
                    byMemberId.remove(principal.getName(), session);
                }
                httpSessionId(session).ifPresent(id -> byHttpSessionId.remove(id, session));
                super.afterConnectionClosed(session, closeStatus);
            }
        };
    }

    /** Called by HttpSessionDestructionListener when the owning HTTP session dies. */
    public void kickByHttpSessionId(String httpSessionId) {
        WebSocketSession session = byHttpSessionId.remove(httpSessionId);
        if (session == null) {
            return;
        }
        Principal principal = session.getPrincipal();
        closeSession(session, principal != null ? principal.getName() : null, "HTTP_SESSION_INVALIDATED");
    }

    private Optional<String> httpSessionId(WebSocketSession session) {
        Object id = session.getAttributes().get(HttpSessionIdHandshakeInterceptor.HTTP_SESSION_ID_ATTRIBUTE);
        return id instanceof String s ? Optional.of(s) : Optional.empty();
    }

    private void closeSession(WebSocketSession session, String memberId, String reason) {
        if (memberId != null) {
            SimpMessageHeaderAccessor headerAccessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
            headerAccessor.setSessionId(session.getId());
            headerAccessor.setLeaveMutable(true);
            messagingTemplateProvider.getObject().convertAndSendToUser(
                    memberId, "/queue/session-replaced", Map.of("reason", reason), headerAccessor.getMessageHeaders());
        }
        closeScheduler.schedule(() -> closeIfOpen(session), 250, TimeUnit.MILLISECONDS);
    }

    private void closeIfOpen(WebSocketSession session) {
        if (session.isOpen()) {
            try {
                session.close(CloseStatus.POLICY_VIOLATION);
            } catch (Exception ignored) {
            }
        }
    }
}
