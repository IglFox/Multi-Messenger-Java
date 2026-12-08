package ru.net.messenger.connector.capability;

import ru.net.messenger.connector.model.ConnectorAccountContext;

import java.nio.file.Path;

public interface AttachmentLoader {

    default Path downloadAttachment(ConnectorAccountContext account, String externalChatId, String externalMessageId) {
        return null;
    }
}
