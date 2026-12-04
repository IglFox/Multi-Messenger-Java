package ru.net.messenger.service;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.MessageDto;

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
}
