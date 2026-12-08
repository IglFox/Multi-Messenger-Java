package ru.net.messenger.connector.capability;

import ru.net.messenger.connector.model.ConnectorAccountContext;

public interface AvatarSupport {

    default void syncAvatars(ConnectorAccountContext account) {
    }
}
