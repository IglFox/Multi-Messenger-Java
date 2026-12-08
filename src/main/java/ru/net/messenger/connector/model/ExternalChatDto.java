package ru.net.messenger.connector.model;

import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.PresenceStatus;

import java.time.Instant;

public record ExternalChatDto(
        String externalChatId,
        ChatType type,
        String title,
        Instant lastMessageAt,
        String avatarPath,
        PresenceStatus presenceStatus,
        Instant lastSeenAt
) {
    public ExternalChatDto(String externalChatId, ChatType type, String title, Instant lastMessageAt) {
        this(externalChatId, type, title, lastMessageAt, null, null, null);
    }
}
