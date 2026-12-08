package ru.net.messenger.connector.mattermost;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.PresenceStatus;

import java.time.Instant;
import java.util.Locale;

/**
 * Маппер JSON-структур Mattermost REST/WebSocket API в унифицированные DTO коннектора.
 */
@Component
public class MattermostMapper {

    public ChatType toChatType(String rawChannelType) {
        return "D".equals(rawChannelType) ? ChatType.PRIVATE : ChatType.GROUP;
    }

    public String extractDmPeerId(String channelName, String myMmId) {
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

    public PresenceStatus mapStatus(String status) {
        if (status == null) {
            return PresenceStatus.UNKNOWN;
        }
        return switch (status.toLowerCase(Locale.ROOT)) {
            case "online" -> PresenceStatus.ONLINE;
            case "away" -> PresenceStatus.AWAY;
            case "dnd" -> PresenceStatus.DND;
            case "offline" -> PresenceStatus.OFFLINE;
            default -> PresenceStatus.UNKNOWN;
        };
    }

    public String resolveUserDisplayName(JsonNode user) {
        if (user == null || user.isMissingNode()) {
            return "";
        }
        String nickname = user.path("nickname").asText("").trim();
        if (!nickname.isEmpty()) {
            return nickname;
        }
        String fullName = (user.path("first_name").asText("") + " " + user.path("last_name").asText("")).trim();
        if (!fullName.isEmpty()) {
            return fullName;
        }
        return user.path("username").asText("").trim();
    }

    public ExternalChatDto toExternalChat(JsonNode ch, String title, String avatarPath, PresenceStatus status) {
        String id = ch.path("id").asText();
        ChatType type = toChatType(ch.path("type").asText("O"));
        long lastPostAt = ch.path("last_post_at").asLong(0);
        Instant lastAt = lastPostAt > 0 ? Instant.ofEpochMilli(lastPostAt) : null;
        return new ExternalChatDto(id, type, title, lastAt, avatarPath, status, null);
    }

    public ExternalMessageDto toExternalMessage(
            JsonNode post,
            String myMmId,
            String senderName,
            String senderAvatar,
            String replyPreview
    ) {
        String senderId = post.path("user_id").asText("");
        MessageDirection direction = senderId.equals(myMmId)
                ? MessageDirection.OUTGOING
                : MessageDirection.INCOMING;
        String rootId = post.path("root_id").asText("");
        String replyTo = rootId.isBlank() ? null : rootId;
        return new ExternalMessageDto(
                post.path("id").asText(),
                senderId.isBlank() ? null : senderId,
                senderName,
                null,
                post.path("message").asText(""),
                direction,
                Instant.ofEpochMilli(post.path("create_at").asLong(System.currentTimeMillis())),
                replyTo,
                replyTo,
                replyPreview,
                senderAvatar
        );
    }

    public String truncatePreview(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String singleLine = text.replaceAll("\\s+", " ").trim();
        return singleLine.length() <= 140 ? singleLine : singleLine.substring(0, 140) + "…";
    }
}
