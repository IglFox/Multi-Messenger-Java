package ru.net.messenger.connector.model;

public record LoadHistoryCommand(
        String externalChatId,
        String cursor,
        int limit
) {
}
