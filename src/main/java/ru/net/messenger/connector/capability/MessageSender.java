package ru.net.messenger.connector.capability;

import ru.net.messenger.connector.model.ConnectorAccountContext;

import java.nio.file.Path;

public interface MessageSender {

    default String sendMessage(ConnectorAccountContext account, String externalChatId, String subject, String body) {
        return sendMessage(account, externalChatId, subject, body, null);
    }

    String sendMessage(
            ConnectorAccountContext account,
            String externalChatId,
            String subject,
            String body,
            String replyToExternalId
    );

    default String sendAttachment(
            ConnectorAccountContext account,
            String externalChatId,
            Path filePath,
            String fileName,
            String caption
    ) {
        return null;
    }
}
