package ru.net.messenger.connector;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.repo.ConnectedAccountRepository;

import java.util.List;
import java.util.concurrent.Semaphore;

/**
 * Автоматически восстанавливает активные фоновые коннекторы после запуска приложения
 * через единый реестр {@link ConnectorRegistry}.
 */
@Component
public class ConnectorStartupListener {

    private static final Logger log = LoggerFactory.getLogger(ConnectorStartupListener.class);
    private static final int MAX_CONCURRENT_RESTORES = 4;

    private final ConnectedAccountRepository accountRepository;
    private final ConnectorRegistry connectorRegistry;

    public ConnectorStartupListener(
            ConnectedAccountRepository accountRepository,
            ConnectorRegistry connectorRegistry
    ) {
        this.accountRepository = accountRepository;
        this.connectorRegistry = connectorRegistry;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        List<ConnectedAccount> activeAccounts = accountRepository.findAllByStatus(AccountStatus.ACTIVE);
        Semaphore semaphore = new Semaphore(MAX_CONCURRENT_RESTORES);
        for (ConnectedAccount account : activeAccounts) {
            connectorRegistry.find(account.getProvider()).ifPresent(connector ->
                    Thread.startVirtualThread(() -> {
                        boolean acquired = false;
                        try {
                            semaphore.acquire();
                            acquired = true;
                            connector.restoreActiveSession(account);
                            log.info("Auto-restored {} connector for account {}",
                                    account.getProvider(), account.getId());
                        } catch (Exception e) {
                            log.warn("Failed to auto-restore {} connector for account {}: {}",
                                    account.getProvider(), account.getId(), e.getMessage());
                        } finally {
                            if (acquired) {
                                semaphore.release();
                            }
                        }
                    })
            );
        }
    }
}
