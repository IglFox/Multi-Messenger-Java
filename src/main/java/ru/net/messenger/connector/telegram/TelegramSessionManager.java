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
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.event.ConnectorEventSink;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.PresenceStatus;

import java.nio.file.Path;
import java.util.List;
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
    private final TelegramMapper mapper;
    private final TelegramRateLimitGuard rateLimitGuard;
    private final ConnectorEventSink eventSink;

    private final Map<Long, SimpleTelegramClient> activeClients = new ConcurrentHashMap<>();
    private final Map<Long, CompletableFuture<Void>> readyFutures = new ConcurrentHashMap<>();
    private final Map<Long, CompletableFuture<String>> pendingCodes = new ConcurrentHashMap<>();
    private final Map<Long, CompletableFuture<String>> pendingPasswords = new ConcurrentHashMap<>();
    private final ReentrantLock factoryLock = new ReentrantLock();

    private volatile SimpleTelegramClientFactory clientFactory;

    public TelegramSessionManager(
            TelegramMapper mapper,
            TelegramRateLimitGuard rateLimitGuard,
            ConnectorEventSink eventSink,
            @Value("${app.telegram.api-id}") int apiId,
            @Value("${app.telegram.api-hash}") String apiHash,
            @Value("${app.telegram.sessions-dir}") String sessionsDir,
            @Value("${app.telegram.use-test-dc:false}") boolean useTestDc
    ) {
        this.mapper = mapper;
        this.rateLimitGuard = rateLimitGuard;
        this.eventSink = eventSink;
        this.apiId = apiId;
        this.apiHash = apiHash;
        this.sessionsRoot = Path.of(sessionsDir);
        this.useTestDc = useTestDc;
    }

    public void startLogin(ConnectorAccountContext account, String phone, BiConsumer<Long, TdApi.Message> onNewMessage) {
        rateLimitGuard.initializeFromAccount(account);
        disconnect(account.accountId());
        activeClients.computeIfAbsent(
                account.accountId(),
                id -> ensureClientStarted(account, phone, onNewMessage, true)
        );
    }

    public SimpleTelegramClient getOrRestoreClient(ConnectorAccountContext account, BiConsumer<Long, TdApi.Message> onNewMessage) {
        rateLimitGuard.initializeFromAccount(account);
        SimpleTelegramClient client = activeClients.computeIfAbsent(
                account.accountId(),
                id -> ensureClientStarted(account, account.accountIdentifier(), onNewMessage, false)
        );
        CompletableFuture<Void> ready = readyFutures.get(account.accountId());
        if (ready != null && !ready.isDone()) {
            try {
                ready.get(15, TimeUnit.SECONDS);
            } catch (Exception e) {
                disconnect(account.accountId());
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Telegram session is not ready yet", e);
            }
        }
        return client;
    }

    public SimpleTelegramClient getActiveClient(Long accountId) {
        return activeClients.get(accountId);
    }

    public void setOnline(Long accountId, boolean online) {
        SimpleTelegramClient client = activeClients.get(accountId);
        if (client == null) {
            return;
        }
        client.send(new TdApi.SetOption("online", new TdApi.OptionValueBoolean(online)))
                .whenComplete((res, err) -> {
                    if (err != null) {
                        log.debug("Failed to set Telegram online={} for account {}: {}", online, accountId, err.getMessage());
                    } else {
                        eventSink.publish(new ConnectorEvent.SelfPresenceChangedEvent(
                                accountId,
                                online ? PresenceStatus.ONLINE : PresenceStatus.OFFLINE,
                                false
                        ));
                    }
                });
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
            ConnectorAccountContext account,
            String phone,
            BiConsumer<Long, TdApi.Message> onNewMessage,
            boolean initialLogin
    ) {
        if (apiId <= 0 || apiHash == null || apiHash.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "TELEGRAM_API_ID and TELEGRAM_API_HASH are not configured"
            );
        }

        SimpleTelegramClientFactory factory = getFactory();
        Path sessionDir = account.sessionPath() != null
                ? Path.of(account.sessionPath())
                : sessionsRoot.resolve("user-" + account.userId()).resolve("acc-" + account.accountId());

        TDLibSettings settings = TDLibSettings.create(new APIToken(apiId, apiHash));
        settings.setUseTestDatacenter(useTestDc);
        settings.setDatabaseDirectoryPath(sessionDir.resolve("data"));
        settings.setDownloadedFilesDirectoryPath(sessionDir.resolve("downloads"));
        settings.setChatInfoDatabaseEnabled(true);
        settings.setMessageDatabaseEnabled(true);
        settings.setFileDatabaseEnabled(true);

        SimpleTelegramClientBuilder builder = factory.builder(settings);
        Long accountId = account.accountId();
        CompletableFuture<Void> readyFuture = new CompletableFuture<>();
        readyFutures.put(accountId, readyFuture);

        builder.setClientInteraction(new WebClientInteraction(accountId));
        builder.addUpdateHandler(TdApi.UpdateAuthorizationState.class, update -> {
            if (update.authorizationState instanceof TdApi.AuthorizationStateReady) {
                readyFuture.complete(null);
                Thread.startVirtualThread(() -> {
                    updateAccountStatus(accountId, AccountStatus.ACTIVE);
                    setOnline(accountId, false);
                    if (initialLogin && !rateLimitGuard.isBlocked(accountId)) {
                        SimpleTelegramClient active = activeClients.get(accountId);
                        if (active != null) {
                            loadInitialChatsBounded(accountId, active);
                        }
                    }
                });
            } else if (update.authorizationState instanceof TdApi.AuthorizationStateClosed
                    || update.authorizationState instanceof TdApi.AuthorizationStateClosing) {
                readyFuture.completeExceptionally(new IllegalStateException("Telegram session closed"));
                if (readyFutures.remove(accountId, readyFuture)) {
                    activeClients.remove(accountId);
                    pendingCodes.remove(accountId);
                    pendingPasswords.remove(accountId);
                }
            }
        });
        builder.addUpdateHandler(TdApi.UpdateNewMessage.class, update ->
                Thread.startVirtualThread(() -> onNewMessage.accept(accountId, update.message)));
        builder.addUpdateHandler(TdApi.UpdateUserStatus.class, update ->
                Thread.startVirtualThread(() -> handleUserStatusUpdate(accountId, update)));
        builder.addUpdateHandler(TdApi.UpdateUser.class, update -> {
            if (update.user != null) {
                mapper.invalidateUser(update.user.id);
            }
        });
        builder.addUpdateHandler(TdApi.UpdateChatTitle.class, update -> {
            mapper.invalidateChatMeta(update.chatId);
            Thread.startVirtualThread(() -> handleChatTitleUpdate(accountId, update.chatId, update.title));
        });
        builder.addUpdateHandler(TdApi.UpdateMessageContent.class, update ->
                Thread.startVirtualThread(() -> handleMessageContentUpdate(accountId, update)));
        builder.addUpdateHandler(TdApi.UpdateDeleteMessages.class, update ->
                Thread.startVirtualThread(() -> handleDeleteMessagesUpdate(accountId, update)));
        builder.addUpdateHandler(TdApi.UpdateChatReadOutbox.class, update ->
                Thread.startVirtualThread(() -> eventSink.publish(new ConnectorEvent.ChatReadStateUpdatedEvent(
                        accountId,
                        String.valueOf(update.chatId),
                        String.valueOf(update.lastReadOutboxMessageId),
                        null,
                        null
                ))));
        builder.addUpdateHandler(TdApi.UpdateChatReadInbox.class, update ->
                Thread.startVirtualThread(() -> eventSink.publish(new ConnectorEvent.ChatReadStateUpdatedEvent(
                        accountId,
                        String.valueOf(update.chatId),
                        null,
                        String.valueOf(update.lastReadInboxMessageId),
                        update.unreadCount
                ))));

        try {
            return builder.build(AuthenticationSupplier.user(phone));
        } catch (RuntimeException e) {
            readyFutures.remove(accountId, readyFuture);
            pendingCodes.remove(accountId);
            pendingPasswords.remove(accountId);
            throw e;
        }
    }

    private void loadInitialChatsBounded(Long accountId, SimpleTelegramClient client) {
        try (TelegramRateLimitGuard.Permit ignored = rateLimitGuard.acquireHistoryPermit(accountId)) {
            client.send(new TdApi.LoadChats(new TdApi.ChatListMain(), 50))
                    .get(15, TimeUnit.SECONDS);
            log.info("Initial bounded LoadChats(50) completed for account {}", accountId);
        } catch (TelegramRateLimitGuard.TelegramRateLimitedException e) {
            log.debug("Skipping initial LoadChats for account {}: {}", accountId, e.getMessage());
        } catch (Exception e) {
            if (rateLimitGuard.isRateLimitError(e)) {
                rateLimitGuard.recordRateLimit(accountId, e);
            } else {
                log.debug("Initial LoadChats failed for account {}: {}", accountId, e.getMessage());
            }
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
        eventSink.publish(new ConnectorEvent.PresenceUpdatedEvent(
                accountId,
                String.valueOf(update.userId),
                presence.status(),
                presence.lastSeenAt()
        ));
    }

    private void handleChatTitleUpdate(Long accountId, long chatId, String title) {
        if (title == null || title.isBlank()) {
            return;
        }
        eventSink.publish(new ConnectorEvent.ChatUpsertedEvent(
                accountId,
                new ExternalChatDto(String.valueOf(chatId), null, title, null)
        ));
    }

    private void handleMessageContentUpdate(Long accountId, TdApi.UpdateMessageContent update) {
        if (update == null || update.newContent == null) {
            return;
        }
        String newBody = extractTextOrCaption(update.newContent);
        if (newBody == null) {
            return;
        }
        eventSink.publish(new ConnectorEvent.MessageEditedEvent(
                accountId,
                String.valueOf(update.chatId),
                String.valueOf(update.messageId),
                newBody,
                java.time.Instant.now()
        ));
    }

    private void handleDeleteMessagesUpdate(Long accountId, TdApi.UpdateDeleteMessages update) {
        if (update == null || !update.isPermanent || update.fromCache || update.messageIds == null || update.messageIds.length == 0) {
            return;
        }
        List<String> ids = new java.util.ArrayList<>(update.messageIds.length);
        for (long id : update.messageIds) {
            ids.add(String.valueOf(id));
        }
        eventSink.publish(new ConnectorEvent.MessageDeletedEvent(
                accountId,
                String.valueOf(update.chatId),
                ids
        ));
    }

    private static String extractTextOrCaption(TdApi.MessageContent content) {
        if (content instanceof TdApi.MessageText text && text.text != null) {
            return text.text.text;
        }
        if (content instanceof TdApi.MessageDocument doc && doc.caption != null) {
            return doc.caption.text;
        }
        if (content instanceof TdApi.MessagePhoto photo && photo.caption != null) {
            return photo.caption.text;
        }
        if (content instanceof TdApi.MessageVideo video && video.caption != null) {
            return video.caption.text;
        }
        if (content instanceof TdApi.MessageAudio audio && audio.caption != null) {
            return audio.caption.text;
        }
        if (content instanceof TdApi.MessageVoiceNote voice && voice.caption != null) {
            return voice.caption.text;
        }
        return null;
    }

    private void updateAccountStatus(Long accountId, AccountStatus status) {
        eventSink.publish(new ConnectorEvent.AccountStatusChangedEvent(accountId, status));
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
                    Thread.startVirtualThread(() -> updateAccountStatus(accountId, AccountStatus.WAIT_CODE));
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
                    Thread.startVirtualThread(() -> updateAccountStatus(accountId, AccountStatus.WAIT_PASSWORD));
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
