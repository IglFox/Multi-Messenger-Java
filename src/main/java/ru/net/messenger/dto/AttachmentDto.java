package ru.net.messenger.dto;

import ru.net.messenger.domain.Attachment;

public record AttachmentDto(
        Long id,
        Long messageId,
        String fileName,
        String contentType,
        long sizeBytes,
        String downloadUrl
) {
    public static AttachmentDto from(Attachment attachment) {
        return new AttachmentDto(
                attachment.getId(),
                attachment.getMessage().getId(),
                attachment.getFileName(),
                attachment.getMimeType(),
                attachment.getFileSize(),
                "/api/files/" + attachment.getId()
        );
    }
}
