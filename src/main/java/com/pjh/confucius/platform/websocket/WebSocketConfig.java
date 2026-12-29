package com.pjh.confucius.platform.websocket;

import com.pjh.confucius.auth.websocket.service.HttpSessionIdHandshakeInterceptor;
import com.pjh.confucius.auth.websocket.service.SingleSessionWebSocketHandlerDecoratorFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * Infrastructure only (001-trial-lifecycle research.md §6) — later features add
 * platform/kafka/, platform/redis/ alongside this, business packages stay
 * untouched.
 *
 * <p>004-auth: /ws already requires an authenticated session via
 * SecurityConfig's .anyRequest().authenticated() — the handshake's
 * Principal comes from that for free, nothing extra needed here beyond
 * wiring the single-session machinery.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final HttpSessionIdHandshakeInterceptor httpSessionIdHandshakeInterceptor;
    private final SingleSessionWebSocketHandlerDecoratorFactory singleSessionWebSocketHandlerDecoratorFactory;

    public WebSocketConfig(
            HttpSessionIdHandshakeInterceptor httpSessionIdHandshakeInterceptor,
            SingleSessionWebSocketHandlerDecoratorFactory singleSessionWebSocketHandlerDecoratorFactory) {
        this.httpSessionIdHandshakeInterceptor = httpSessionIdHandshakeInterceptor;
        this.singleSessionWebSocketHandlerDecoratorFactory = singleSessionWebSocketHandlerDecoratorFactory;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").addInterceptors(httpSessionIdHandshakeInterceptor);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // "/queue" added for user-destination messages (004-auth:
        // /queue/session-replaced, delivered via convertAndSendToUser, which
        // UserDestinationMessageHandler rewrites to a per-session "/queue/..."
        // destination) — without it, the SimpleBroker doesn't manage that
        // prefix at all and silently drops the subscription/message.
        registry.enableSimpleBroker("/topic", "/queue");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registry) {
        registry.addDecoratorFactory(singleSessionWebSocketHandlerDecoratorFactory);
    }
}
