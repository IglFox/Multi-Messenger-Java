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
        String senderAvatarUrl,
        String subject,
        String body,
        MessageDirection direction,
        Instant sentAt,
        String replyToExternalId,
        String threadRootExternalId,
        String replyPreview,
        List<AttachmentDto> attachments,
        Instant editedAt,
        Instant deletedAt
) {
    public MessageDto(
            Long id,
            Long chatId,
            String externalMessageId,
            ProviderType provider,
            String senderName,
            String senderAvatarUrl,
            String subject,
            String body,
            MessageDirection direction,
            Instant sentAt,
            String replyToExternalId,
            String threadRootExternalId,
            String replyPreview,
            List<AttachmentDto> attachments
    ) {
        this(id, chatId, externalMessageId, provider, senderName, senderAvatarUrl, subject, body, direction, sentAt,
                replyToExternalId, threadRootExternalId, replyPreview, attachments, null, null);
    }
    public static MessageDto from(Message message) {
        return from(message, List.of());
    }

    public static MessageDto from(Message message, ProviderType provider) {
        return from(message, provider, List.of());
    }

    public static MessageDto from(Message message, List<AttachmentDto> attachments) {
        return from(message, message.getChat().getConnectedAccount().getProvider(), attachments);
    }

    public static MessageDto from(Message message, ProviderType provider, List<AttachmentDto> attachments) {
        String sender = message.getSenderMember() != null
                ? message.getSenderMember().getDisplayName()
                : null;
        String senderAvatarUrl = (message.getSenderMember() != null
                && message.getSenderMember().getAvatarPath() != null
                && !message.getSenderMember().getAvatarPath().isBlank())
                ? "/api/files/members/" + message.getSenderMember().getId() + "/avatar"
                : null;

        return new MessageDto(
                message.getId(),
                message.getChat().getId(),
                message.getExternalMessageId(),
                provider,
                sender,
                senderAvatarUrl,
                message.getSubject(),
                message.getBody(),
                message.getDirection(),
                message.getSentAt(),
                message.getReplyToExternalId(),
                message.getThreadRootExternalId(),
                message.getReplyPreview(),
                attachments != null ? List.copyOf(attachments) : List.of(),
                message.getEditedAt(),
                message.getDeletedAt()
        );
    }
}
