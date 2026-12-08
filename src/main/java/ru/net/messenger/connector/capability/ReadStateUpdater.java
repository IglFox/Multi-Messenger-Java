package ru.net.messenger.connector.capability;

import ru.net.messenger.connector.model.ConnectorAccountContext;

public interface ReadStateUpdater {

    void markAsRead(
            ConnectorAccountContext account,
            String externalChatId,
            String lastReadExternalMessageId
    );

    default boolean supportsOutgoingReadReceipts() {
        return false;
    }
}
