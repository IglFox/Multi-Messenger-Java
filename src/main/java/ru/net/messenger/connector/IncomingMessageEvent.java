package ru.net.messenger.connector;

import ru.net.messenger.connector.MessengerConnector.ExternalMessage;
import ru.net.messenger.domain.enums.ChatType;

import java.nio.file.Path;

/**
 * Событие входящего сообщения от фонового коннектора (TDLib, Mattermost WS),
 * приведённого к единому DTO {@link ExternalMessage}.
 */
public record IncomingMessageEvent(
        Long accountId,
        String externalChatId,
        String chatTitle,
        ChatType chatType,
        ExternalMessage message,
        Path attachmentPath,
        String attachmentFileName,
        String attachmentMimeType
) {
    public IncomingMessageEvent(
            Long accountId,
            String externalChatId,
            String chatTitle,
            ChatType chatType,
            ExternalMessage message
    ) {
        this(accountId, externalChatId, chatTitle, chatType, message, null, null, null);
    }
}
