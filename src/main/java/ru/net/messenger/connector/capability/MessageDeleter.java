package ru.net.messenger.connector.capability;

import ru.net.messenger.connector.model.ConnectorAccountContext;

public interface MessageDeleter {

    void deleteMessage(
            ConnectorAccountContext account,
            String externalChatId,
            String externalMessageId,
            boolean forEveryone
    );

    default boolean supportsRevokeForEveryone() {
        return false;
    }
}
