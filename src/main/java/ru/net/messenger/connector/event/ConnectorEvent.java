package ru.net.messenger.connector.event;

import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.IngestionSource;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * Унифицированный поток событий от коннекторов к сервисному слою.
 */
public sealed interface ConnectorEvent permits
        ConnectorEvent.MessageUpsertedEvent,
        ConnectorEvent.MessageEditedEvent,
        ConnectorEvent.MessageDeletedEvent,
        ConnectorEvent.ChatReadStateUpdatedEvent,
        ConnectorEvent.ChatUpsertedEvent,
        ConnectorEvent.PresenceUpdatedEvent,
        ConnectorEvent.AccountStatusChangedEvent,
        ConnectorEvent.AccountRateLimitedEvent,
        ConnectorEvent.SelfPresenceChangedEvent {

    Long accountId();

    record MessageUpsertedEvent(
            Long accountId,
            String externalChatId,
            String chatTitle,
            ChatType chatType,
            ExternalMessageDto message,
            Path attachmentTempPath,
            String attachmentFileName,
            String attachmentMimeType,
            IngestionSource source
    ) implements ConnectorEvent {
        public MessageUpsertedEvent(
                Long accountId,
                String externalChatId,
                String chatTitle,
                ChatType chatType,
                ExternalMessageDto message,
                IngestionSource source
        ) {
            this(accountId, externalChatId, chatTitle, chatType, message, null, null, null, source);
        }
    }

    record ChatUpsertedEvent(
            Long accountId,
            ExternalChatDto chat
    ) implements ConnectorEvent {
    }

    record PresenceUpdatedEvent(
            Long accountId,
            String externalChatId,
            PresenceStatus status,
            Instant lastSeenAt
    ) implements ConnectorEvent {
    }

    record AccountStatusChangedEvent(
            Long accountId,
            AccountStatus status
    ) implements ConnectorEvent {
    }

    record AccountRateLimitedEvent(
            Long accountId,
            ProviderType provider,
            Instant blockedUntil,
            String reason
    ) implements ConnectorEvent {
    }

    record SelfPresenceChangedEvent(
            Long accountId,
            PresenceStatus status,
            boolean manual
    ) implements ConnectorEvent {
    }

    record MessageEditedEvent(
            Long accountId,
            String externalChatId,
            String externalMessageId,
            String newBody,
            Instant editedAt
    ) implements ConnectorEvent {
    }

    record MessageDeletedEvent(
            Long accountId,
            String externalChatId,
            List<String> externalMessageIds
    ) implements ConnectorEvent {
        public MessageDeletedEvent {
            externalMessageIds = externalMessageIds != null ? List.copyOf(externalMessageIds) : List.of();
        }
    }

    record ChatReadStateUpdatedEvent(
            Long accountId,
            String externalChatId,
            String lastReadOutboxExternalId,
            String lastReadInboxExternalId,
            Integer unreadCount
    ) implements ConnectorEvent {
    }
}
