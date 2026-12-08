package ru.net.messenger.connector.model;

import java.nio.file.Path;

public record ExternalAttachmentDto(
        Path tempFilePath,
        String fileName,
        String mimeType
) {
}
