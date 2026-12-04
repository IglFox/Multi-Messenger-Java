package ru.net.messenger.dto;

import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;

public record MessageDto(
        Long id,
        Long chatId,
        String externalMessageId,
        ProviderType provider,
        String senderName,
        String subject,
        String body,
        MessageDirection direction,
        Instant sentAt,
        String replyToExternalId,
        String threadRootExternalId,
        String replyPreview
) {
    public static MessageDto from(Message message) {
        String sender = message.getSenderMember() != null
                ? message.getSenderMember().getDisplayName()
                : null;

        return new MessageDto(
                message.getId(),
                message.getChat().getId(),
                message.getExternalMessageId(),
                message.getChat().getConnectedAccount().getProvider(),
                sender,
                message.getSubject(),
                message.getBody(),
                message.getDirection(),
                message.getSentAt(),
                message.getReplyToExternalId(),
                message.getThreadRootExternalId(),
                message.getReplyPreview()
        );
    }
}
