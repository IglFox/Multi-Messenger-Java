package ru.net.messenger.service;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.MessengerConnector;
import ru.net.messenger.connector.capability.SelfPresenceUpdater;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.PresenceMode;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.AccountDto;
import ru.net.messenger.repo.ConnectedAccountRepository;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Координирует собственный онлайн-статус пользователя между активностью вкладки браузера,
 * STOMP-сессиями и коннекторами (Telegram / Mattermost) с учётом параллельных родных клиентов.
 */
@Service
public class SelfPresenceService {

    private static final Logger log = LoggerFactory.getLogger(SelfPresenceService.class);
    private static final long DISCONNECT_GRACE_SECONDS = 25L;

    public enum BrowserActivityState {
        ACTIVE,
        IDLE,
        OFFLINE
    }

    private record AccountPresenceSnapshot(
            ConnectorAccountContext context,
            PresenceMode presenceMode,
            PresenceStatus selfPresence
    ) {
    }

    private final ConnectedAccountRepository accountRepository;
    private final ConnectorRegistry connectorRegistry;
    private final RealtimeEventService realtimeEventService;
    private final TransactionTemplate transactionTemplate;

    private final ConcurrentHashMap<Long, Set<String>> activeStompSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, BrowserActivityState> userBrowserStates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ScheduledFuture<?>> pendingOfflineTasks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ExecutorService> accountExecutors = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "self-presence-grace");
        t.setDaemon(true);
        return t;
    });

    public SelfPresenceService(
            ConnectedAccountRepository accountRepository,
            ConnectorRegistry connectorRegistry,
            RealtimeEventService realtimeEventService,
            TransactionTemplate transactionTemplate
    ) {
        this.accountRepository = accountRepository;
        this.connectorRegistry = connectorRegistry;
        this.realtimeEventService = realtimeEventService;
        this.transactionTemplate = transactionTemplate;
    }

    public void onStompConnected(Long userId, String sessionId) {
        if (userId == null || sessionId == null) {
            return;
        }
        ScheduledFuture<?> pending = pendingOfflineTasks.remove(userId);
        if (pending != null) {
            pending.cancel(false);
        }
        activeStompSessions.computeIfAbsent(userId, id -> ConcurrentHashMap.newKeySet()).add(sessionId);
    }

    public void onStompDisconnected(Long userId, String sessionId) {
        if (userId == null || sessionId == null) {
            return;
        }
        Set<String> sessions = activeStompSessions.get(userId);
        if (sessions != null) {
            sessions.remove(sessionId);
            if (!sessions.isEmpty()) {
                return;
            }
            activeStompSessions.remove(userId, sessions);
        }
        ScheduledFuture<?> prev = pendingOfflineTasks.remove(userId);
        if (prev != null) {
            prev.cancel(false);
        }
        ScheduledFuture<?> future = scheduler.schedule(() -> {
            pendingOfflineTasks.remove(userId);
            Set<String> current = activeStompSessions.get(userId);
            if (current == null || current.isEmpty()) {
                reportBrowserActivity(userId, BrowserActivityState.OFFLINE);
            }
        }, DISCONNECT_GRACE_SECONDS, TimeUnit.SECONDS);
        pendingOfflineTasks.put(userId, future);
    }

    public void reportBrowserActivity(Long userId, BrowserActivityState state) {
        if (userId == null || state == null) {
            return;
        }
        if (state == BrowserActivityState.ACTIVE) {
            ScheduledFuture<?> pending = pendingOfflineTasks.remove(userId);
            if (pending != null) {
                pending.cancel(false);
            }
        }
        userBrowserStates.put(userId, state);

        List<AccountPresenceSnapshot> accounts = transactionTemplate.execute(tx ->
                accountRepository.findAllByUserIdOrderByCreatedAtDesc(userId).stream()
                        .filter(acc -> acc.getStatus() == AccountStatus.ACTIVE)
                        .map(acc -> new AccountPresenceSnapshot(
                                JpaActiveAccountProvider.toContext(acc),
                                acc.getPresenceMode(),
                                acc.getSelfPresence()
                        ))
                        .toList()
        );
        if (accounts == null || accounts.isEmpty()) {
            return;
        }

        for (AccountPresenceSnapshot snap : accounts) {
            Long accId = snap.context().accountId();
            if (accId != null) {
                accountExecutors
                        .computeIfAbsent(accId, id -> Executors.newSingleThreadExecutor(Thread.ofVirtual().factory()))
                        .execute(() -> applyActivityToAccount(snap, state));
            }
        }
    }

    public AccountDto updateAccountPresence(
            Long userId,
            Long accountId,
            PresenceMode mode,
            PresenceStatus requestedStatus
    ) {
        if (mode == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "presenceMode is required");
        }

        record UpdateResult(AccountDto dto, ConnectorAccountContext ctx, PresenceStatus targetStatus) {
        }

        UpdateResult result = transactionTemplate.execute(tx -> {
            ConnectedAccount account = accountRepository.findByIdAndUserId(accountId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));

            PresenceStatus target = requestedStatus;
            if (account.getProvider() == ProviderType.TELEGRAM) {
                if (mode == PresenceMode.MANUAL) {
                    target = PresenceStatus.OFFLINE;
                } else {
                    BrowserActivityState currentState = userBrowserStates.getOrDefault(userId, BrowserActivityState.ACTIVE);
                    target = currentState == BrowserActivityState.ACTIVE
                            ? PresenceStatus.ONLINE
                            : PresenceStatus.OFFLINE;
                }
            } else if (account.getProvider() == ProviderType.MATTERMOST) {
                if (mode == PresenceMode.AUTO) {
                    target = PresenceStatus.ONLINE;
                } else if (target == null || target == PresenceStatus.UNKNOWN || target == PresenceStatus.RECENTLY) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Mattermost manual status must be ONLINE, AWAY, DND, or OFFLINE"
                    );
                }
            }

            account.setPresenceMode(mode);
            if (target != null) {
                account.setSelfPresence(target);
            }
            ConnectedAccount saved = accountRepository.save(account);
            return new UpdateResult(
                    AccountDto.from(saved),
                    JpaActiveAccountProvider.toContext(saved),
                    target
            );
        });

        if (result == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found");
        }

        realtimeEventService.notifyAccountSelfPresence(
                userId,
                result.dto().id(),
                result.dto().provider(),
                result.dto().presenceMode(),
                result.dto().selfPresence()
        );

        if (result.dto().status() == AccountStatus.ACTIVE && result.targetStatus() != null) {
            Thread.startVirtualThread(() -> pushToConnector(result.ctx(), result.targetStatus()));
        }

        return result.dto();
    }

    private void applyActivityToAccount(AccountPresenceSnapshot snap, BrowserActivityState state) {
        ConnectorAccountContext ctx = snap.context();
        MessengerConnector connector = connectorRegistry.find(ctx.provider()).orElse(null);
        if (!(connector instanceof SelfPresenceUpdater updater)) {
            return;
        }
        try {
            if (ctx.provider() == ProviderType.TELEGRAM) {
                PresenceStatus target = (snap.presenceMode() == PresenceMode.AUTO && state == BrowserActivityState.ACTIVE)
                        ? PresenceStatus.ONLINE
                        : PresenceStatus.OFFLINE;
                updater.updateSelfPresence(ctx, target);
            } else if (ctx.provider() == ProviderType.MATTERMOST) {
                if (snap.presenceMode() != PresenceMode.AUTO) {
                    return;
                }
                if (state == BrowserActivityState.ACTIVE) {
                    if (updater.isServerManualStatus(ctx.accountId())) {
                        return;
                    }
                    PresenceStatus cur = snap.selfPresence();
                    if (cur == PresenceStatus.AWAY || cur == PresenceStatus.OFFLINE || cur == PresenceStatus.UNKNOWN) {
                        updater.updateSelfPresence(ctx, PresenceStatus.ONLINE);
                    }
                }
                // При IDLE / OFFLINE в режиме AUTO в Mattermost ничего не шлём,
                // чтобы не выставлять manual=true и не ломать параллельные родные клиенты.
            }
        } catch (Exception e) {
            log.debug("Failed to apply browser activity {} to account {} ({}): {}",
                    state, ctx.accountId(), ctx.provider(), e.getMessage());
        }
    }

    private void pushToConnector(ConnectorAccountContext ctx, PresenceStatus targetStatus) {
        MessengerConnector connector = connectorRegistry.find(ctx.provider()).orElse(null);
        if (!(connector instanceof SelfPresenceUpdater updater)) {
            return;
        }
        try {
            updater.updateSelfPresence(ctx, targetStatus);
        } catch (Exception e) {
            log.debug("Failed to push manual presence {} to account {} ({}): {}",
                    targetStatus, ctx.accountId(), ctx.provider(), e.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
        accountExecutors.values().forEach(ExecutorService::shutdownNow);
        accountExecutors.clear();
    }
}
