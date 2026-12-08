package ru.net.messenger.dto;

import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.PresenceMode;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;

public record AccountDto(
        Long id,
        ProviderType provider,
        String accountIdentifier,
        AccountStatus status,
        Instant createdAt,
        Instant rateLimitUntil,
        String rateLimitReason,
        PresenceMode presenceMode,
        PresenceStatus selfPresence,
        boolean supportsEdit,
        boolean supportsDelete,
        boolean supportsRevokeForEveryone,
        boolean supportsOutgoingReadReceipts
) {
    public static AccountDto from(ConnectedAccount account) {
        return from(account, null);
    }

    public static AccountDto from(ConnectedAccount account, ConnectorRegistry registry) {
        ProviderType provider = account.getProvider();
        return new AccountDto(
                account.getId(),
                provider,
                account.getAccountIdentifier(),
                account.getStatus(),
                account.getCreatedAt(),
                account.getRateLimitUntil(),
                account.getRateLimitReason(),
                account.getPresenceMode(),
                account.getSelfPresence(),
                registry != null && registry.supportsEdit(provider),
                registry != null && registry.supportsDelete(provider),
                registry != null && registry.supportsRevokeForEveryone(provider),
                registry != null && registry.supportsOutgoingReadReceipts(provider)
        );
    }
}
