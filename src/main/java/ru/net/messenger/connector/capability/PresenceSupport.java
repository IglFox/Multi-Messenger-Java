package ru.net.messenger.connector.capability;

import ru.net.messenger.connector.model.ConnectorAccountContext;

public interface PresenceSupport {

    default void refreshPresence(ConnectorAccountContext account) {
    }
}
