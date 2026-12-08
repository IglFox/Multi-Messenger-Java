package ru.net.messenger.connector.capability;

import ru.net.messenger.connector.model.ConnectorAccountContext;

public interface MessageEditor {

    void editMessage(
            ConnectorAccountContext account,
            String externalChatId,
            String externalMessageId,
            String newBody
    );
}
