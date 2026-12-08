package ru.net.messenger.dto;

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
        Instant lastSyncedAt
) {
    public static ChatDto from(Chat chat) {
        String avatarUrl = (chat.getAvatarPath() != null && !chat.getAvatarPath().isBlank())
                ? "/api/chats/" + chat.getId() + "/avatar"
                : null;
        return new ChatDto(
                chat.getId(),
                chat.getConnectedAccount().getId(),
                chat.getConnectedAccount().getProvider(),
                chat.getType(),
                chat.getTitle(),
                chat.getLastMessageAt(),
                avatarUrl,
                chat.getPresenceStatus(),
                chat.getLastSeenAt(),
                chat.isHistoryFullySynced(),
                chat.getLastSyncedAt()
        );
    }
}
