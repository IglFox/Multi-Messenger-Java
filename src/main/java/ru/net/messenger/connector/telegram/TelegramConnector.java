package ru.net.messenger.connector.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.tdlight.client.SimpleTelegramClient;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.AbstractMessengerConnector;
import ru.net.messenger.connector.IncomingMessageEvent;
import ru.net.messenger.connector.telegram.TelegramMapper.ChatMeta;
import ru.net.messenger.connector.telegram.TelegramMapper.ExtractedTdContent;
import ru.net.messenger.connector.telegram.TelegramMapper.PresenceInfo;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.service.CryptoService;
import ru.net.messenger.service.FileService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Коннектор Telegram на базе TDLib (tdlight-java).
 * Адаптирует единый контракт {@link ru.net.messenger.connector.MessengerConnector}
 * поверх {@link TelegramSessionManager} и {@link TelegramMapper}.
 */
@Component
public class TelegramConnector extends AbstractMessengerConnector {

    private static final Logger log = LoggerFactory.getLogger(TelegramConnector.class);

    private final TelegramSessionManager sessionManager;
    private final TelegramMapper mapper;
    private final FileService fileService;
    private final ChatRepository chatRepository;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final Set<Long> selfSentAttachmentIds = ConcurrentHashMap.newKeySet();
    private final Set<Long> avatarSyncInProgress = ConcurrentHashMap.newKeySet();
    private final Map<Long, Instant> avatarSyncCooldownUntil = new ConcurrentHashMap<>();

    public TelegramConnector(
            CryptoService cryptoService,
            ObjectMapper objectMapper,
            TelegramSessionManager sessionManager,
            TelegramMapper mapper,
            FileService fileService,
            ChatRepository chatRepository,
            TransactionTemplate transactionTemplate,
            ApplicationEventPublisher eventPublisher
    ) {
        super(cryptoService, objectMapper);
        this.sessionManager = sessionManager;
        this.mapper = mapper;
        this.fileService = fileService;
        this.chatRepository = chatRepository;
        this.transactionTemplate = transactionTemplate;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public ProviderType provider() {
        return ProviderType.TELEGRAM;
    }

    @Override
    public AccountStatus initialStatus() {
        return AccountStatus.PENDING;
    }

    @Override
    public boolean requiresSessionDir() {
        return true;
    }

    @Override
    public void startSession(ConnectedAccount account, Map<String, Object> params) {
        Object phoneObj = params != null ? params.get("phone") : null;
        String phone = phoneObj != null ? String.valueOf(phoneObj) : account.getAccountIdentifier();
        sessionManager.startLogin(account, phone, this::handleIncomingMessage);
    }

    @Override
    public void submitAuthStep(ConnectedAccount account, String step, String value) {
        if ("code".equalsIgnoreCase(step)) {
            sessionManager.submitCode(account.getId(), value);
        } else if ("password".equalsIgnoreCase(step)) {
            sessionManager.submitPassword(account.getId(), value);
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported Telegram auth step: " + step);
        }
    }

    @Override
    public void restoreActiveSession(ConnectedAccount account) {
        if (account.getSessionPath() != null && !account.getSessionPath().isBlank()) {
            sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        }
    }

    @Override
    public void disconnect(Long accountId) {
        sessionManager.disconnect(accountId);
    }

    @Override
    public List<ExternalChat> syncChats(ConnectedAccount account) {
        SimpleTelegramClient client = sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        try {
            client.send(new TdApi.LoadChats(new TdApi.ChatListMain(), 50))
                    .exceptionally(ex -> null)
                    .get(15, TimeUnit.SECONDS);

            TdApi.Chats chats = client.send(new TdApi.GetChats(new TdApi.ChatListMain(), 50))
                    .get(15, TimeUnit.SECONDS);

            List<ExternalChat> result = new ArrayList<>();
            List<PendingAvatar> pendingAvatars = new ArrayList<>();
            for (int i = 0; i < chats.chatIds.length; i++) {
                if (i > 0) {
                    try {
                        Thread.sleep(150);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                long chatId = chats.chatIds[i];
                TdApi.Chat tdChat = client.send(new TdApi.GetChat(chatId)).get(10, TimeUnit.SECONDS);
                ChatType type = (tdChat.type instanceof TdApi.ChatTypePrivate)
                        ? ChatType.PRIVATE
                        : ChatType.GROUP;
                Instant lastAt = tdChat.lastMessage != null
                        ? Instant.ofEpochSecond(tdChat.lastMessage.date)
                        : null;
                String avatarPath = null;
                if (tdChat.photo != null && tdChat.photo.small != null) {
                    String avatarKey = "tg-chat-" + account.getId() + "-" + tdChat.id;
                    avatarPath = mapper.copyCachedAvatar(tdChat.photo.small, avatarKey, fileService);
                    if (avatarPath == null) {
                        pendingAvatars.add(new PendingAvatar(String.valueOf(tdChat.id), tdChat.photo.small, avatarKey));
                    }
                }
                PresenceInfo presence = new PresenceInfo(null, null);
                if (tdChat.type instanceof TdApi.ChatTypePrivate priv) {
                    try {
                        TdApi.User user = client.send(new TdApi.GetUser(priv.userId)).get(5, TimeUnit.SECONDS);
                        if (user != null) {
                            presence = mapper.mapUserStatus(user.status);
                        }
                    } catch (Exception ignored) {
                    }
                }
                mapper.cacheChatMeta(tdChat.id, tdChat.title, type);
                result.add(new ExternalChat(
                        String.valueOf(tdChat.id),
                        type,
                        tdChat.title,
                        lastAt,
                        avatarPath,
                        presence.status(),
                        presence.lastSeenAt()
                ));
            }
            startBackgroundAvatarSync(account.getId(), client, pendingAvatars);
            return result;
        } catch (Exception e) {
            throw providerError("Failed to sync Telegram chats", e);
        }
    }

    @Override
    public String resolveChatTitle(ConnectedAccount account, String externalChatId) {
        if (externalChatId == null || externalChatId.isBlank()) {
            return null;
        }
        try {
            long chatId = Long.parseLong(externalChatId);
            SimpleTelegramClient client = sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
            ChatMeta meta = mapper.resolveChatMeta(client, chatId);
            return (meta.title() != null && !meta.title().startsWith("Telegram #")) ? meta.title() : null;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public Map<String, List<ExternalMessage>> fetchMessagesForChats(
            ConnectedAccount account,
            List<String> externalChatIds,
            int limitPerChat
    ) {
        Map<String, List<ExternalMessage>> result = new java.util.LinkedHashMap<>();
        for (int i = 0; i < externalChatIds.size(); i++) {
            String chatId = externalChatIds.get(i);
            result.put(chatId, fetchMessages(account, chatId, limitPerChat));
            if (i + 1 < externalChatIds.size()) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return result;
    }

    @Override
    public List<ExternalMessage> fetchMessages(ConnectedAccount account, String externalChatId, int limit) {
        return fetchMessagesBefore(account, externalChatId, null, limit);
    }

    @Override
    public List<ExternalMessage> fetchMessagesBefore(
            ConnectedAccount account,
            String externalChatId,
            String beforeExternalId,
            int limit
    ) {
        if (limit <= 0 || externalChatId == null || externalChatId.isBlank()) {
            return List.of();
        }
        SimpleTelegramClient client = sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        try {
            long chatId = Long.parseLong(externalChatId);
            long fromMessageId = (beforeExternalId != null && !beforeExternalId.isBlank())
                    ? Long.parseLong(beforeExternalId)
                    : 0L;

            TdApi.Messages tdMessages = client.send(
                    new TdApi.GetChatHistory(chatId, fromMessageId, 0, Math.clamp(limit, 1, 100), false)
            ).get(10, TimeUnit.SECONDS);

            if (tdMessages == null || tdMessages.messages == null) {
                return List.of();
            }

            List<ExternalMessage> result = new ArrayList<>();
            for (TdApi.Message tdMsg : tdMessages.messages) {
                if (tdMsg == null || tdMsg.sendingState != null || (fromMessageId != 0L && tdMsg.id == fromMessageId)) {
                    continue;
                }
                ExtractedTdContent extracted = mapper.extractTdContent(tdMsg);
                if (extracted == null) {
                    continue;
                }
                result.add(mapper.toExternalMessage(client, tdMsg, extracted));
            }
            return result;
        } catch (Exception e) {
            log.debug("Failed to fetch Telegram history for chat {}: {}", externalChatId, e.getMessage());
            return List.of();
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
        SimpleTelegramClient client = sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        try {
            long chatId = Long.parseLong(externalChatId);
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

    @Override
    public String sendAttachment(
            ConnectedAccount account,
            String externalChatId,
            Path filePath,
            String fileName,
            String caption
    ) {
        SimpleTelegramClient client = sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        Path tempDir = null;
        try {
            long chatId = Long.parseLong(externalChatId);
            client.send(new TdApi.GetChat(chatId)).exceptionally(ex -> null).get(5, TimeUnit.SECONDS);

            Path uploadPath = filePath;
            if (fileName != null && !fileName.isBlank()) {
                tempDir = Files.createTempDirectory("tg-upload-");
                Path cleanCopy = tempDir.resolve(fileName);
                Files.copy(filePath, cleanCopy);
                uploadPath = cleanCopy;
            }

            var doc = new TdApi.InputMessageDocument();
            doc.document = new TdApi.InputDocument(
                    new TdApi.InputFileLocal(uploadPath.toAbsolutePath().toString()),
                    null,
                    false
            );
            doc.caption = new TdApi.FormattedText(caption != null ? caption : "", new TdApi.TextEntity[0]);

            var request = new TdApi.SendMessage();
            request.chatId = chatId;
            request.inputMessageContent = doc;

            TdApi.Message sent = client.sendMessage(request, true).get(30, TimeUnit.SECONDS);
            selfSentAttachmentIds.add(sent.id);
            return String.valueOf(sent.id);
        } catch (Exception e) {
            throw providerError("Failed to send Telegram attachment: " + e.getMessage(), e);
        } finally {
            if (tempDir != null) {
                try (var stream = Files.walk(tempDir)) {
                    stream.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                        }
                    });
                } catch (IOException ignored) {
                }
            }
        }
    }

    private void handleIncomingMessage(Long accountId, TdApi.Message tdMsg) {
        if (tdMsg == null || tdMsg.sendingState != null || selfSentAttachmentIds.remove(tdMsg.id)) {
            return;
        }
        ExtractedTdContent extracted = mapper.extractTdContent(tdMsg);
        if (extracted == null) {
            return;
        }

        SimpleTelegramClient client = sessionManager.getActiveClient(accountId);
        ChatMeta chatMeta = mapper.resolveChatMeta(client, tdMsg.chatId);

        if (extracted.file() == null) {
            eventPublisher.publishEvent(new IncomingMessageEvent(
                    accountId,
                    String.valueOf(tdMsg.chatId),
                    chatMeta.title(),
                    chatMeta.type(),
                    mapper.toExternalMessage(client, tdMsg, extracted)
            ));
            return;
        }

        Thread.startVirtualThread(() -> {
            Path downloadedPath = null;
            if (client != null) {
                try {
                    TdApi.File downloaded = client.send(
                            new TdApi.DownloadFile(extracted.file().id, 1, 0, 0, true)
                    ).get(30, TimeUnit.SECONDS);
                    if (downloaded != null && downloaded.local != null
                            && downloaded.local.isDownloadingCompleted
                            && downloaded.local.path != null && !downloaded.local.path.isBlank()) {
                        downloadedPath = Path.of(downloaded.local.path);
                    }
                } catch (Exception e) {
                    log.warn("Failed to download Telegram attachment for msg {}: {}", tdMsg.id, e.getMessage());
                }
            }
            eventPublisher.publishEvent(new IncomingMessageEvent(
                    accountId,
                    String.valueOf(tdMsg.chatId),
                    chatMeta.title(),
                    chatMeta.type(),
                    mapper.toExternalMessage(client, tdMsg, extracted),
                    downloadedPath,
                    extracted.fileName(),
                    extracted.mimeType()
            ));
        });
    }

    private void startBackgroundAvatarSync(
            Long accountId,
            SimpleTelegramClient client,
            List<PendingAvatar> pendingAvatars
    ) {
        Instant cooldown = avatarSyncCooldownUntil.get(accountId);
        if (cooldown != null && Instant.now().isBefore(cooldown)) {
            return;
        }
        if (pendingAvatars.isEmpty() || !avatarSyncInProgress.add(accountId)) {
            return;
        }
        Thread.startVirtualThread(() -> {
            try {
                for (int i = 0; i < pendingAvatars.size(); i++) {
                    if (sessionManager.getActiveClient(accountId) == null) {
                        break;
                    }
                    if (i > 0) {
                        try {
                            Thread.sleep(350);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                    PendingAvatar item = pendingAvatars.get(i);
                    try {
                        String avatarPath = mapper.downloadAvatar(client, item.file(), item.avatarKey(), fileService);
                        if (avatarPath != null && !avatarPath.isBlank()) {
                            transactionTemplate.executeWithoutResult(status ->
                                    chatRepository.findByConnectedAccountIdAndExternalChatId(accountId, item.externalChatId())
                                            .filter(c -> c.getAvatarPath() == null || c.getAvatarPath().isBlank())
                                            .ifPresent(c -> {
                                                c.setAvatarPath(avatarPath);
                                                chatRepository.save(c);
                                            })
                            );
                        }
                    } catch (IllegalStateException e) {
                        avatarSyncCooldownUntil.put(accountId, Instant.now().plusSeconds(600));
                        log.warn("Stopping background Telegram avatar sync for account {} ({}/{}) due to rate limit or timeout; cooling down for 10m",
                                accountId, i + 1, pendingAvatars.size());
                        break;
                    } catch (Exception e) {
                        log.debug("Background avatar download failed for chat {}: {}", item.externalChatId(), e.getMessage());
                    }
                }
            } finally {
                avatarSyncInProgress.remove(accountId);
            }
        });
    }

    private record PendingAvatar(String externalChatId, TdApi.File file, String avatarKey) {
    }
}
