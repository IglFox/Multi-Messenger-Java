package ru.net.messenger.dto;

import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;

public record MessageDto(
        Long id,
        Long chatId,
        ProviderType provider,
        String senderName,
        String subject,
        String body,
        MessageDirection direction,
        Instant sentAt
) {
    public static MessageDto from(Message message) {
        String sender = message.getSenderMember() != null
                ? message.getSenderMember().getDisplayName()
                : null;

        return new MessageDto(
                message.getId(),
                message.getChat().getId(),
                message.getChat().getConnectedAccount().getProvider(),
                sender,
                message.getSubject(),
                message.getBody(),
                message.getDirection(),
                message.getSentAt()
        );
    }
}
