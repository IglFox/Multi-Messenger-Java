package ru.net.messenger.dto;

import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;

public record AccountDto(
        Long id,
        ProviderType provider,
        String accountIdentifier,
        AccountStatus status,
        Instant createdAt,
        Instant rateLimitUntil,
        String rateLimitReason
) {
    public static AccountDto from(ConnectedAccount account) {
        return new AccountDto(
                account.getId(),
                account.getProvider(),
                account.getAccountIdentifier(),
                account.getStatus(),
                account.getCreatedAt(),
                account.getRateLimitUntil(),
                account.getRateLimitReason()
        );
    }
}
