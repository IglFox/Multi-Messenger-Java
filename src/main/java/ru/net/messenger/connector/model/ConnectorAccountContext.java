package ru.net.messenger.connector.model;

import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;

/**
 * Независимый от JPA-сущностей контекст подключённого аккаунта для коннекторов.
 */
public record ConnectorAccountContext(
        Long accountId,
        Long userId,
        ProviderType provider,
        String accountIdentifier,
        String encryptedCredentials,
        String sessionPath,
        Instant rateLimitUntil
) {
}
