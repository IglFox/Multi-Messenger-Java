package ru.net.messenger.dto;

import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;

public record ChatDto(
        Long id,
        Long accountId,
        ProviderType provider,
        ChatType type,
        String title,
        Instant lastMessageAt
) {
    public static ChatDto from(Chat chat) {
        return new ChatDto(
                chat.getId(),
                chat.getConnectedAccount().getId(),
                chat.getConnectedAccount().getProvider(),
                chat.getType(),
                chat.getTitle(),
                chat.getLastMessageAt()
        );
    }
}
