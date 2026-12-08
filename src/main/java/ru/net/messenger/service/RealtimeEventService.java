package ru.net.messenger.service;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.PresenceMode;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.MessageDto;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Отправляет real-time события конкретному пользователю через STOMP (/user/queue/...).
 */
@Service
public class RealtimeEventService {

    private final SimpMessagingTemplate messagingTemplate;

    public RealtimeEventService(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    public void notifyNewMessage(Long userId, MessageDto message) {
        messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/messages", message);
    }

    public void notifyAccountStatus(Long userId, Long accountId, ProviderType provider, AccountStatus status) {
        messagingTemplate.convertAndSendToUser(
                userId.toString(),
                "/queue/accounts",
                Map.of(
                        "accountId", accountId,
                        "provider", provider.name(),
                        "status", status.name()
                )
        );
    }

    public void notifyAccountRateLimited(
            Long userId,
            Long accountId,
            ProviderType provider,
            AccountStatus status,
            Instant rateLimitUntil,
            String reason
    ) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("accountId", accountId);
        payload.put("provider", provider.name());
        if (status != null) {
            payload.put("status", status.name());
        }
        payload.put("rateLimitUntil", rateLimitUntil);
        payload.put("rateLimitReason", reason);
        messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/accounts", payload);
    }

    public void notifyAccountSelfPresence(
            Long userId,
            Long accountId,
            ProviderType provider,
            PresenceMode presenceMode,
            PresenceStatus selfPresence
    ) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("accountId", accountId);
        payload.put("provider", provider.name());
        if (presenceMode != null) {
            payload.put("presenceMode", presenceMode.name());
        }
        if (selfPresence != null) {
            payload.put("selfPresence", selfPresence.name());
        }
        messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/accounts", payload);
    }

    public void notifyPresence(Long userId, Long chatId, PresenceStatus status, Instant lastSeenAt) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("chatId", chatId);
        payload.put("presenceStatus", status != null ? status.name() : PresenceStatus.UNKNOWN.name());
        payload.put("lastSeenAt", lastSeenAt);
        messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/presence", payload);
    }

    public void notifyChatReadState(
            Long userId,
            Long chatId,
            String lastReadOutboxExternalId,
            String lastReadInboxExternalId,
            Integer unreadCount
    ) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("chatId", chatId);
        if (lastReadOutboxExternalId != null) {
            payload.put("lastReadOutboxExternalId", lastReadOutboxExternalId);
        }
        if (lastReadInboxExternalId != null) {
            payload.put("lastReadInboxExternalId", lastReadInboxExternalId);
        }
        if (unreadCount != null) {
            payload.put("unreadCount", unreadCount);
        }
        messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/chats", payload);
    }
}
