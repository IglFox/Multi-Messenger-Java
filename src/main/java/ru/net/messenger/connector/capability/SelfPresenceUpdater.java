package ru.net.messenger.connector.capability;

import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.domain.enums.PresenceStatus;

/**
 * Опциональная capability коннектора для управления собственным статусом пользователя (online/away/dnd/offline).
 */
public interface SelfPresenceUpdater {

    void updateSelfPresence(ConnectorAccountContext account, PresenceStatus status);

    /**
     * Возвращает true, если внешний сервер (например, Mattermost) сейчас держит ручной статус (manual = true),
     * который нельзя перетирать автоматическим переводом в ONLINE.
     */
    default boolean isServerManualStatus(Long accountId) {
        return false;
    }
}
