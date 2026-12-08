package ru.net.messenger.connector.model;

import ru.net.messenger.domain.enums.MessageDirection;

import java.time.Instant;
import java.util.List;

public record ExternalMessageDto(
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
        String senderAvatarPath,
        List<ExternalAttachmentDto> attachments
) {
    public ExternalMessageDto {
        attachments = attachments != null ? List.copyOf(attachments) : List.of();
    }

    public ExternalMessageDto(
            String externalMessageId,
            String senderExternalId,
            String senderName,
            String subject,
            String body,
            MessageDirection direction,
            Instant sentAt
    ) {
        this(externalMessageId, senderExternalId, senderName, subject, body, direction, sentAt,
                null, null, null, null, List.of());
    }

    public ExternalMessageDto(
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
        this(externalMessageId, senderExternalId, senderName, subject, body, direction, sentAt,
                replyToExternalId, threadRootExternalId, replyPreview, null, List.of());
    }

    public ExternalMessageDto(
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
        this(externalMessageId, senderExternalId, senderName, subject, body, direction, sentAt,
                replyToExternalId, threadRootExternalId, replyPreview, senderAvatarPath, List.of());
    }
}
