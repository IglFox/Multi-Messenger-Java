package ru.net.messenger.dto;

import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;
import java.util.List;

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
        String replyPreview,
        List<AttachmentDto> attachments
) {
    public static MessageDto from(Message message) {
        return from(message, List.of());
    }

    public static MessageDto from(Message message, List<AttachmentDto> attachments) {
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
                message.getReplyPreview(),
                attachments != null ? List.copyOf(attachments) : List.of()
        );
    }
}
