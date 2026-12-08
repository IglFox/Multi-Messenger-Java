package ru.net.messenger.dto;

public record MarkChatReadRequest(
        String lastReadExternalMessageId
) {
}
