package ru.net.messenger.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ConnectedAccountRepository extends JpaRepository<ConnectedAccount, Long> {

    List<ConnectedAccount> findAllByUserIdOrderByCreatedAtDesc(Long userId);

    List<ConnectedAccount> findAllByStatus(AccountStatus status);

    Optional<ConnectedAccount> findByIdAndUserId(Long id, Long userId);

    boolean existsByUserIdAndProviderAndAccountIdentifier(
            Long userId,
            ProviderType provider,
            String accountIdentifier
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE ConnectedAccount a
            SET a.rateLimitUntil = :rateLimitUntil,
                a.rateLimitReason = :rateLimitReason
            WHERE a.id = :accountId
            """)
    int updateRateLimit(
            @Param("accountId") Long accountId,
            @Param("rateLimitUntil") Instant rateLimitUntil,
            @Param("rateLimitReason") String rateLimitReason
    );
}
