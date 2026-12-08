package ru.net.messenger.config;

import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import ru.net.messenger.service.SelfPresenceService;

import java.security.Principal;

/**
 * Отслеживает подключение и отключение STOMP-сессий пользователя для управления auto-presence.
 */
@Component
public class WebSocketPresenceListener {

    private final SelfPresenceService selfPresenceService;

    public WebSocketPresenceListener(SelfPresenceService selfPresenceService) {
        this.selfPresenceService = selfPresenceService;
    }

    @EventListener
    public void handleSessionConnect(SessionConnectEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        Long userId = extractUserId(accessor.getUser());
        String sessionId = accessor.getSessionId();
        if (userId != null && sessionId != null) {
            selfPresenceService.onStompConnected(userId, sessionId);
        }
    }

    @EventListener
    public void handleSessionDisconnect(SessionDisconnectEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        Long userId = extractUserId(accessor.getUser());
        String sessionId = accessor.getSessionId();
        if (userId != null && sessionId != null) {
            selfPresenceService.onStompDisconnected(userId, sessionId);
        }
    }

    private Long extractUserId(Principal principal) {
        if (principal == null || principal.getName() == null) {
            return null;
        }
        try {
            return Long.parseLong(principal.getName());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
