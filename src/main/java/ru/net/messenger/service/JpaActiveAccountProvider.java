package ru.net.messenger.service;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.net.messenger.connector.ActiveAccountProvider;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.repo.ConnectedAccountRepository;

import java.util.List;

@Component
public class JpaActiveAccountProvider implements ActiveAccountProvider {

    private final ConnectedAccountRepository accountRepository;

    public JpaActiveAccountProvider(ConnectedAccountRepository accountRepository) {
        this.accountRepository = accountRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ConnectorAccountContext> findActiveAccounts() {
        return accountRepository.findAllByStatus(AccountStatus.ACTIVE).stream()
                .map(JpaActiveAccountProvider::toContext)
                .toList();
    }

    public static ConnectorAccountContext toContext(ConnectedAccount account) {
        return new ConnectorAccountContext(
                account.getId(),
                account.getUser().getId(),
                account.getProvider(),
                account.getAccountIdentifier(),
                account.getEncryptedCredentials(),
                account.getSessionPath(),
                account.getRateLimitUntil()
        );
    }
}
