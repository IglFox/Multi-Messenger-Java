package ru.net.messenger.connector.mattermost;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.AbstractMessengerConnector;
import ru.net.messenger.connector.ConnectorNetworkGuard;
import ru.net.messenger.connector.capability.HistoryLoader;
import ru.net.messenger.connector.capability.MessageSender;
import ru.net.messenger.connector.capability.PresenceSupport;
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
        implements MessageSender, HistoryLoader, PresenceSupport {

    private static final Logger log = LoggerFactory.getLogger(MattermostConnector.class);
    private static final int MAX_WS_FRAME_CHARS = 1024 * 1024;
    private static final int MAX_USER_CACHE_SIZE = 2000;
    private static final Duration USER_CACHE_TTL = Duration.ofMinutes(5);

    private record CachedMmUser(String name, String avatarPath, Instant expiresAt) {
        boolean isValid() {
            return Instant.now().isBefore(expiresAt);
        }
    }

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final ConnectorEventSink eventSink;
    private final FileService fileService;
    private final ObjectProvider<SimpUserRegistry> simpUserRegistryProvider;
    private final Map<Long, WebSocket> activeSockets = new ConcurrentHashMap<>();
    private final Map<Long, String> accountUserIds = new ConcurrentHashMap<>();
    private final Map<Long, String> accountOwnerUserIds = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CachedMmUser> userNameCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> dmPeerToChannelId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, MattermostCredentials> activeCredentials = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PresenceStatus> lastKnownStatuses = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Long> lastWsEventTimestamp = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, java.util.concurrent.atomic.AtomicReference<Instant>> rateLimitUntilByAccount = new ConcurrentHashMap<>();
    private final ScheduledExecutorService statusPoller = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "mm-status-poller");
        t.setDaemon(true);
        return t;
    });

    public MattermostConnector(
            CryptoService cryptoService,
            ObjectMapper objectMapper,
            ConnectorEventSink eventSink,
            FileService fileService,
            ObjectProvider<SimpUserRegistry> simpUserRegistryProvider
    ) {
        super(cryptoService, objectMapper);
        this.eventSink = eventSink;
        this.fileService = fileService;
        this.simpUserRegistryProvider = simpUserRegistryProvider;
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

        JsonNode channels = getJson(creds, "/api/v4/users/me/channels");
        String myMmId = getOrFetchMmUserId(account.accountId(), creds);
        List<ExternalChatDto> result = new ArrayList<>();
        if (channels.isArray()) {
            List<String> dmPeerIds = new ArrayList<>();
            Map<String, String> channelToPeer = new java.util.HashMap<>();
            for (JsonNode ch : channels) {
                if ("D".equals(ch.path("type").asText(""))) {
                    String peerId = extractDmPeerId(ch.path("name").asText(""), myMmId);
                    if (peerId != null) {
                        dmPeerIds.add(peerId);
                        channelToPeer.put(ch.path("id").asText(), peerId);
                        dmPeerToChannelId.put(account.accountId() + ":" + peerId, ch.path("id").asText());
                    }
                }
            }
            Map<String, PresenceStatus> peerStatuses = fetchUserStatuses(creds, dmPeerIds);

            for (JsonNode ch : channels) {
                String id = ch.path("id").asText();
                String rawType = ch.path("type").asText("O");
                ChatType type = "D".equals(rawType) ? ChatType.PRIVATE : ChatType.GROUP;
                String title = ch.path("display_name").asText("");
                String peerId = channelToPeer.get(id);
                CachedMmUser peerInfo = peerId != null ? resolveUserInfo(account.accountId(), creds, peerId) : null;
                if (title.isBlank() && peerInfo != null && peerInfo.name() != null && !peerInfo.name().isBlank()) {
                    title = peerInfo.name();
                }
                if (title.isBlank()) {
                    title = ch.path("name").asText("Channel " + id);
                }
                long lastPostAt = ch.path("last_post_at").asLong(0);
                Instant lastAt = lastPostAt > 0 ? Instant.ofEpochMilli(lastPostAt) : null;
                String avatarPath = peerInfo != null ? peerInfo.avatarPath() : null;
                PresenceStatus status = peerId != null ? peerStatuses.get(peerId) : null;
                result.add(new ExternalChatDto(id, type, title, lastAt, avatarPath, status, null));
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
                String senderId = post.path("user_id").asText();
                MessageDirection dir = senderId.equals(mmUserId)
                        ? MessageDirection.OUTGOING
                        : MessageDirection.INCOMING;
                CachedMmUser senderInfo = resolveUserInfo(account.accountId(), creds, senderId);
                String senderName = senderInfo != null ? senderInfo.name() : null;
                String senderAvatar = senderInfo != null ? senderInfo.avatarPath() : null;
                String rootId = post.path("root_id").asText("");
                String replyTo = rootId.isBlank() ? null : rootId;
                String preview = null;
                if (replyTo != null) {
                    JsonNode parent = posts.path(replyTo);
                    if (!parent.isMissingNode()) {
                        preview = truncatePreview(parent.path("message").asText(""));
                    }
                }
                result.add(new ExternalMessageDto(
                        post.path("id").asText(),
                        senderId,
                        senderName,
                        null,
                        post.path("message").asText(""),
                        dir,
                        Instant.ofEpochMilli(post.path("create_at").asLong(System.currentTimeMillis())),
                        replyTo,
                        replyTo,
                        preview,
                        senderAvatar
                ));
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
        JsonNode created = postJson(creds, "/api/v4/posts", postPayload);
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
                            try {
                                String authPayload = objectMapper().writeValueAsString(Map.of(
                                        "seq", 1,
                                        "action", "authentication_challenge",
                                        "data", Map.of("token", creds.accessToken())
                                ));
                                webSocket.sendText(authPayload, true);
                                webSocket.request(1);
                                Thread.startVirtualThread(() -> catchUpMissedPosts(accountId, creds));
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
                                handleWsMessage(accountId, creds, frameBuffer.toString());
                                frameBuffer.setLength(0);
                            }
                            webSocket.request(1);
                            return null;
                        }

                        @Override
                        public void onError(WebSocket webSocket, Throwable error) {
                            log.warn("Mattermost WS error for account {}: {}", accountId, error.getMessage());
                            activeSockets.remove(accountId);
                        }

                        @Override
                        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                            activeSockets.remove(accountId);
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
            MessageDirection direction = senderId.equals(myMmId)
                    ? MessageDirection.OUTGOING
                    : MessageDirection.INCOMING;

            String rootId = post.path("root_id").asText("");
            String replyTo = rootId.isBlank() ? null : rootId;
            CachedMmUser senderInfo = resolveUserInfo(accountId, creds, senderId);
            String senderName = senderInfo != null ? senderInfo.name() : null;
            String senderAvatar = senderInfo != null ? senderInfo.avatarPath() : null;

            eventSink.publish(new ConnectorEvent.MessageUpsertedEvent(
                    accountId,
                    post.path("channel_id").asText(),
                    event.path("data").path("channel_display_name").asText("Mattermost"),
                    "D".equals(event.path("data").path("channel_type").asText()) ? ChatType.PRIVATE : ChatType.GROUP,
                    new ExternalMessageDto(
                            post.path("id").asText(),
                            senderId.isBlank() ? null : senderId,
                            senderName,
                            null,
                            post.path("message").asText(""),
                            direction,
                            Instant.ofEpochMilli(post.path("create_at").asLong(System.currentTimeMillis())),
                            replyTo,
                            replyTo,
                            null,
                            senderAvatar
                    ),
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
        String channelId = dmPeerToChannelId.get(accountId + ":" + mmUserId);
        if (channelId == null) {
            try {
                String myMmId = getOrFetchMmUserId(accountId, creds);
                JsonNode channels = getJson(creds, "/api/v4/users/me/channels");
                if (channels.isArray()) {
                    for (JsonNode ch : channels) {
                        if ("D".equals(ch.path("type").asText(""))) {
                            String peerId = extractDmPeerId(ch.path("name").asText(""), myMmId);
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
        PresenceStatus status = mapMattermostStatus(data.path("status").asText(""));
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
                    JsonNode channels = getJson(creds, "/api/v4/users/me/channels");
                    if (channels.isArray()) {
                        for (JsonNode ch : channels) {
                            if ("D".equals(ch.path("type").asText(""))) {
                                String peerId = extractDmPeerId(ch.path("name").asText(""), myMmId);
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
                Map<String, PresenceStatus> latest = fetchUserStatuses(creds, peerIds);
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

    private void applyAndNotifyStatus(Long accountId, String channelId, PresenceStatus status) {
        eventSink.publish(new ConnectorEvent.PresenceUpdatedEvent(accountId, channelId, status, null));
    }

    private static String truncatePreview(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String singleLine = text.replaceAll("\\s+", " ").trim();
        return singleLine.length() <= 140 ? singleLine : singleLine.substring(0, 140) + "…";
    }

    private String extractDmPeerId(String channelName, String myMmId) {
        if (channelName == null || !channelName.contains("__") || myMmId == null) {
            return null;
        }
        String[] parts = channelName.split("__");
        if (parts.length != 2) {
            return null;
        }
        if (parts[0].equals(myMmId)) {
            return parts[1];
        }
        if (parts[1].equals(myMmId)) {
            return parts[0];
        }
        return null;
    }

    private Map<String, PresenceStatus> fetchUserStatuses(MattermostCredentials creds, List<String> userIds) {
        Map<String, PresenceStatus> statuses = new java.util.HashMap<>();
        if (userIds == null || userIds.isEmpty()) {
            return statuses;
        }
        try {
            JsonNode arr = postJson(creds, "/api/v4/users/status/ids", userIds);
            if (arr.isArray()) {
                for (JsonNode node : arr) {
                    String uid = node.path("user_id").asText("");
                    if (!uid.isBlank()) {
                        statuses.put(uid, mapMattermostStatus(node.path("status").asText("")));
                    }
                }
            }
        } catch (Exception e) {
            log.debug("Failed to fetch Mattermost user statuses: {}", e.getMessage());
        }
        return statuses;
    }

    private PresenceStatus mapMattermostStatus(String status) {
        if (status == null) {
            return PresenceStatus.UNKNOWN;
        }
        return switch (status.toLowerCase(java.util.Locale.ROOT)) {
            case "online" -> PresenceStatus.ONLINE;
            case "away" -> PresenceStatus.AWAY;
            case "dnd" -> PresenceStatus.DND;
            case "offline" -> PresenceStatus.OFFLINE;
            default -> PresenceStatus.UNKNOWN;
        };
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
            JsonNode user = getJson(creds, "/api/v4/users/" + mmUserId);
            String nickname = user.path("nickname").asText("").trim();
            String fullName = (user.path("first_name").asText("") + " " + user.path("last_name").asText("")).trim();
            String username = user.path("username").asText("").trim();
            String resolved = !nickname.isEmpty() ? nickname : (!fullName.isEmpty() ? fullName : username);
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
                ChatType chatType = "D".equals(ch.path("type").asText()) ? ChatType.PRIVATE : ChatType.GROUP;
                for (int i = order.size() - 1; i >= 0; i--) {
                    JsonNode post = posts.path(order.get(i).asText());
                    if (post.isMissingNode() || !post.path("type").asText("").isBlank()) {
                        continue;
                    }
                    String senderId = post.path("user_id").asText("");
                    MessageDirection dir = senderId.equals(myMmId) ? MessageDirection.OUTGOING : MessageDirection.INCOMING;
                    CachedMmUser senderInfo = resolveUserInfo(accountId, creds, senderId);
                    String rootId = post.path("root_id").asText("");
                    String replyTo = rootId.isBlank() ? null : rootId;
                    eventSink.publish(new ConnectorEvent.MessageUpsertedEvent(
                            accountId,
                            channelId,
                            channelTitle,
                            chatType,
                            new ExternalMessageDto(
                                    post.path("id").asText(),
                                    senderId.isBlank() ? null : senderId,
                                    senderInfo != null ? senderInfo.name() : null,
                                    null,
                                    post.path("message").asText(""),
                                    dir,
                                    Instant.ofEpochMilli(post.path("create_at").asLong(System.currentTimeMillis())),
                                    replyTo,
                                    replyTo,
                                    null,
                                    senderInfo != null ? senderInfo.avatarPath() : null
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
        ConnectorNetworkGuard.validateHttpUrl(creds.serverUrl(), "Mattermost");
        try {
            String json = objectMapper().writeValueAsString(body);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(creds.serverUrl() + path))
                    .header("Authorization", "Bearer " + creds.accessToken())
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(10))
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            return execute(req, accountId);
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

    @PreDestroy
    public void shutdown() {
        statusPoller.shutdownNow();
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
