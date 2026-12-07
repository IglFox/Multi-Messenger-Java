package ru.net.messenger.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ProviderType;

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
}
