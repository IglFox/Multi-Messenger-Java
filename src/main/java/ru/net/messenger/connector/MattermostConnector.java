package ru.net.messenger.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.service.CryptoService;
import ru.net.messenger.service.IncomingMessageService;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Коннектор Mattermost на базе официального REST API v4 и WebSocket API.
 * Использует встроенный java.net.http.HttpClient без дополнительных внешних зависимостей.
 */
@Component
public class MattermostConnector extends AbstractMessengerConnector {

    private static final Logger log = LoggerFactory.getLogger(MattermostConnector.class);

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private final IncomingMessageService incomingMessageService;
    private final Map<Long, WebSocket> activeSockets = new ConcurrentHashMap<>();
    private final Map<Long, String> accountUserIds = new ConcurrentHashMap<>();

    public MattermostConnector(
            CryptoService cryptoService,
            ObjectMapper objectMapper,
            IncomingMessageService incomingMessageService
    ) {
        super(cryptoService, objectMapper);
        this.incomingMessageService = incomingMessageService;
    }

    @Override
    public ProviderType provider() {
        return ProviderType.MATTERMOST;
    }

    @Override
    public boolean useThreadRootForReply() {
        return true;
    }

    @Override
    public void verifyConnection(ConnectedAccount account) {
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        JsonNode me = getJson(creds, "/api/v4/users/me");
        String mmUserId = me.path("id").asText(null);
        if (mmUserId == null) {
            throw providerError("Unexpected /users/me response");
        }
        accountUserIds.put(account.getId(), mmUserId);
        ensureWebSocketStarted(account.getId(), creds);
    }

    @Override
    public List<ExternalChat> syncChats(ConnectedAccount account) {
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        ensureWebSocketStarted(account.getId(), creds);

        JsonNode channels = getJson(creds, "/api/v4/users/me/channels");
        List<ExternalChat> result = new ArrayList<>();
        if (channels.isArray()) {
            for (JsonNode ch : channels) {
                String id = ch.path("id").asText();
                String rawType = ch.path("type").asText("O");
                ChatType type = "D".equals(rawType) ? ChatType.PRIVATE : ChatType.GROUP;
                String title = ch.path("display_name").asText("");
                if (title.isBlank()) {
                    title = ch.path("name").asText("Channel " + id);
                }
                long lastPostAt = ch.path("last_post_at").asLong(0);
                Instant lastAt = lastPostAt > 0 ? Instant.ofEpochMilli(lastPostAt) : null;
                result.add(new ExternalChat(id, type, title, lastAt));
            }
        }
        return result;
    }

    @Override
    public List<ExternalMessage> fetchMessages(ConnectedAccount account, String externalChatId, int limit) {
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        String mmUserId = getOrFetchMmUserId(account.getId(), creds);

        JsonNode root = getJson(creds, "/api/v4/channels/" + externalChatId + "/posts?per_page=" + Math.clamp(limit, 1, 100));
        JsonNode order = root.path("order");
        JsonNode posts = root.path("posts");

        List<ExternalMessage> result = new ArrayList<>();
        if (order.isArray()) {
            for (JsonNode postIdNode : order) {
                JsonNode post = posts.path(postIdNode.asText());
                if (post.isMissingNode() || !post.path("type").asText("").isBlank()) {
                    continue;
                }
                String senderId = post.path("user_id").asText();
                MessageDirection dir = senderId.equals(mmUserId)
                        ? MessageDirection.OUTGOING
                        : MessageDirection.INCOMING;
                String rootId = post.path("root_id").asText("");
                String replyTo = rootId.isBlank() ? null : rootId;
                String preview = null;
                if (replyTo != null) {
                    JsonNode parent = posts.path(replyTo);
                    if (!parent.isMissingNode()) {
                        preview = IncomingMessageService.truncatePreview(parent.path("message").asText(""));
                    }
                }
                result.add(new ExternalMessage(
                        post.path("id").asText(),
                        senderId,
                        null,
                        null,
                        post.path("message").asText(""),
                        dir,
                        Instant.ofEpochMilli(post.path("create_at").asLong(System.currentTimeMillis())),
                        replyTo,
                        replyTo,
                        preview
                ));
            }
        }
        return result;
    }

    @Override
    public String sendMessage(
            ConnectedAccount account,
            String externalChatId,
            String subject,
            String body,
            String replyToExternalId
    ) {
        MattermostCredentials creds = readCredentials(account, MattermostCredentials.class);
        Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("channel_id", externalChatId);
        payload.put("message", body);
        if (replyToExternalId != null && !replyToExternalId.isBlank()) {
            String resolvedRootId = resolveTrueRootId(creds, replyToExternalId);
            payload.put("root_id", resolvedRootId);
        }
        JsonNode created = postJson(creds, "/api/v4/posts", payload);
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

    public void disconnect(Long accountId) {
        accountUserIds.remove(accountId);
        WebSocket ws = activeSockets.remove(accountId);
        if (ws != null) {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "Disconnected");
        }
    }

    private String getOrFetchMmUserId(Long accountId, MattermostCredentials creds) {
        return accountUserIds.computeIfAbsent(accountId, id -> {
            JsonNode me = getJson(creds, "/api/v4/users/me");
            return me.path("id").asText("");
        });
    }

    private void ensureWebSocketStarted(Long accountId, MattermostCredentials creds) {
        activeSockets.computeIfAbsent(accountId, id -> connectWebSocket(id, creds));
    }

    private WebSocket connectWebSocket(Long accountId, MattermostCredentials creds) {
        String wsUrl = creds.serverUrl()
                .replaceFirst("^https://", "wss://")
                .replaceFirst("^http://", "ws://") + "/api/v4/websocket";

        StringBuilder frameBuffer = new StringBuilder();
        try {
            return httpClient.newWebSocketBuilder()
                    .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                        @Override
                        public void onOpen(WebSocket webSocket) {
                            String authPayload = "{\"seq\":1,\"action\":\"authentication_challenge\",\"data\":{\"token\":\""
                                    + creds.accessToken().replace("\"", "\\\"") + "\"}}";
                            webSocket.sendText(authPayload, true);
                            webSocket.request(1);
                        }

                        @Override
                        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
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
            JsonNode event = objectMapper().readTree(rawJson);
            if (!"posted".equals(event.path("event").asText())) {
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

            incomingMessageService.recordMessage(
                    accountId,
                    post.path("channel_id").asText(),
                    event.path("data").path("channel_display_name").asText("Mattermost"),
                    "D".equals(event.path("data").path("channel_type").asText()) ? ChatType.PRIVATE : ChatType.GROUP,
                    post.path("id").asText(),
                    null,
                    post.path("message").asText(""),
                    direction,
                    Instant.ofEpochMilli(post.path("create_at").asLong(System.currentTimeMillis())),
                    replyTo,
                    replyTo,
                    null
            );
        } catch (Exception e) {
            log.debug("Failed to parse Mattermost WS frame", e);
        }
    }

    private JsonNode getJson(MattermostCredentials creds, String path) {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(creds.serverUrl() + path))
                .header("Authorization", "Bearer " + creds.accessToken())
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        return execute(req);
    }

    private JsonNode postJson(MattermostCredentials creds, String path, Object body) {
        try {
            String json = objectMapper().writeValueAsString(body);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(creds.serverUrl() + path))
                    .header("Authorization", "Bearer " + creds.accessToken())
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(10))
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            return execute(req);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw providerError("Failed to serialize Mattermost request", e);
        }
    }

    private JsonNode execute(HttpRequest req) {
        try {
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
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
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw providerError("Mattermost request failed", e);
        }
    }

    @PreDestroy
    public void shutdown() {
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
