package ru.net.messenger.connector;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;

import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
     * Если true, при ответе на сообщение коннектору передаётся корень треда (Mattermost root_id),
     * иначе — ID конкретного сообщения (Telegram, Email).
     */
    default boolean useThreadRootForReply() {
        return false;
    }

    /**
     * Начальный статус аккаунта при подключении (ACTIVE для одношаговых, PENDING для 2FA-потоков).
     */
    default AccountStatus initialStatus() {
        return AccountStatus.ACTIVE;
    }

    /**
     * Требуется ли локальная директория сессии для данного провайдера (например, TDLib).
     */
    default boolean requiresSessionDir() {
        return false;
    }

    /**
     * Запускает подключение/авторизацию аккаунта. Одношаговые провайдеры вызывают verifyConnection.
     */
    default void startSession(ConnectedAccount account, Map<String, Object> params) {
        verifyConnection(account);
    }

    /**
     * Передаёт дополнительный шаг авторизации (например, "code" или "password" для Telegram).
     */
    default void submitAuthStep(ConnectedAccount account, String step, String value) {
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Provider " + provider() + " does not support auth step: " + step
        );
    }

    /**
     * Восстанавливает активную сессию провайдера при старте приложения (например, WS или TDLib).
     */
    default void restoreActiveSession(ConnectedAccount account) {
    }

    /**
     * Завершает активную сессию провайдера при отключении или удалении аккаунта.
     */
    default void disconnect(Long accountId) {
    }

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
     * Пытается получить актуальное название чата по externalChatId (например, для исправления заглушек).
     */
    default String resolveChatTitle(ConnectedAccount account, String externalChatId) {
        return null;
    }

    /**
     * Загружает более ранние сообщения до указанного externalMessageId (для фоновой докачки истории).
     */
    default List<ExternalMessage> fetchMessagesBefore(
            ConnectedAccount account,
            String externalChatId,
            String beforeExternalId,
            int limit
    ) {
        return List.of();
    }

    /**
     * Пакетная загрузка сообщений для списка чатов (по умолчанию опрашивает каждый чат по очереди).
     */
    default Map<String, List<ExternalMessage>> fetchMessagesForChats(
            ConnectedAccount account,
            List<String> externalChatIds,
            int limitPerChat
    ) {
        Map<String, List<ExternalMessage>> result = new LinkedHashMap<>();
        for (String chatId : externalChatIds) {
            result.put(chatId, fetchMessages(account, chatId, limitPerChat));
        }
        return result;
    }

    /**
     * Отправляет сообщение во внешний мессенджер или письмо и возвращает externalMessageId.
     */
    default String sendMessage(ConnectedAccount account, String externalChatId, String subject, String body) {
        return sendMessage(account, externalChatId, subject, body, null);
    }

    String sendMessage(
            ConnectedAccount account,
            String externalChatId,
            String subject,
            String body,
            String replyToExternalId
    );

    /**
     * Отправляет локальный файл во внешний чат (если провайдер поддерживает отправку вложений).
     */
    default String sendAttachment(
            ConnectedAccount account,
            String externalChatId,
            Path filePath,
            String fileName,
            String caption
    ) {
        return null;
    }

    record ExternalChat(
            String externalChatId,
            ChatType type,
            String title,
            Instant lastMessageAt,
            String avatarPath,
            PresenceStatus presenceStatus,
            Instant lastSeenAt
    ) {
        public ExternalChat(String externalChatId, ChatType type, String title, Instant lastMessageAt) {
            this(externalChatId, type, title, lastMessageAt, null, null, null);
        }
    }

    record ExternalMessage(
            String externalMessageId,
            String senderExternalId,
            String senderName,
            String subject,
            String body,
            MessageDirection direction,
            Instant sentAt,
            String replyToExternalId,
            String threadRootExternalId,
            String replyPreview,
            String senderAvatarPath
    ) {
        public ExternalMessage(
                String externalMessageId,
                String senderExternalId,
                String senderName,
                String subject,
                String body,
                MessageDirection direction,
                Instant sentAt
        ) {
            this(externalMessageId, senderExternalId, senderName, subject, body, direction, sentAt, null, null, null, null);
        }

        public ExternalMessage(
                String externalMessageId,
                String senderExternalId,
                String senderName,
                String subject,
                String body,
                MessageDirection direction,
                Instant sentAt,
                String replyToExternalId,
                String threadRootExternalId,
                String replyPreview
        ) {
            this(externalMessageId, senderExternalId, senderName, subject, body, direction, sentAt, replyToExternalId, threadRootExternalId, replyPreview, null);
        }
    }
}
