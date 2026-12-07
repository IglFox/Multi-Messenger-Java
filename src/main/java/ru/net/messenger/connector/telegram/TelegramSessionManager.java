package ru.net.messenger.connector.telegram;

import it.tdlight.Init;
import it.tdlight.client.APIToken;
import it.tdlight.client.AuthenticationSupplier;
import it.tdlight.client.ClientInteraction;
import it.tdlight.client.InputParameter;
import it.tdlight.client.ParameterInfo;
import it.tdlight.client.SimpleTelegramClient;
import it.tdlight.client.SimpleTelegramClientBuilder;
import it.tdlight.client.SimpleTelegramClientFactory;
import it.tdlight.client.TDLibSettings;
import it.tdlight.jni.TdApi;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.service.RealtimeEventService;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;

/**
 * Управляет жизненным циклом нативных TDLib-клиентов, 2FA-авторизацией и статусами сессий.
 */
@Component
public class TelegramSessionManager {

    private static final Logger log = LoggerFactory.getLogger(TelegramSessionManager.class);

    private final int apiId;
    private final String apiHash;
    private final Path sessionsRoot;
    private final boolean useTestDc;
    private final ConnectedAccountRepository accountRepository;
    private final ChatRepository chatRepository;
    private final TelegramMapper mapper;
    private final RealtimeEventService realtimeEventService;
    private final TransactionTemplate transactionTemplate;

    private final Map<Long, SimpleTelegramClient> activeClients = new ConcurrentHashMap<>();
    private final Map<Long, CompletableFuture<Void>> readyFutures = new ConcurrentHashMap<>();
    private final Map<Long, CompletableFuture<String>> pendingCodes = new ConcurrentHashMap<>();
    private final Map<Long, CompletableFuture<String>> pendingPasswords = new ConcurrentHashMap<>();
    private final ReentrantLock factoryLock = new ReentrantLock();

    private volatile SimpleTelegramClientFactory clientFactory;

    public TelegramSessionManager(
            ConnectedAccountRepository accountRepository,
            ChatRepository chatRepository,
            TelegramMapper mapper,
            RealtimeEventService realtimeEventService,
            TransactionTemplate transactionTemplate,
            @Value("${app.telegram.api-id}") int apiId,
            @Value("${app.telegram.api-hash}") String apiHash,
            @Value("${app.telegram.sessions-dir}") String sessionsDir,
            @Value("${app.telegram.use-test-dc:false}") boolean useTestDc
    ) {
        this.accountRepository = accountRepository;
        this.chatRepository = chatRepository;
        this.mapper = mapper;
        this.realtimeEventService = realtimeEventService;
        this.transactionTemplate = transactionTemplate;
        this.apiId = apiId;
        this.apiHash = apiHash;
        this.sessionsRoot = Path.of(sessionsDir);
        this.useTestDc = useTestDc;
    }

    public void startLogin(ConnectedAccount account, String phone, BiConsumer<Long, TdApi.Message> onNewMessage) {
        disconnect(account.getId());
        activeClients.computeIfAbsent(
                account.getId(),
                id -> ensureClientStarted(account, phone, onNewMessage)
        );
    }

    public SimpleTelegramClient getOrRestoreClient(ConnectedAccount account, BiConsumer<Long, TdApi.Message> onNewMessage) {
        SimpleTelegramClient client = activeClients.computeIfAbsent(
                account.getId(),
                id -> ensureClientStarted(account, account.getAccountIdentifier(), onNewMessage)
        );
        CompletableFuture<Void> ready = readyFutures.get(account.getId());
        if (ready != null && !ready.isDone()) {
            try {
                ready.get(15, TimeUnit.SECONDS);
            } catch (Exception e) {
                disconnect(account.getId());
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Telegram session is not ready yet", e);
            }
        }
        return client;
    }

    public SimpleTelegramClient getActiveClient(Long accountId) {
        return activeClients.get(accountId);
    }

    public void submitCode(Long accountId, String code) {
        if (code == null || code.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Telegram code must not be blank");
        }
        CompletableFuture<String> future = pendingCodes.remove(accountId);
        if (future == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Telegram is not waiting for a code");
        }
        future.complete(code.trim());
    }

    public void submitPassword(Long accountId, String password) {
        if (password == null || password.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Telegram 2FA password must not be blank");
        }
        CompletableFuture<String> future = pendingPasswords.remove(accountId);
        if (future == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Telegram is not waiting for a 2FA password");
        }
        future.complete(password);
    }

    public void disconnect(Long accountId) {
        pendingCodes.remove(accountId);
        pendingPasswords.remove(accountId);
        readyFutures.remove(accountId);
        SimpleTelegramClient client = activeClients.remove(accountId);
        if (client != null) {
            try {
                client.close();
            } catch (Exception e) {
                log.warn("Error closing TDLib client for account {}", accountId, e);
            }
        }
    }

    private SimpleTelegramClient ensureClientStarted(
            ConnectedAccount account,
            String phone,
            BiConsumer<Long, TdApi.Message> onNewMessage
    ) {
        if (apiId <= 0 || apiHash == null || apiHash.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "TELEGRAM_API_ID and TELEGRAM_API_HASH are not configured"
            );
        }

        SimpleTelegramClientFactory factory = getFactory();
        Path sessionDir = account.getSessionPath() != null
                ? Path.of(account.getSessionPath())
                : sessionsRoot.resolve("user-" + account.getUser().getId()).resolve("acc-" + account.getId());

        TDLibSettings settings = TDLibSettings.create(new APIToken(apiId, apiHash));
        settings.setUseTestDatacenter(useTestDc);
        settings.setDatabaseDirectoryPath(sessionDir.resolve("data"));
        settings.setDownloadedFilesDirectoryPath(sessionDir.resolve("downloads"));

        SimpleTelegramClientBuilder builder = factory.builder(settings);
        Long accountId = account.getId();
        CompletableFuture<Void> readyFuture = new CompletableFuture<>();
        readyFutures.put(accountId, readyFuture);

        builder.setClientInteraction(new WebClientInteraction(accountId));
        builder.addUpdateHandler(TdApi.UpdateAuthorizationState.class, update -> {
            if (update.authorizationState instanceof TdApi.AuthorizationStateReady) {
                readyFuture.complete(null);
                updateAccountStatus(accountId, AccountStatus.ACTIVE);
            } else if (update.authorizationState instanceof TdApi.AuthorizationStateClosed
                    || update.authorizationState instanceof TdApi.AuthorizationStateClosing) {
                readyFuture.completeExceptionally(new IllegalStateException("Telegram session closed"));
                readyFutures.remove(accountId, readyFuture);
                activeClients.remove(accountId);
                pendingCodes.remove(accountId);
                pendingPasswords.remove(accountId);
            }
        });
        builder.addUpdateHandler(TdApi.UpdateNewMessage.class, update -> onNewMessage.accept(accountId, update.message));
        builder.addUpdateHandler(TdApi.UpdateUserStatus.class, update -> handleUserStatusUpdate(accountId, update));
        builder.addUpdateHandler(TdApi.UpdateUser.class, update -> {
            if (update.user != null) {
                mapper.invalidateUser(update.user.id);
            }
        });
        builder.addUpdateHandler(TdApi.UpdateChatTitle.class, update -> {
            mapper.invalidateChatMeta(update.chatId);
            handleChatTitleUpdate(accountId, update.chatId, update.title);
        });

        try {
            return builder.build(AuthenticationSupplier.user(phone));
        } catch (RuntimeException e) {
            readyFutures.remove(accountId, readyFuture);
            pendingCodes.remove(accountId);
            pendingPasswords.remove(accountId);
            throw e;
        }
    }

    private SimpleTelegramClientFactory getFactory() {
        factoryLock.lock();
        try {
            if (clientFactory == null) {
                try {
                    Init.init();
                    clientFactory = new SimpleTelegramClientFactory();
                } catch (Throwable e) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Failed to initialize TDLight native library", e);
                }
            }
            return clientFactory;
        } finally {
            factoryLock.unlock();
        }
    }

    private void handleUserStatusUpdate(Long accountId, TdApi.UpdateUserStatus update) {
        if (update == null) {
            return;
        }
        TelegramMapper.PresenceInfo presence = mapper.mapUserStatus(update.status);
        try {
            var updated = transactionTemplate.execute(tx ->
                    chatRepository.findByConnectedAccountIdAndExternalChatId(accountId, String.valueOf(update.userId))
                            .map(chat -> {
                                chat.setPresenceStatus(presence.status());
                                if (presence.lastSeenAt() != null) {
                                    chat.setLastSeenAt(presence.lastSeenAt());
                                }
                                chatRepository.save(chat);
                                return new Object[]{chat.getId(), chat.getConnectedAccount().getUser().getId(), chat.getLastSeenAt()};
                            })
                            .orElse(null)
            );
            if (updated != null) {
                realtimeEventService.notifyPresence(
                        (Long) updated[1],
                        (Long) updated[0],
                        presence.status(),
                        (java.time.Instant) updated[2]
                );
            }
        } catch (Exception e) {
            log.debug("Failed to handle Telegram status update for user {}: {}", update.userId, e.getMessage());
        }
    }

    private void handleChatTitleUpdate(Long accountId, long chatId, String title) {
        if (title == null || title.isBlank()) {
            return;
        }
        try {
            transactionTemplate.executeWithoutResult(tx ->
                    chatRepository.findByConnectedAccountIdAndExternalChatId(accountId, String.valueOf(chatId))
                            .ifPresent(chat -> {
                                chat.setTitle(title);
                                chatRepository.save(chat);
                            })
            );
        } catch (Exception e) {
            log.debug("Failed to update Telegram chat title {}: {}", chatId, e.getMessage());
        }
    }

    private void updateAccountStatus(Long accountId, AccountStatus status) {
        try {
            Long userId = transactionTemplate.execute(tx -> accountRepository.findById(accountId).map(acc -> {
                acc.setStatus(status);
                accountRepository.save(acc);
                return acc.getUser().getId();
            }).orElse(null));
            if (userId != null) {
                realtimeEventService.notifyAccountStatus(userId, accountId, ProviderType.TELEGRAM, status);
            }
        } catch (Exception e) {
            log.warn("Failed to update Telegram account {} status to {}: {}", accountId, status, e.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        pendingCodes.values().forEach(f -> f.cancel(true));
        pendingCodes.clear();
        pendingPasswords.values().forEach(f -> f.cancel(true));
        pendingPasswords.clear();
        readyFutures.values().forEach(f -> f.cancel(true));
        readyFutures.clear();
        activeClients.values().forEach(client -> {
            try {
                client.close();
            } catch (Exception ignored) {
            }
        });
        activeClients.clear();
        if (clientFactory != null) {
            clientFactory.close();
        }
    }

    private class WebClientInteraction implements ClientInteraction {

        private final Long accountId;

        WebClientInteraction(Long accountId) {
            this.accountId = accountId;
        }

        @Override
        public CompletableFuture<String> onParameterRequest(InputParameter parameter, ParameterInfo parameterInfo) {
            return switch (parameter) {
                case ASK_CODE -> {
                    updateAccountStatus(accountId, AccountStatus.WAIT_CODE);
                    CompletableFuture<String> future = new CompletableFuture<String>()
                            .orTimeout(5, TimeUnit.MINUTES)
                            .whenComplete((val, ex) -> {
                                if (ex != null) {
                                    pendingCodes.remove(accountId);
                                    disconnect(accountId);
                                }
                            });
                    pendingCodes.put(accountId, future);
                    yield future;
                }
                case ASK_PASSWORD -> {
                    updateAccountStatus(accountId, AccountStatus.WAIT_PASSWORD);
                    CompletableFuture<String> future = new CompletableFuture<String>()
                            .orTimeout(5, TimeUnit.MINUTES)
                            .whenComplete((val, ex) -> {
                                if (ex != null) {
                                    pendingPasswords.remove(accountId);
                                    disconnect(accountId);
                                }
                            });
                    pendingPasswords.put(accountId, future);
                    yield future;
                }
                default -> CompletableFuture.completedFuture("");
            };
        }
    }
}
