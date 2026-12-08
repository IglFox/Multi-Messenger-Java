package ru.net.messenger.connector.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.tdlight.client.SimpleTelegramClient;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.AbstractMessengerConnector;
import ru.net.messenger.connector.ConnectorCapabilities;
import ru.net.messenger.connector.capability.AvatarSupport;
import ru.net.messenger.connector.capability.HistoryLoader;
import ru.net.messenger.connector.capability.MessageDeleter;
import ru.net.messenger.connector.capability.MessageEditor;
import ru.net.messenger.connector.capability.MessageSender;
import ru.net.messenger.connector.capability.ReadStateUpdater;
import ru.net.messenger.connector.capability.SelfPresenceUpdater;
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.event.ConnectorEventSink;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.ExternalAttachmentDto;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.HistoryPageResult;
import ru.net.messenger.connector.model.IngestionSource;
import ru.net.messenger.connector.model.LoadHistoryCommand;
import ru.net.messenger.connector.telegram.TelegramMapper.ChatMeta;
import ru.net.messenger.connector.telegram.TelegramMapper.ExtractedTdContent;
import ru.net.messenger.connector.telegram.TelegramMapper.PresenceInfo;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;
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
public class TelegramConnector extends AbstractMessengerConnector
        implements MessageSender, MessageEditor, MessageDeleter, ReadStateUpdater,
        HistoryLoader, AvatarSupport, SelfPresenceUpdater {

    private static final Logger log = LoggerFactory.getLogger(TelegramConnector.class);

    private static final ConnectorCapabilities CAPABILITIES =
            new ConnectorCapabilities(true, false, false, true);
    private static final long MAX_ATTACHMENT_BYTES = 10L * 1024 * 1024;

    private final TelegramSessionManager sessionManager;
    private final TelegramMapper mapper;
    private final TelegramRateLimitGuard rateLimitGuard;
    private final FileService fileService;
    private final ConnectorEventSink eventSink;
    private final Path sessionsRoot;
    private final Set<Long> selfSentAttachmentIds = ConcurrentHashMap.newKeySet();
    private final Set<Long> avatarSyncInProgress = ConcurrentHashMap.newKeySet();

    public TelegramConnector(
            CryptoService cryptoService,
            ObjectMapper objectMapper,
            TelegramSessionManager sessionManager,
            TelegramMapper mapper,
            TelegramRateLimitGuard rateLimitGuard,
            FileService fileService,
            ConnectorEventSink eventSink,
            @Value("${app.telegram.sessions-dir:./tdlib-sessions}") String sessionsDir
    ) {
        super(cryptoService, objectMapper);
        this.sessionManager = sessionManager;
        this.mapper = mapper;
        this.rateLimitGuard = rateLimitGuard;
        this.fileService = fileService;
        this.eventSink = eventSink;
        this.sessionsRoot = Path.of(sessionsDir);
    }

    @Override
    public ProviderType providerType() {
        return ProviderType.TELEGRAM;
    }

    @Override
    public AccountStatus initialStatus() {
        return AccountStatus.PENDING;
    }

    @Override
    public ConnectorCapabilities capabilities() {
        return CAPABILITIES;
    }

    @Override
    public String prepareSessionPath(Long userId, Long accountId) {
        return sessionsRoot.resolve("user-" + userId).resolve("acc-" + accountId).toString();
    }

    @Override
    public boolean isPlaceholderTitle(String title) {
        return title != null && title.startsWith("Telegram #");
    }

    @Override
    public void updateSelfPresence(ConnectorAccountContext account, PresenceStatus status) {
        if (account == null || account.accountId() == null) {
            return;
        }
        boolean online = status == PresenceStatus.ONLINE;
        sessionManager.setOnline(account.accountId(), online);
    }

    @Override
    public void startSession(ConnectorAccountContext account, Map<String, Object> params) {
        Object phoneObj = params != null ? params.get("phone") : null;
        String phone = phoneObj != null ? String.valueOf(phoneObj) : account.accountIdentifier();
        sessionManager.startLogin(account, phone, this::handleIncomingMessage);
    }

    @Override
    public void submitAuthStep(ConnectorAccountContext account, String step, String value) {
        if ("code".equalsIgnoreCase(step)) {
            sessionManager.submitCode(account.accountId(), value);
        } else if ("password".equalsIgnoreCase(step)) {
            sessionManager.submitPassword(account.accountId(), value);
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported Telegram auth step: " + step);
        }
    }

    @Override
    public void restoreActiveSession(ConnectorAccountContext account) {
        if (account.sessionPath() != null && !account.sessionPath().isBlank()) {
            sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        }
    }

    @Override
    public void disconnect(Long accountId) {
        sessionManager.disconnect(accountId);
    }

    @Override
    public List<ExternalChatDto> syncChats(ConnectorAccountContext account) {
        SimpleTelegramClient client = sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        try {
            if (!rateLimitGuard.isBlocked(account.accountId())) {
                try (TelegramRateLimitGuard.Permit ignored = rateLimitGuard.acquireHistoryPermit(account.accountId())) {
                    client.send(new TdApi.LoadChats(new TdApi.ChatListMain(), 50))
                            .exceptionally(ex -> null)
                            .get(15, TimeUnit.SECONDS);
                } catch (TelegramRateLimitGuard.TelegramRateLimitedException e) {
                    log.debug("Skipping LoadChats for rate-limited account {}", account.accountId());
                } catch (Exception e) {
                    if (rateLimitGuard.isRateLimitError(e)) {
                        rateLimitGuard.recordRateLimit(account.accountId(), e);
                    }
                }
            }

            TdApi.Chats chats = client.send(new TdApi.GetChats(new TdApi.ChatListMain(), 50))
                    .get(15, TimeUnit.SECONDS);

            List<ExternalChatDto> result = new ArrayList<>();
            List<PendingAvatar> pendingAvatars = new ArrayList<>();
            for (int i = 0; i < chats.chatIds.length; i++) {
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
                    String avatarKey = "tg-chat-" + account.accountId() + "-" + tdChat.id;
                    avatarPath = mapper.copyCachedAvatar(tdChat.photo.small, avatarKey, fileService);
                    if (avatarPath == null && !rateLimitGuard.isBlocked(account.accountId())) {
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
                result.add(new ExternalChatDto(
                        String.valueOf(tdChat.id),
                        type,
                        tdChat.title,
                        lastAt,
                        avatarPath,
                        presence.status(),
                        presence.lastSeenAt(),
                        tdChat.lastReadOutboxMessageId > 0 ? String.valueOf(tdChat.lastReadOutboxMessageId) : null,
                        tdChat.lastReadInboxMessageId > 0 ? String.valueOf(tdChat.lastReadInboxMessageId) : null,
                        tdChat.unreadCount
                ));
            }
            startBackgroundAvatarSync(account.accountId(), client, pendingAvatars);
            return result;
        } catch (Exception e) {
            if (rateLimitGuard.isRateLimitError(e)) {
                rateLimitGuard.recordRateLimit(account.accountId(), e);
            }
            throw providerError("Failed to sync Telegram chats", e);
        }
    }

    @Override
    public String resolveChatTitle(ConnectorAccountContext account, String externalChatId) {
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
    public Map<String, List<ExternalMessageDto>> fetchMessagesForChats(
            ConnectorAccountContext account,
            List<String> externalChatIds,
            int limitPerChat
    ) {
        SimpleTelegramClient client = sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        Map<String, List<ExternalMessageDto>> result = new java.util.LinkedHashMap<>();
        for (String chatIdStr : externalChatIds) {
            try {
                long chatId = Long.parseLong(chatIdStr);
                TdApi.Messages local = client.send(
                        new TdApi.GetChatHistory(chatId, 0L, 0, Math.clamp(limitPerChat, 1, 100), true)
                ).get(5, TimeUnit.SECONDS);
                result.put(chatIdStr, mapMessages(account.accountId(), client, local, 0L).messages());
            } catch (Exception e) {
                result.put(chatIdStr, List.of());
            }
        }
        return result;
    }

    @Override
    public List<ExternalMessageDto> fetchMessages(ConnectorAccountContext account, String externalChatId, int limit) {
        return loadHistoryBefore(account, new LoadHistoryCommand(externalChatId, null, limit)).messages();
    }

    @Override
    public HistoryPageResult loadHistoryBefore(ConnectorAccountContext account, LoadHistoryCommand command) {
        if (command == null || command.limit() <= 0 || command.externalChatId() == null || command.externalChatId().isBlank()) {
            return HistoryPageResult.success(List.of(), command != null ? command.cursor() : null, false);
        }
        SimpleTelegramClient client = sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        return loadHistoryPageWithClient(account.accountId(), client, command.externalChatId(), command.cursor(), command.limit());
    }

    HistoryPageResult loadHistoryPageWithClient(
            Long accountId,
            SimpleTelegramClient client,
            String externalChatId,
            String cursor,
            int limit
    ) {
        if (limit <= 0 || externalChatId == null || externalChatId.isBlank()) {
            return HistoryPageResult.success(List.of(), cursor, false);
        }
        long chatId = Long.parseLong(externalChatId);
        long fromMessageId = (cursor != null && !cursor.isBlank()) ? Long.parseLong(cursor) : 0L;
        int localLimit = Math.clamp(limit, 50, 100);

        // Фаза 1: локальный кеш TDLib (onlyLocal = true), бесплатно по лимитам и без сетевого семафора
        try {
            TdApi.Messages localMessages = client.send(
                    new TdApi.GetChatHistory(chatId, fromMessageId, 0, localLimit, true)
            ).get(10, TimeUnit.SECONDS);
            MappedBatch localBatch = mapMessages(accountId, client, localMessages, fromMessageId);
            if (!localBatch.messages().isEmpty()) {
                log.debug("TDLib onlyLocal=true hit for account {} chat {} cursor {}: {} messages",
                        accountId, chatId, fromMessageId, localBatch.messages().size());
                String nextCursor = localBatch.minMessageId() != null
                        ? String.valueOf(localBatch.minMessageId())
                        : cursor;
                return HistoryPageResult.success(localBatch.messages(), nextCursor, false);
            }
            log.debug("TDLib onlyLocal=true miss (0 messages) for account {} chat {} cursor {}",
                    accountId, chatId, fromMessageId);
        } catch (Exception e) {
            log.debug("TDLib onlyLocal=true failed for account {} chat {}: {}", accountId, chatId, e.getMessage());
        }

        // Фаза 2: ровно один сетевой запрос (onlyLocal = false) под TelegramRateLimitGuard
        try (TelegramRateLimitGuard.Permit ignored = rateLimitGuard.acquireHistoryPermit(accountId)) {
            log.info("TDLib network GetChatHistory(onlyLocal=false) for account {} chat {} fromMessageId={} limit=100",
                    accountId, chatId, fromMessageId);
            TdApi.Messages remoteMessages = client.send(
                    new TdApi.GetChatHistory(chatId, fromMessageId, 0, 100, false)
            ).get(15, TimeUnit.SECONDS);

            MappedBatch remoteBatch = mapMessages(accountId, client, remoteMessages, fromMessageId);
            boolean rawEmpty = remoteMessages == null || remoteMessages.messages == null || remoteMessages.messages.length == 0;
            if (rawEmpty) {
                log.info("TDLib network GetChatHistory returned 0 messages for account {} chat {} -> fullySynced=true",
                        accountId, chatId);
                return HistoryPageResult.success(List.of(), cursor, true);
            }
            String nextCursor = remoteBatch.minMessageId() != null
                    ? String.valueOf(remoteBatch.minMessageId())
                    : cursor;
            return HistoryPageResult.success(remoteBatch.messages(), nextCursor, false);
        } catch (TelegramRateLimitGuard.TelegramRateLimitedException e) {
            log.info("Skipping network GetChatHistory for rate-limited account {} until {}",
                    accountId, e.getBlockedUntil());
            return HistoryPageResult.rateLimited(e.getBlockedUntil(), cursor);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return HistoryPageResult.success(List.of(), cursor, false);
        } catch (Exception e) {
            if (rateLimitGuard.isRateLimitError(e)) {
                Instant until = rateLimitGuard.recordRateLimit(accountId, e);
                return HistoryPageResult.rateLimited(until, cursor);
            }
            log.debug("Failed to fetch Telegram history for chat {}: {}", externalChatId, e.getMessage());
            return HistoryPageResult.success(List.of(), cursor, false);
        }
    }

    private MappedBatch mapMessages(
            Long accountId,
            SimpleTelegramClient client,
            TdApi.Messages tdMessages,
            long fromMessageId
    ) {
        if (tdMessages == null || tdMessages.messages == null || tdMessages.messages.length == 0) {
            return new MappedBatch(List.of(), null);
        }
        List<ExternalMessageDto> result = new ArrayList<>();
        Long minId = null;
        for (TdApi.Message tdMsg : tdMessages.messages) {
            if (tdMsg == null || tdMsg.sendingState != null || (fromMessageId != 0L && tdMsg.id == fromMessageId)) {
                continue;
            }
            if (minId == null || tdMsg.id < minId) {
                minId = tdMsg.id;
            }
            ExtractedTdContent extracted = mapper.extractTdContent(tdMsg);
            if (extracted == null) {
                continue;
            }
            Path downloadedPath = downloadAttachment(accountId, client, extracted.file(), tdMsg.id);
            ExternalMessageDto dto = downloadedPath != null
                    ? mapper.toExternalMessage(
                            client,
                            tdMsg,
                            extracted,
                            List.of(new ExternalAttachmentDto(downloadedPath, extracted.fileName(), extracted.mimeType()))
                    )
                    : mapper.toExternalMessage(client, tdMsg, extracted);
            result.add(dto);
        }
        return new MappedBatch(result, minId);
    }

    private Path downloadAttachment(Long accountId, SimpleTelegramClient client, TdApi.File file, long messageId) {
        if (file == null) {
            return null;
        }
        if (file.local != null && file.local.isDownloadingCompleted
                && file.local.path != null && !file.local.path.isBlank()) {
            return Path.of(file.local.path);
        }
        long knownSize = file.size > 0 ? file.size : file.expectedSize;
        if (knownSize > MAX_ATTACHMENT_BYTES) {
            log.debug("Skipping Telegram attachment download for msg {}: size {} exceeds 10 MB limit", messageId, knownSize);
            return null;
        }
        if (client == null || (accountId != null && rateLimitGuard.isBlocked(accountId))) {
            return null;
        }
        try (TelegramRateLimitGuard.Permit ignored = rateLimitGuard.acquireDownloadPermit(accountId)) {
            TdApi.File downloaded = client.send(
                    new TdApi.DownloadFile(file.id, 1, 0, 0, true)
            ).get(30, TimeUnit.SECONDS);
            if (downloaded != null && downloaded.local != null
                    && downloaded.local.isDownloadingCompleted
                    && downloaded.local.path != null && !downloaded.local.path.isBlank()) {
                return Path.of(downloaded.local.path);
            }
        } catch (TelegramRateLimitGuard.TelegramRateLimitedException e) {
            log.debug("Skipping Telegram attachment download for rate-limited account {}", accountId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (rateLimitGuard.isRateLimitError(e)) {
                rateLimitGuard.recordRateLimit(accountId, e);
            } else {
                log.warn("Failed to download Telegram attachment for msg {}: {}", messageId, e.getMessage());
            }
        }
        return null;
    }

    private record MappedBatch(List<ExternalMessageDto> messages, Long minMessageId) {
    }

    @Override
    public String sendMessage(
            ConnectorAccountContext account,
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
    public void editMessage(
            ConnectorAccountContext account,
            String externalChatId,
            String externalMessageId,
            String newBody
    ) {
        SimpleTelegramClient client = sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        try {
            long chatId = Long.parseLong(externalChatId);
            long messageId = Long.parseLong(externalMessageId);
            TdApi.Message existing = client.send(new TdApi.GetMessage(chatId, messageId))
                    .exceptionally(ex -> null)
                    .get(5, TimeUnit.SECONDS);
            var formatted = new TdApi.FormattedText(newBody, new TdApi.TextEntity[0]);
            if (existing != null && !(existing.content instanceof TdApi.MessageText)) {
                var req = new TdApi.EditMessageCaption();
                req.chatId = chatId;
                req.messageId = messageId;
                req.caption = formatted;
                client.send(req).get(15, TimeUnit.SECONDS);
            } else {
                var req = new TdApi.EditMessageText();
                req.chatId = chatId;
                req.messageId = messageId;
                var content = new TdApi.InputMessageText();
                content.text = formatted;
                req.inputMessageContent = content;
                client.send(req).get(15, TimeUnit.SECONDS);
            }
        } catch (Exception e) {
            throw providerError("Failed to edit Telegram message: " + e.getMessage(), e);
        }
    }

    @Override
    public void deleteMessage(
            ConnectorAccountContext account,
            String externalChatId,
            String externalMessageId,
            boolean forEveryone
    ) {
        SimpleTelegramClient client = sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        try {
            long chatId = Long.parseLong(externalChatId);
            long messageId = Long.parseLong(externalMessageId);
            var req = new TdApi.DeleteMessages();
            req.chatId = chatId;
            req.messageIds = new long[]{messageId};
            req.revoke = forEveryone;
            client.send(req).get(15, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw providerError("Failed to delete Telegram message: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean supportsRevokeForEveryone() {
        return true;
    }

    @Override
    public void markAsRead(
            ConnectorAccountContext account,
            String externalChatId,
            String lastReadExternalMessageId
    ) {
        if (lastReadExternalMessageId == null || lastReadExternalMessageId.isBlank()) {
            return;
        }
        SimpleTelegramClient client = sessionManager.getOrRestoreClient(account, this::handleIncomingMessage);
        try {
            long chatId = Long.parseLong(externalChatId);
            long messageId = Long.parseLong(lastReadExternalMessageId);
            var req = new TdApi.ViewMessages();
            req.chatId = chatId;
            req.messageIds = new long[]{messageId};
            req.forceRead = true;
            client.send(req).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            if (rateLimitGuard.isRateLimitError(e)) {
                rateLimitGuard.recordRateLimit(account.accountId(), e);
            }
            log.debug("Failed to mark Telegram chat {} as read: {}", externalChatId, e.getMessage());
        }
    }

    @Override
    public boolean supportsOutgoingReadReceipts() {
        return true;
    }

    @Override
    public String sendAttachment(
            ConnectorAccountContext account,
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
            eventSink.publish(new ConnectorEvent.MessageUpsertedEvent(
                    accountId,
                    String.valueOf(tdMsg.chatId),
                    chatMeta.title(),
                    chatMeta.type(),
                    mapper.toExternalMessage(client, tdMsg, extracted),
                    IngestionSource.REALTIME
            ));
            return;
        }

        Thread.startVirtualThread(() -> {
            Path downloadedPath = downloadAttachment(accountId, client, extracted.file(), tdMsg.id);
            eventSink.publish(new ConnectorEvent.MessageUpsertedEvent(
                    accountId,
                    String.valueOf(tdMsg.chatId),
                    chatMeta.title(),
                    chatMeta.type(),
                    mapper.toExternalMessage(client, tdMsg, extracted),
                    downloadedPath,
                    extracted.fileName(),
                    extracted.mimeType(),
                    IngestionSource.REALTIME
            ));
        });
    }

    private void startBackgroundAvatarSync(
            Long accountId,
            SimpleTelegramClient client,
            List<PendingAvatar> pendingAvatars
    ) {
        if (rateLimitGuard.isBlocked(accountId)) {
            return;
        }
        if (pendingAvatars.isEmpty() || !avatarSyncInProgress.add(accountId)) {
            return;
        }
        Thread.startVirtualThread(() -> {
            try {
                for (int i = 0; i < pendingAvatars.size(); i++) {
                    if (sessionManager.getActiveClient(accountId) == null || rateLimitGuard.isBlocked(accountId)) {
                        break;
                    }
                    PendingAvatar item = pendingAvatars.get(i);
                    try (TelegramRateLimitGuard.Permit ignored = rateLimitGuard.acquireDownloadPermit(accountId)) {
                        String avatarPath = mapper.downloadAvatar(client, item.file(), item.avatarKey(), fileService);
                        if (avatarPath != null && !avatarPath.isBlank()) {
                            eventSink.publish(new ConnectorEvent.ChatUpsertedEvent(
                                    accountId,
                                    new ExternalChatDto(item.externalChatId(), null, null, null, avatarPath, null, null)
                            ));
                        }
                    } catch (TelegramRateLimitGuard.TelegramRateLimitedException e) {
                        log.info("Stopping background Telegram avatar sync for account {}: {}", accountId, e.getMessage());
                        break;
                    } catch (IllegalStateException e) {
                        if (rateLimitGuard.isRateLimitError(e)) {
                            rateLimitGuard.recordRateLimit(accountId, e);
                            log.warn("Stopping background Telegram avatar sync for account {} ({}/{}) due to rate limit",
                                    accountId, i + 1, pendingAvatars.size());
                        } else {
                            log.warn("Stopping background Telegram avatar sync for account {} ({}/{}) due to timeout/error: {}",
                                    accountId, i + 1, pendingAvatars.size(), e.getMessage());
                        }
                        break;
                    } catch (Exception e) {
                        if (rateLimitGuard.isRateLimitError(e)) {
                            rateLimitGuard.recordRateLimit(accountId, e);
                            break;
                        }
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
