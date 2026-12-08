package ru.net.messenger.connector;

import ru.net.messenger.connector.model.ConnectorAccountContext;

import java.util.List;

/**
 * Порт чтения активных аккаунтов для авто-восстановления при старте,
 * изолирующий пакет connector от JPA и Spring Data репозиториев.
 */
public interface ActiveAccountProvider {

    List<ConnectorAccountContext> findActiveAccounts();
}
