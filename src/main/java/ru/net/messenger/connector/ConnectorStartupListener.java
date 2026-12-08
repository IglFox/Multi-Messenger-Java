package ru.net.messenger.connector;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ru.net.messenger.connector.model.ConnectorAccountContext;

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

    private final ActiveAccountProvider activeAccountProvider;
    private final ConnectorRegistry connectorRegistry;

    public ConnectorStartupListener(
            ActiveAccountProvider activeAccountProvider,
            ConnectorRegistry connectorRegistry
    ) {
        this.activeAccountProvider = activeAccountProvider;
        this.connectorRegistry = connectorRegistry;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        List<ConnectorAccountContext> activeAccounts = activeAccountProvider.findActiveAccounts();
        Semaphore semaphore = new Semaphore(MAX_CONCURRENT_RESTORES);
        for (ConnectorAccountContext account : activeAccounts) {
            connectorRegistry.find(account.provider()).ifPresent(connector ->
                    Thread.startVirtualThread(() -> {
                        boolean acquired = false;
                        try {
                            semaphore.acquire();
                            acquired = true;
                            connector.restoreActiveSession(account);
                            log.info("Auto-restored {} connector for account {}",
                                    account.provider(), account.accountId());
                        } catch (Exception e) {
                            log.warn("Failed to auto-restore {} connector for account {}: {}",
                                    account.provider(), account.accountId(), e.getMessage());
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
