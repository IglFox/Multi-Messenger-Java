package ru.net.messenger.connector.mattermost;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.AbstractMessengerConnector;
import ru.net.messenger.connector.ConnectorNetworkGuard;
import ru.net.messenger.connector.capability.HistoryLoader;
import ru.net.messenger.connector.capability.MessageDeleter;
import ru.net.messenger.connector.capability.MessageEditor;
import ru.net.messenger.connector.capability.MessageSender;
import ru.net.messenger.connector.capability.PresenceSupport;
import ru.net.messenger.connector.capability.ReadStateUpdater;
import ru.net.messenger.connector.capability.SelfPresenceUpdater;
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.event.ConnectorEventSink;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.HistoryPageResult;
import ru.net.messenger.connector.model.IngestionSource;
import ru.net.messenger.connector.model.LoadHistoryCommand;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.service.CryptoService;
import ru.net.messenger.service.FileService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Коннектор Mattermost на базе официального REST API v4 и WebSocket API.
 * Использует встроенный java.net.http.HttpClient без дополнительных внешних зависимостей.
 */
@Component
public class MattermostConnector extends AbstractMessengerConnector
        implements MessageSender, MessageEditor, MessageDeleter, ReadStateUpdater,
        HistoryLoader, PresenceSupport, SelfPresenceUpdater {

    private static final Logger log = LoggerFactory.getLogger(MattermostConnector.class);
    private static final int MAX_WS_FRAME_CHARS = 1024 * 1024;
    private static final int MAX_USER_CACHE_SIZE = 2000;
    private static final Duration USER_CACHE_TTL = Duration.ofMinutes(5);

    private record CachedMmUser(String name, String avatarPath, Instant expiresAt) {
        boolean isValid() {
            return Instant.now().isBefore(expiresAt);
        }
    }

    private final HttpClient httpClient;
    private final ConnectorEventSink eventSink;
    private final FileService fileService;
    private final ObjectProvider<SimpUserRegistry> simpUserRegistryProvider;
    private final MattermostMapper mapper;
    private final Map<Long, WebSocket> activeSockets = new ConcurrentHashMap<>();
    private final Map<Long, String> accountUserIds = new ConcurrentHashMap<>();
    private final Map<Long, String> accountOwnerUserIds = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CachedMmUser> userNameCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> dmPeerToChannelId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, MattermostCredentials> activeCredentials = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PresenceStatus> lastKnownStatuses = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, PresenceStatus> selfPresenceStatuses = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Boolean> selfPresenceManual = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Long> lastWsEventTimestamp = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, java.util.concurrent.atomic.AtomicReference<Instant>> rateLimitUntilByAccount = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, java.util.concurrent.ExecutorService> wsExecutors = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Integer> wsReconnectAttempts = new ConcurrentHashMap<>();
    private final ScheduledExecutorService statusPoller;

    @Autowired
    public MattermostConnector(
            CryptoService cryptoService,
            ObjectMapper objectMapper,
            ConnectorEventSink eventSink,
            FileService fileService,
            ObjectProvider<SimpUserRegistry> simpUserRegistryProvider,
            MattermostMapper mapper
    ) {
        this(
                cryptoService,
                objectMapper,
                eventSink,
                fileService,
                simpUserRegistryProvider,
                mapper,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(10))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build(),
                Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "mm-status-poller");
                    t.setDaemon(true);
                    return t;
                })
        );
    }

    MattermostConnector(
            CryptoService cryptoService,
            ObjectMapper objectMapper,
            ConnectorEventSink eventSink,
            FileService fileService,
            ObjectProvider<SimpUserRegistry> simpUserRegistryProvider,
            MattermostMapper mapper,
            HttpClient httpClient,
            ScheduledExecutorService statusPoller
    ) {
        super(cryptoService, objectMapper);
        this.eventSink = eventSink;
        this.fileService = fileService;
        this.simpUserRegistryProvider = simpUserRegistryProvider;
        this.mapper = mapper;
        this.httpClient = httpClient;
        this.statusPoller = statusPoller;
        this.statusPoller.scheduleWithFixedDelay(this::pollActiveStatuses, 15, 15, TimeUnit.SECONDS);
    }

    @Override
    public ProviderType providerType() {
        return ProviderType.MATTERMOST;
    }

    @Override
    public boolean useThreadRootForReply() {
        return true;
    }

    @Override
    public void restoreActiveSession(ConnectorAccountContext account) {
        verifyConnection(account);
    }

    @Override
    public void verifyConnection(ConnectorAccountContext account) {
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
        JsonNode me = getJson(creds, "/api/v4/users/me");
        String mmUserId = me.path("id").asText(null);
        if (mmUserId == null) {
            throw providerError("Unexpected /users/me response");
        }
        accountUserIds.put(account.accountId(), mmUserId);
        if (account.userId() != null) {
            accountOwnerUserIds.put(account.accountId(), account.userId().toString());
        }
        activeCredentials.put(account.accountId(), creds);
        ensureWebSocketStarted(account.accountId(), creds);
    }

    @Override
    public List<ExternalChatDto> syncChats(ConnectorAccountContext account) {
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
        if (account.userId() != null) {
            accountOwnerUserIds.put(account.accountId(), account.userId().toString());
        }
        activeCredentials.put(account.accountId(), creds);
        ensureWebSocketStarted(account.accountId(), creds);

        JsonNode channels = getJson(creds, "/api/v4/users/me/channels", account.accountId());
        String myMmId = getOrFetchMmUserId(account.accountId(), creds);
        List<ExternalChatDto> result = new ArrayList<>();
        if (channels.isArray()) {
            List<String> dmPeerIds = new ArrayList<>();
            Map<String, String> channelToPeer = new java.util.HashMap<>();
            for (JsonNode ch : channels) {
                if ("D".equals(ch.path("type").asText(""))) {
                    String peerId = mapper.extractDmPeerId(ch.path("name").asText(""), myMmId);
                    if (peerId != null) {
                        dmPeerIds.add(peerId);
                        channelToPeer.put(ch.path("id").asText(), peerId);
                        dmPeerToChannelId.put(account.accountId() + ":" + peerId, ch.path("id").asText());
                    }
                }
            }
            Map<String, PresenceStatus> peerStatuses = fetchUserStatuses(creds, dmPeerIds, account.accountId());

            for (JsonNode ch : channels) {
                String id = ch.path("id").asText();
                String title = ch.path("display_name").asText("");
                String peerId = channelToPeer.get(id);
                CachedMmUser peerInfo = peerId != null ? resolveUserInfo(account.accountId(), creds, peerId) : null;
                if (title.isBlank() && peerInfo != null && peerInfo.name() != null && !peerInfo.name().isBlank()) {
                    title = peerInfo.name();
                }
                if (title.isBlank()) {
                    title = ch.path("name").asText("Channel " + id);
                }
                String avatarPath = peerInfo != null ? peerInfo.avatarPath() : null;
                PresenceStatus status = peerId != null ? peerStatuses.get(peerId) : null;
                result.add(mapper.toExternalChat(ch, title, avatarPath, status));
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
        if (isAccountRateLimited(account.accountId())) {
            Instant until = rateLimitUntilByAccount.get(account.accountId()).get();
            return HistoryPageResult.rateLimited(until, command.cursor());
        }
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
        String mmUserId = getOrFetchMmUserId(account.accountId(), creds);

        int limit = Math.clamp(command.limit(), 1, 100);
        String url = "/api/v4/channels/" + command.externalChatId() + "/posts?per_page=" + limit;
        if (command.cursor() != null && !command.cursor().isBlank()) {
            url += "&before=" + URLEncoder.encode(command.cursor(), StandardCharsets.UTF_8);
        }

        JsonNode root;
        try {
            root = getJson(creds, url, account.accountId());
        } catch (RateLimitHitException e) {
            return HistoryPageResult.rateLimited(e.blockedUntil(), command.cursor());
        }
        JsonNode order = root.path("order");
        JsonNode posts = root.path("posts");

        List<ExternalMessageDto> result = new ArrayList<>();
        String oldestPostId = null;
        if (order.isArray()) {
            for (JsonNode postIdNode : order) {
                String postId = postIdNode.asText();
                oldestPostId = postId;
                JsonNode post = posts.path(postId);
                if (post.isMissingNode() || !post.path("type").asText("").isBlank()) {
                    continue;
                }
                String senderId = post.path("user_id").asText("");
                CachedMmUser senderInfo = resolveUserInfo(account.accountId(), creds, senderId);
                String senderName = senderInfo != null ? senderInfo.name() : null;
                String senderAvatar = senderInfo != null ? senderInfo.avatarPath() : null;
                String rootId = post.path("root_id").asText("");
                String preview = null;
                if (!rootId.isBlank()) {
                    JsonNode parent = posts.path(rootId);
                    if (!parent.isMissingNode()) {
                        preview = mapper.truncatePreview(parent.path("message").asText(""));
                    }
                }
                result.add(mapper.toExternalMessage(post, mmUserId, senderName, senderAvatar, preview));
            }
        }
        boolean fullySynced = !order.isArray() || order.isEmpty();
        return HistoryPageResult.success(result, oldestPostId != null ? oldestPostId : command.cursor(), fullySynced);
    }

    @Override
    public String sendMessage(
            ConnectorAccountContext account,
            String externalChatId,
            String subject,
            String body,
            String replyToExternalId
    ) {
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
        Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("channel_id", externalChatId);
        payload.put("message", body);
        if (replyToExternalId != null && !replyToExternalId.isBlank()) {
            String resolvedRootId = resolveTrueRootId(creds, replyToExternalId);
            payload.put("root_id", resolvedRootId);
        }
        JsonNode created = postJson(creds, "/api/v4/posts", payload, account.accountId());
        return created.path("id").asText();
    }

    @Override
    public void editMessage(
            ConnectorAccountContext account,
            String externalChatId,
            String externalMessageId,
            String newBody
    ) {
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        String encodedPostId = URLEncoder.encode(externalMessageId, StandardCharsets.UTF_8);
        putJson(creds, "/api/v4/posts/" + encodedPostId + "/patch", Map.of("message", newBody), account.accountId());
    }

    @Override
    public void deleteMessage(
            ConnectorAccountContext account,
            String externalChatId,
            String externalMessageId,
            boolean forEveryone
    ) {
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        String encodedPostId = URLEncoder.encode(externalMessageId, StandardCharsets.UTF_8);
        deleteRequest(creds, "/api/v4/posts/" + encodedPostId, account.accountId());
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
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        postJson(creds, "/api/v4/channels/members/me/view", Map.of("channel_id", externalChatId), account.accountId());
    }

    @Override
    public boolean supportsOutgoingReadReceipts() {
        return false;
    }

    @Override
    public String sendAttachment(
            ConnectorAccountContext account,
            String externalChatId,
            Path filePath,
            String fileName,
            String caption
    ) {
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
        String resolvedName = (fileName != null && !fileName.isBlank())
                ? fileName
                : filePath.getFileName().toString();
        String boundary = "----MMBoundary" + UUID.randomUUID();

        byte[] multipartBody;
        try {
            byte[] fileBytes = Files.readAllBytes(filePath);
            String sanitizedName = resolvedName.replace("\"", "_");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            String header = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"files\"; filename=\"" + sanitizedName + "\"\r\n"
                    + "Content-Type: application/octet-stream\r\n\r\n";
            out.write(header.getBytes(StandardCharsets.UTF_8));
            out.write(fileBytes);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            multipartBody = out.toByteArray();
        } catch (IOException e) {
            throw providerError("Failed to read attachment for Mattermost upload: " + e.getMessage(), e);
        }

        String encodedChannel = URLEncoder.encode(externalChatId, StandardCharsets.UTF_8);
        HttpRequest uploadReq = HttpRequest.newBuilder()
                .uri(URI.create(creds.serverUrl() + "/api/v4/files?channel_id=" + encodedChannel))
                .header("Authorization", "Bearer " + creds.accessToken())
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofByteArray(multipartBody))
                .build();
        JsonNode uploadResp = execute(uploadReq);
        JsonNode fileInfos = uploadResp.path("file_infos");
        if (!fileInfos.isArray() || fileInfos.isEmpty()) {
            throw providerError("Mattermost did not return uploaded file metadata");
        }
        String fileId = fileInfos.get(0).path("id").asText();

        Map<String, Object> postPayload = new java.util.HashMap<>();
        postPayload.put("channel_id", externalChatId);
        postPayload.put("message", caption != null ? caption : "");
        postPayload.put("file_ids", List.of(fileId));
        JsonNode created = postJson(creds, "/api/v4/posts", postPayload, account.accountId());
        return created.path("id").asText();
    }

    private String resolveTrueRootId(MattermostCredentials creds, String postId) {
        JsonNode post = getJson(creds, "/api/v4/posts/" + postId);
        if (!post.path("type").asText("").isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Нельзя ответить в тред на системное сообщение Mattermost");
        }
        String existingRoot = post.path("root_id").asText("");
        return existingRoot.isBlank() ? postId : existingRoot;
    }

    @Override
    public void disconnect(Long accountId) {
        accountUserIds.remove(accountId);
        activeCredentials.remove(accountId);
        if (accountId != null) {
            String prefix = accountId + ":";
            userNameCache.keySet().removeIf(k -> k.startsWith(prefix));
            dmPeerToChannelId.keySet().removeIf(k -> k.startsWith(prefix));
            lastKnownStatuses.keySet().removeIf(k -> k.startsWith(prefix));
            selfPresenceStatuses.remove(accountId);
            selfPresenceManual.remove(accountId);
            wsReconnectAttempts.remove(accountId);
            java.util.concurrent.ExecutorService wsExec = wsExecutors.remove(accountId);
            if (wsExec != null) {
                wsExec.shutdownNow();
            }
        }
        WebSocket ws = activeSockets.remove(accountId);
        if (ws != null) {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "Disconnected");
        }
    }

    private String getOrFetchMmUserId(Long accountId, MattermostCredentials creds) {
        String existing = accountUserIds.get(accountId);
        if (existing != null) {
            return existing;
        }
        JsonNode me = getJson(creds, "/api/v4/users/me", accountId);
        String id = me.path("id").asText("");
        if (!id.isBlank()) {
            accountUserIds.putIfAbsent(accountId, id);
        }
        return id;
    }

    private void ensureWebSocketStarted(Long accountId, MattermostCredentials creds) {
        if (activeSockets.containsKey(accountId)) {
            return;
        }
        WebSocket ws = connectWebSocket(accountId, creds);
        if (ws != null) {
            WebSocket prev = activeSockets.putIfAbsent(accountId, ws);
            if (prev != null) {
                try {
                    ws.sendClose(WebSocket.NORMAL_CLOSURE, "Duplicate");
                } catch (Exception ignored) {
                }
            }
        }
    }

    private WebSocket connectWebSocket(Long accountId, MattermostCredentials creds) {
        ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
        String wsUrl = creds.serverUrl()
                .replaceFirst("^https://", "wss://")
                .replaceFirst("^http://", "ws://") + "/api/v4/websocket";

        StringBuilder frameBuffer = new StringBuilder();
        try {
            return httpClient.newWebSocketBuilder()
                    .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                        @Override
                        public void onOpen(WebSocket webSocket) {
                            wsReconnectAttempts.remove(accountId);
                            try {
                                String authPayload = objectMapper().writeValueAsString(Map.of(
                                        "seq", 1,
                                        "action", "authentication_challenge",
                                        "data", Map.of("token", creds.accessToken())
                                ));
                                webSocket.sendText(authPayload, true);
                                webSocket.request(1);
                                Thread.startVirtualThread(() -> {
                                    syncSelfStatus(accountId, creds);
                                    catchUpMissedPosts(accountId, creds);
                                });
                            } catch (Exception e) {
                                log.warn("Failed to serialize Mattermost WS auth for account {}", accountId, e);
                                webSocket.abort();
                            }
                        }

                        @Override
                        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                            if (frameBuffer.length() + data.length() > MAX_WS_FRAME_CHARS) {
                                log.warn("Mattermost WS frame exceeded {} chars for account {}, resetting buffer", MAX_WS_FRAME_CHARS, accountId);
                                frameBuffer.setLength(0);
                                webSocket.request(1);
                                return null;
                            }
                            frameBuffer.append(data);
                            if (last) {
                                String payload = frameBuffer.toString();
                                frameBuffer.setLength(0);
                                wsExecutors.computeIfAbsent(accountId,
                                        id -> Executors.newSingleThreadExecutor(Thread.ofVirtual().factory()))
                                        .execute(() -> handleWsMessage(accountId, creds, payload));
                            }
                            webSocket.request(1);
                            return null;
                        }

                        @Override
                        public void onError(WebSocket webSocket, Throwable error) {
                            log.warn("Mattermost WS error for account {}: {}", accountId, error.getMessage());
                            activeSockets.remove(accountId, webSocket);
                            scheduleWsReconnect(accountId);
                        }

                        @Override
                        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                            activeSockets.remove(accountId, webSocket);
                            scheduleWsReconnect(accountId);
                            return null;
                        }
                    })
                    .join();
        } catch (Exception e) {
            log.warn("Failed to open Mattermost WS for account {}: {}", accountId, e.getMessage());
            return null;
        }
    }

    private void handleWsMessage(Long accountId, MattermostCredentials creds, String rawJson) {
        try {
            lastWsEventTimestamp.merge(accountId, System.currentTimeMillis(), Math::max);
            JsonNode event = objectMapper().readTree(rawJson);
            String eventType = event.path("event").asText();
            if ("status_change".equals(eventType)) {
                handleStatusChangeEvent(accountId, creds, event.path("data"));
                return;
            }
            if ("channel_viewed".equals(eventType)) {
                String channelId = event.path("data").path("channel_id").asText("");
                if (!channelId.isBlank()) {
                    eventSink.publish(new ConnectorEvent.ChatReadStateUpdatedEvent(accountId, channelId, null, null, 0));
                }
                return;
            }
            if ("post_edited".equals(eventType)) {
                String postJson = event.path("data").path("post").asText(null);
                if (postJson != null) {
                    JsonNode post = objectMapper().readTree(postJson);
                    long editAtMs = post.path("edit_at").asLong(0L);
                    eventSink.publish(new ConnectorEvent.MessageEditedEvent(
                            accountId,
                            post.path("channel_id").asText(),
                            post.path("id").asText(),
                            post.path("message").asText(""),
                            editAtMs > 0 ? Instant.ofEpochMilli(editAtMs) : Instant.now()
                    ));
                }
                return;
            }
            if ("post_deleted".equals(eventType)) {
                String postJson = event.path("data").path("post").asText(null);
                if (postJson != null) {
                    JsonNode post = objectMapper().readTree(postJson);
                    String postId = post.path("id").asText("");
                    if (!postId.isBlank()) {
                        eventSink.publish(new ConnectorEvent.MessageDeletedEvent(
                                accountId,
                                post.path("channel_id").asText(),
                                List.of(postId)
                        ));
                    }
                }
                return;
            }
            if (!"posted".equals(eventType)) {
                return;
            }
            String postJson = event.path("data").path("post").asText(null);
            if (postJson == null) {
                return;
            }
            JsonNode post = objectMapper().readTree(postJson);
            String senderId = post.path("user_id").asText("");
            String myMmId = getOrFetchMmUserId(accountId, creds);
            CachedMmUser senderInfo = resolveUserInfo(accountId, creds, senderId);
            String senderName = senderInfo != null ? senderInfo.name() : null;
            String senderAvatar = senderInfo != null ? senderInfo.avatarPath() : null;

            eventSink.publish(new ConnectorEvent.MessageUpsertedEvent(
                    accountId,
                    post.path("channel_id").asText(),
                    event.path("data").path("channel_display_name").asText("Mattermost"),
                    mapper.toChatType(event.path("data").path("channel_type").asText()),
                    mapper.toExternalMessage(post, myMmId, senderName, senderAvatar, null),
                    IngestionSource.REALTIME
            ));
        } catch (Exception e) {
            log.debug("Failed to parse Mattermost WS frame", e);
        }
    }

    private void handleStatusChangeEvent(Long accountId, MattermostCredentials creds, JsonNode data) {
        if (data == null || data.isMissingNode()) {
            return;
        }
        String mmUserId = data.path("user_id").asText("");
        if (mmUserId.isBlank()) {
            return;
        }
        String myMmIdForSelf = accountUserIds.get(accountId);
        if (myMmIdForSelf != null && myMmIdForSelf.equals(mmUserId)) {
            PresenceStatus selfStatus = mapper.mapStatus(data.path("status").asText(""));
            boolean manual = data.has("manual")
                    ? data.path("manual").asBoolean(false)
                    : (selfStatus == PresenceStatus.DND || selfStatus == PresenceStatus.OFFLINE);
            selfPresenceStatuses.put(accountId, selfStatus);
            selfPresenceManual.put(accountId, manual);
            eventSink.publish(new ConnectorEvent.SelfPresenceChangedEvent(accountId, selfStatus, manual));
            return;
        }
        String channelId = dmPeerToChannelId.get(accountId + ":" + mmUserId);
        if (channelId == null) {
            try {
                String myMmId = getOrFetchMmUserId(accountId, creds);
                JsonNode channels = getJson(creds, "/api/v4/users/me/channels", accountId);
                if (channels.isArray()) {
                    for (JsonNode ch : channels) {
                        if ("D".equals(ch.path("type").asText(""))) {
                            String peerId = mapper.extractDmPeerId(ch.path("name").asText(""), myMmId);
                            if (peerId != null) {
                                dmPeerToChannelId.put(accountId + ":" + peerId, ch.path("id").asText());
                            }
                        }
                    }
                }
                channelId = dmPeerToChannelId.get(accountId + ":" + mmUserId);
            } catch (Exception ignored) {
            }
        }
        if (channelId == null) {
            return;
        }
        PresenceStatus status = mapper.mapStatus(data.path("status").asText(""));
        lastKnownStatuses.put(accountId + ":" + mmUserId, status);
        applyAndNotifyStatus(accountId, channelId, status);
    }

    private void pollActiveStatuses() {
        SimpUserRegistry userRegistry = simpUserRegistryProvider.getIfAvailable();
        for (Map.Entry<Long, MattermostCredentials> entry : activeCredentials.entrySet()) {
            Long accountId = entry.getKey();
            if (userRegistry != null) {
                String ownerUserId = accountOwnerUserIds.get(accountId);
                if (ownerUserId != null && userRegistry.getUser(ownerUserId) == null) {
                    continue;
                }
            }
            MattermostCredentials creds = entry.getValue();
            try {
                String prefix = accountId + ":";
                List<String> peerIds = new ArrayList<>();
                for (String key : dmPeerToChannelId.keySet()) {
                    if (key.startsWith(prefix)) {
                        peerIds.add(key.substring(prefix.length()));
                    }
                }
                if (peerIds.isEmpty()) {
                    String myMmId = getOrFetchMmUserId(accountId, creds);
                    JsonNode channels = getJson(creds, "/api/v4/users/me/channels", accountId);
                    if (channels.isArray()) {
                        for (JsonNode ch : channels) {
                            if ("D".equals(ch.path("type").asText(""))) {
                                String peerId = mapper.extractDmPeerId(ch.path("name").asText(""), myMmId);
                                if (peerId != null) {
                                    dmPeerToChannelId.put(prefix + peerId, ch.path("id").asText());
                                    peerIds.add(peerId);
                                }
                            }
                        }
                    }
                }
                if (peerIds.isEmpty()) {
                    continue;
                }
                Map<String, PresenceStatus> latest = fetchUserStatuses(creds, peerIds, accountId);
                for (Map.Entry<String, PresenceStatus> st : latest.entrySet()) {
                    String key = prefix + st.getKey();
                    PresenceStatus prev = lastKnownStatuses.put(key, st.getValue());
                    if (prev != st.getValue()) {
                        String channelId = dmPeerToChannelId.get(key);
                        if (channelId != null) {
                            applyAndNotifyStatus(accountId, channelId, st.getValue());
                        }
                    }
                }
            } catch (Exception e) {
                log.debug("Mattermost status poll failed for account {}: {}", accountId, e.getMessage());
            }
        }
    }

    @Override
    public boolean isServerManualStatus(Long accountId) {
        return accountId != null && Boolean.TRUE.equals(selfPresenceManual.get(accountId));
    }

    @Override
    public void updateSelfPresence(ConnectorAccountContext account, PresenceStatus status) {
        if (account == null || account.accountId() == null || status == null) {
            return;
        }
        String mmStatus = switch (status) {
            case ONLINE -> "online";
            case AWAY -> "away";
            case DND -> "dnd";
            case OFFLINE -> "offline";
            default -> null;
        };
        if (mmStatus == null) {
            return;
        }
        Long accountId = account.accountId();
        if (account.userId() != null) {
            accountOwnerUserIds.put(accountId, String.valueOf(account.userId()));
        }
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
        activeCredentials.put(accountId, creds);
        String myMmId = getOrFetchMmUserId(accountId, creds);
        if (myMmId == null || myMmId.isBlank()) {
            return;
        }
        JsonNode resp = putJson(creds, "/api/v4/users/" + myMmId + "/status", Map.of(
                "user_id", myMmId,
                "status", mmStatus
        ), accountId);
        PresenceStatus updatedStatus = mapper.mapStatus(resp.path("status").asText(mmStatus));
        boolean manual = resp.has("manual")
                ? resp.path("manual").asBoolean(false)
                : (updatedStatus == PresenceStatus.DND || updatedStatus == PresenceStatus.OFFLINE || updatedStatus == PresenceStatus.AWAY);
        selfPresenceStatuses.put(accountId, updatedStatus);
        selfPresenceManual.put(accountId, manual);
        eventSink.publish(new ConnectorEvent.SelfPresenceChangedEvent(accountId, updatedStatus, manual));
    }

    private void syncSelfStatus(Long accountId, MattermostCredentials creds) {
        try {
            String myMmId = getOrFetchMmUserId(accountId, creds);
            if (myMmId == null || myMmId.isBlank()) {
                return;
            }
            JsonNode st = getJson(creds, "/api/v4/users/" + myMmId + "/status", accountId);
            PresenceStatus status = mapper.mapStatus(st.path("status").asText(""));
            boolean manual = st.path("manual").asBoolean(false);
            selfPresenceStatuses.put(accountId, status);
            selfPresenceManual.put(accountId, manual);
            eventSink.publish(new ConnectorEvent.SelfPresenceChangedEvent(accountId, status, manual));
        } catch (Exception e) {
            log.debug("Failed to fetch Mattermost self status for account {}: {}", accountId, e.getMessage());
        }
    }

    private void applyAndNotifyStatus(Long accountId, String channelId, PresenceStatus status) {
        eventSink.publish(new ConnectorEvent.PresenceUpdatedEvent(accountId, channelId, status, null));
    }

    private Map<String, PresenceStatus> fetchUserStatuses(MattermostCredentials creds, List<String> userIds, Long accountId) {
        Map<String, PresenceStatus> statuses = new java.util.HashMap<>();
        if (userIds == null || userIds.isEmpty()) {
            return statuses;
        }
        try {
            JsonNode arr = postJson(creds, "/api/v4/users/status/ids", userIds, accountId);
            if (arr.isArray()) {
                for (JsonNode node : arr) {
                    String uid = node.path("user_id").asText("");
                    if (!uid.isBlank()) {
                        statuses.put(uid, mapper.mapStatus(node.path("status").asText("")));
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Failed to fetch Mattermost user statuses: {}", e.getMessage());
        }
        return statuses;
    }

    private CachedMmUser resolveUserInfo(Long accountId, MattermostCredentials creds, String mmUserId) {
        if (mmUserId == null || mmUserId.isBlank()) {
            return null;
        }
        String cacheKey = (accountId != null ? accountId : "0") + ":" + mmUserId;
        CachedMmUser cached = userNameCache.get(cacheKey);
        if (cached != null && cached.isValid()) {
            return cached;
        }
        try {
            JsonNode user = getJson(creds, "/api/v4/users/" + mmUserId, accountId);
            String resolved = mapper.resolveUserDisplayName(user);
            String avatarPath = downloadUserAvatar(accountId, creds, mmUserId);
            if (!resolved.isEmpty() || avatarPath != null) {
                if (userNameCache.size() >= MAX_USER_CACHE_SIZE) {
                    userNameCache.clear();
                }
                CachedMmUser entry = new CachedMmUser(
                        resolved.isEmpty() ? null : resolved,
                        avatarPath,
                        Instant.now().plus(USER_CACHE_TTL)
                );
                userNameCache.put(cacheKey, entry);
                return entry;
            }
        } catch (Exception e) {
            log.debug("Failed to resolve Mattermost user {}: {}", mmUserId, e.getMessage());
        }
        return cached;
    }

    private String downloadUserAvatar(Long accountId, MattermostCredentials creds, String mmUserId) {
        try {
            ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(creds.serverUrl() + "/api/v4/users/" + mmUserId + "/image"))
                    .header("Authorization", "Bearer " + creds.accessToken())
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<byte[]> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                return fileService.saveAvatarBytes("mm-" + (accountId != null ? accountId : "0") + "-" + mmUserId, resp.body());
            }
        } catch (Exception e) {
            log.debug("Failed to download Mattermost avatar for {}: {}", mmUserId, e.getMessage());
        }
        return null;
    }

    private void catchUpMissedPosts(Long accountId, MattermostCredentials creds) {
        Long sinceMs = lastWsEventTimestamp.get(accountId);
        if (sinceMs == null || isAccountRateLimited(accountId)) {
            return;
        }
        try {
            String myMmId = getOrFetchMmUserId(accountId, creds);
            JsonNode channels = getJson(creds, "/api/v4/users/me/channels", accountId);
            if (!channels.isArray()) {
                return;
            }
            for (JsonNode ch : channels) {
                if (isAccountRateLimited(accountId)) {
                    break;
                }
                String channelId = ch.path("id").asText("");
                if (channelId.isBlank()) {
                    continue;
                }
                JsonNode root = getJson(creds, "/api/v4/channels/" + channelId + "/posts?since=" + sinceMs, accountId);
                JsonNode order = root.path("order");
                JsonNode posts = root.path("posts");
                if (!order.isArray()) {
                    continue;
                }
                String channelTitle = ch.path("display_name").asText("Mattermost");
                ChatType chatType = mapper.toChatType(ch.path("type").asText());
                for (int i = order.size() - 1; i >= 0; i--) {
                    JsonNode post = posts.path(order.get(i).asText());
                    if (post.isMissingNode() || !post.path("type").asText("").isBlank()) {
                        continue;
                    }
                    String senderId = post.path("user_id").asText("");
                    CachedMmUser senderInfo = resolveUserInfo(accountId, creds, senderId);
                    eventSink.publish(new ConnectorEvent.MessageUpsertedEvent(
                            accountId,
                            channelId,
                            channelTitle,
                            chatType,
                            mapper.toExternalMessage(
                                    post,
                                    myMmId,
                                    senderInfo != null ? senderInfo.name() : null,
                                    senderInfo != null ? senderInfo.avatarPath() : null,
                                    null
                            ),
                            IngestionSource.SYNC
                    ));
                }
            }
        } catch (RateLimitHitException e) {
            log.debug("Mattermost catch-up paused due to 429 for account {}", accountId);
        } catch (Exception e) {
            log.debug("Mattermost catch-up failed for account {}: {}", accountId, e.getMessage());
        }
    }

    private boolean isAccountRateLimited(Long accountId) {
        if (accountId == null) {
            return false;
        }
        var ref = rateLimitUntilByAccount.get(accountId);
        Instant until = ref != null ? ref.get() : null;
        return until != null && Instant.now().isBefore(until);
    }

    private JsonNode getJson(MattermostCredentials creds, String path) {
        return getJson(creds, path, null);
    }

    private JsonNode getJson(MattermostCredentials creds, String path, Long accountId) {
        ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(creds.serverUrl() + path))
                .header("Authorization", "Bearer " + creds.accessToken())
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        return execute(req, accountId);
    }

    private JsonNode postJson(MattermostCredentials creds, String path, Object body) {
        return postJson(creds, path, body, null);
    }

    private JsonNode postJson(MattermostCredentials creds, String path, Object body, Long accountId) {
        return sendJson("POST", creds, path, body, accountId);
    }

    private JsonNode putJson(MattermostCredentials creds, String path, Object body, Long accountId) {
        return sendJson("PUT", creds, path, body, accountId);
    }

    private void deleteRequest(MattermostCredentials creds, String path, Long accountId) {
        ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(creds.serverUrl() + path))
                .header("Authorization", "Bearer " + creds.accessToken())
                .timeout(Duration.ofSeconds(10))
                .DELETE()
                .build();
        execute(req, accountId);
    }

    private JsonNode sendJson(String method, MattermostCredentials creds, String path, Object body, Long accountId) {
        ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
        try {
            String json = objectMapper().writeValueAsString(body);
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(creds.serverUrl() + path))
                    .header("Authorization", "Bearer " + creds.accessToken())
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(10));
            if ("PUT".equals(method)) {
                builder.PUT(HttpRequest.BodyPublishers.ofString(json));
            } else {
                builder.POST(HttpRequest.BodyPublishers.ofString(json));
            }
            return execute(builder.build(), accountId);
        } catch (RateLimitHitException | ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw providerError("Failed to serialize Mattermost request", e);
        }
    }

    private JsonNode execute(HttpRequest req) {
        return execute(req, null);
    }

    private JsonNode execute(HttpRequest req, Long accountId) {
        try {
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 429) {
                long retrySeconds = resp.headers().firstValue("Retry-After")
                        .map(val -> {
                            try {
                                return Math.max(1L, Long.parseLong(val.trim()));
                            } catch (NumberFormatException ignored) {
                                return 60L;
                            }
                        })
                        .orElse(60L);
                Instant blockedUntil = Instant.now().plusSeconds(retrySeconds);
                if (accountId != null) {
                    rateLimitUntilByAccount
                            .computeIfAbsent(accountId, id -> new java.util.concurrent.atomic.AtomicReference<>())
                            .set(blockedUntil);
                    eventSink.publish(new ConnectorEvent.AccountRateLimitedEvent(
                            accountId, ProviderType.MATTERMOST, blockedUntil, "Mattermost 429 Retry-After " + retrySeconds));
                }
                throw new RateLimitHitException(blockedUntil);
            }
            if (resp.statusCode() == 400) {
                JsonNode err = objectMapper().readTree(resp.body());
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, err.path("message").asText("Mattermost rejected request"));
            }
            if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Mattermost access token");
            }
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw providerError("HTTP " + resp.statusCode() + ": " + resp.body());
            }
            return objectMapper().readTree(resp.body());
        } catch (RateLimitHitException | ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw providerError("Mattermost request failed", e);
        }
    }

    private static final class RateLimitHitException extends RuntimeException {
        private final Instant blockedUntil;

        RateLimitHitException(Instant blockedUntil) {
            super("Mattermost 429 rate-limited until " + blockedUntil);
            this.blockedUntil = blockedUntil;
        }

        Instant blockedUntil() {
            return blockedUntil;
        }
    }

    private void scheduleWsReconnect(Long accountId) {
        if (accountId == null || !activeCredentials.containsKey(accountId) || statusPoller.isShutdown()) {
            return;
        }
        int attempt = wsReconnectAttempts.merge(accountId, 1, Integer::sum);
        long delaySeconds = Math.min(30L, 1L << Math.min(attempt, 4));
        statusPoller.schedule(() -> {
            MattermostCredentials creds = activeCredentials.get(accountId);
            if (creds != null && !activeSockets.containsKey(accountId)) {
                ensureWebSocketStarted(accountId, creds);
            }
        }, delaySeconds, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void shutdown() {
        statusPoller.shutdownNow();
        wsExecutors.values().forEach(java.util.concurrent.ExecutorService::shutdownNow);
        wsExecutors.clear();
        wsReconnectAttempts.clear();
        activeSockets.values().forEach(ws -> {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "Shutdown");
            } catch (Exception ignored) {
            }
        });
        activeSockets.clear();
    }

    public record MattermostCredentials(String serverUrl, String accessToken) {
    }
}
