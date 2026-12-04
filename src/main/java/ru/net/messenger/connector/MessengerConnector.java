package ru.net.messenger.connector;

import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;
import java.util.List;

/**
 * Единый контракт для подключения внешнего мессенджера или почтового клиента.
 * Для создания нового провайдера рекомендуется наследоваться от {@link AbstractMessengerConnector}.
 */
public interface MessengerConnector {

    /**
     * Тип провайдера, за который отвечает эта реализация.
     */
    ProviderType provider();

    /**
     * Проверяет валидность учётных данных (токена, IMAP/SMTP и т.д.) при подключении.
     */
    default void verifyConnection(ConnectedAccount account) {
    }

    /**
     * Загружает список актуальных чатов/каналов/тредов из внешнего сервиса.
     */
    List<ExternalChat> syncChats(ConnectedAccount account);

    /**
     * Загружает историю сообщений для конкретного внешнего чата (если провайдер это поддерживает).
     */
    default List<ExternalMessage> fetchMessages(ConnectedAccount account, String externalChatId, int limit) {
        return List.of();
    }

    /**
     * Отправляет сообщение во внешний мессенджер или письмо и возвращает externalMessageId.
     */
    String sendMessage(ConnectedAccount account, String externalChatId, String subject, String body);

    record ExternalChat(
            String externalChatId,
            ChatType type,
            String title,
            Instant lastMessageAt
    ) {
    }

    record ExternalMessage(
            String externalMessageId,
            String senderExternalId,
            String senderName,
            String subject,
            String body,
            MessageDirection direction,
            Instant sentAt
    ) {
    }
}
