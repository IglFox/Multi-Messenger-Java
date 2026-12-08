package ru.net.messenger.dto;

import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;

public record ChatDto(
        Long id,
        Long accountId,
        ProviderType provider,
        ChatType type,
        String title,
        Instant lastMessageAt,
        String avatarUrl,
        PresenceStatus presenceStatus,
        Instant lastSeenAt,
        boolean historyFullySynced,
        Instant lastSyncedAt,
        String lastMessagePreview,
        String lastReadOutboxExternalId,
        String lastReadInboxExternalId,
        int unreadCount,
        boolean supportsEdit,
        boolean supportsDelete,
        boolean supportsRevokeForEveryone,
        boolean supportsOutgoingReadReceipts
) {
    public static ChatDto from(Chat chat) {
        return from(chat, null, null);
    }

    public static ChatDto from(Chat chat, String lastMessagePreview) {
        return from(chat, lastMessagePreview, null);
    }

    public static ChatDto from(Chat chat, String lastMessagePreview, ConnectorRegistry registry) {
        String avatarUrl = (chat.getAvatarPath() != null && !chat.getAvatarPath().isBlank())
                ? "/api/chats/" + chat.getId() + "/avatar"
                : null;
        ProviderType provider = chat.getConnectedAccount().getProvider();
        return new ChatDto(
                chat.getId(),
                chat.getConnectedAccount().getId(),
                provider,
                chat.getType(),
                chat.getTitle(),
                chat.getLastMessageAt(),
                avatarUrl,
                chat.getPresenceStatus(),
                chat.getLastSeenAt(),
                chat.isHistoryFullySynced(),
                chat.getLastSyncedAt(),
                lastMessagePreview,
                chat.getLastReadOutboxExternalId(),
                chat.getLastReadInboxExternalId(),
                chat.getUnreadCount(),
                registry != null && registry.supportsEdit(provider),
                registry != null && registry.supportsDelete(provider),
                registry != null && registry.supportsRevokeForEveryone(provider),
                registry != null && registry.supportsOutgoingReadReceipts(provider)
        );
    }
}
