package ru.net.messenger.connector;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.service.CryptoService;
import ru.net.messenger.service.IncomingMessageService;
import ru.net.messenger.service.RealtimeEventService;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Коннектор личных аккаунтов Telegram на базе TDLight (TDLib).
 * Управляет жизненным циклом клиентов и асинхронным вводом кода / 2FA через CompletableFuture.
 */
@Component
public class TelegramConnector extends AbstractMessengerConnector {

    private static final Logger log = LoggerFactory.getLogger(TelegramConnector.class);

    private final int apiId;
    private final String apiHash;
    private final Path sessionsRoot;
    private final ConnectedAccountRepository accountRepository;
    private final IncomingMessageService incomingMessageService;
    private final RealtimeEventService realtimeEventService;
    private final TransactionTemplate transactionTemplate;

    private final Map<Long, SimpleTelegramClient> activeClients = new ConcurrentHashMap<>();
    private final Map<Long, CompletableFuture<Void>> readyFutures = new ConcurrentHashMap<>();
    private final Map<Long, CompletableFuture<String>> pendingCodes = new ConcurrentHashMap<>();
    private final Map<Long, CompletableFuture<String>> pendingPasswords = new ConcurrentHashMap<>();

    private volatile SimpleTelegramClientFactory clientFactory;

    public TelegramConnector(
            CryptoService cryptoService,
            ObjectMapper objectMapper,
            ConnectedAccountRepository accountRepository,
            IncomingMessageService incomingMessageService,
            RealtimeEventService realtimeEventService,
            TransactionTemplate transactionTemplate,
            @Value("${app.telegram.api-id}") int apiId,
            @Value("${app.telegram.api-hash}") String apiHash,
            @Value("${app.telegram.sessions-dir}") String sessionsDir
    ) {
        super(cryptoService, objectMapper);
        this.accountRepository = accountRepository;
        this.incomingMessageService = incomingMessageService;
        this.realtimeEventService = realtimeEventService;
        this.transactionTemplate = transactionTemplate;
        this.apiId = apiId;
        this.apiHash = apiHash;
        this.sessionsRoot = Path.of(sessionsDir);
    }

    @Override
    public ProviderType provider() {
        return ProviderType.TELEGRAM;
    }

    /**
     * Запускает сессию TDLib для номера телефона. Код подтверждения и 2FA передаются позже через REST.
     */
    public void startLogin(ConnectedAccount account, String phone) {
        SimpleTelegramClient client = ensureClientStarted(account, phone);
        activeClients.put(account.getId(), client);
    }

    public void submitCode(Long accountId, String code) {
        CompletableFuture<String> future = pendingCodes.remove(accountId);
        if (future == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Telegram is not waiting for a code");
        }
        future.complete(code);
    }

    public void submitPassword(Long accountId, String password) {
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

    @Override
    public List<ExternalChat> syncChats(ConnectedAccount account) {
        SimpleTelegramClient client = getOrRestoreClient(account);
        try {
            // Просим TDLib подгрузить верхние чаты в память перед чтением
            client.send(new TdApi.LoadChats(new TdApi.ChatListMain(), 50))
                    .exceptionally(ex -> null)
                    .get(15, TimeUnit.SECONDS);

            TdApi.Chats chats = client.send(new TdApi.GetChats(new TdApi.ChatListMain(), 50))
                    .get(15, TimeUnit.SECONDS);

            List<ExternalChat> result = new ArrayList<>();
            for (long chatId : chats.chatIds) {
                TdApi.Chat tdChat = client.send(new TdApi.GetChat(chatId)).get(10, TimeUnit.SECONDS);
                ChatType type = (tdChat.type instanceof TdApi.ChatTypePrivate)
                        ? ChatType.PRIVATE
                        : ChatType.GROUP;
                Instant lastAt = tdChat.lastMessage != null
                        ? Instant.ofEpochSecond(tdChat.lastMessage.date)
                        : null;
                result.add(new ExternalChat(String.valueOf(tdChat.id), type, tdChat.title, lastAt));
            }
            return result;
        } catch (Exception e) {
            throw providerError("Failed to sync Telegram chats", e);
        }
    }

    @Override
    public String sendMessage(
            ConnectedAccount account,
            String externalChatId,
            String subject,
            String body,
            String replyToExternalId
    ) {
        SimpleTelegramClient client = getOrRestoreClient(account);
        try {
            long chatId = Long.parseLong(externalChatId);
            // Убеждаемся, что чат загружен в память TDLib после возможного перезапуска сервера
            client.send(new TdApi.GetChat(chatId)).exceptionally(ex -> null).get(5, TimeUnit.SECONDS);

            var content = new TdApi.InputMessageText();
            content.text = new TdApi.FormattedText(body, new TdApi.TextEntity[0]);

            var request = new TdApi.SendMessage();
            request.chatId = chatId;
            request.inputMessageContent = content;
            if (replyToExternalId != null && !replyToExternalId.isBlank()) {
                var replyTo = new TdApi.InputMessageReplyToMessage();
                replyTo.messageId = Long.parseLong(replyToExternalId);
                request.replyTo = replyTo;
            }

            TdApi.Message sent = client.sendMessage(request, true).get(15, TimeUnit.SECONDS);
            return String.valueOf(sent.id);
        } catch (Exception e) {
            throw providerError("Failed to send Telegram message: " + e.getMessage(), e);
        }
    }

    private SimpleTelegramClient getOrRestoreClient(ConnectedAccount account) {
        SimpleTelegramClient client = activeClients.computeIfAbsent(
                account.getId(),
                id -> ensureClientStarted(account, account.getAccountIdentifier())
        );
        CompletableFuture<Void> ready = readyFutures.get(account.getId());
        if (ready != null && !ready.isDone()) {
            try {
                ready.get(15, TimeUnit.SECONDS);
            } catch (Exception e) {
                disconnect(account.getId());
                throw providerError("Telegram session is not ready yet", e);
            }
        }
        return client;
    }

    private SimpleTelegramClient ensureClientStarted(ConnectedAccount account, String phone) {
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
        builder.addUpdateHandler(TdApi.UpdateNewMessage.class, update -> handleIncomingMessage(accountId, update.message));

        return builder.build(AuthenticationSupplier.user(phone));
    }

    private void handleIncomingMessage(Long accountId, TdApi.Message tdMsg) {
        if (tdMsg == null || tdMsg.sendingState != null || !(tdMsg.content instanceof TdApi.MessageText textContent)) {
            return;
        }
        String text = textContent.text != null ? textContent.text.text : "";
        MessageDirection direction = tdMsg.isOutgoing ? MessageDirection.OUTGOING : MessageDirection.INCOMING;
        ChatType fallbackType = tdMsg.chatId < 0 ? ChatType.GROUP : ChatType.PRIVATE;
        String replyToExtId = null;
        if (tdMsg.replyTo instanceof TdApi.MessageReplyToMessage reply) {
            replyToExtId = String.valueOf(reply.messageId);
        }
        incomingMessageService.recordMessage(
                accountId,
                String.valueOf(tdMsg.chatId),
                "Telegram #" + tdMsg.chatId,
                fallbackType,
                String.valueOf(tdMsg.id),
                null,
                text,
                direction,
                Instant.ofEpochSecond(tdMsg.date),
                replyToExtId,
                null,
                null
        );
    }

    private synchronized SimpleTelegramClientFactory getFactory() {
        if (clientFactory == null) {
            try {
                Init.init();
                clientFactory = new SimpleTelegramClientFactory();
            } catch (Throwable e) {
                throw providerError("Failed to initialize TDLight native library", e);
            }
        }
        return clientFactory;
    }

    private void updateAccountStatus(Long accountId, AccountStatus status) {
        Long userId = transactionTemplate.execute(tx -> accountRepository.findById(accountId).map(acc -> {
            acc.setStatus(status);
            accountRepository.save(acc);
            return acc.getUser().getId();
        }).orElse(null));
        if (userId != null) {
            realtimeEventService.notifyAccountStatus(userId, accountId, ProviderType.TELEGRAM, status);
        }
    }

    @PreDestroy
    public void shutdown() {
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
                    CompletableFuture<String> future = new CompletableFuture<>();
                    pendingCodes.put(accountId, future);
                    yield future;
                }
                case ASK_PASSWORD -> {
                    updateAccountStatus(accountId, AccountStatus.WAIT_PASSWORD);
                    CompletableFuture<String> future = new CompletableFuture<>();
                    pendingPasswords.put(accountId, future);
                    yield future;
                }
                default -> CompletableFuture.completedFuture("");
            };
        }
    }
}
