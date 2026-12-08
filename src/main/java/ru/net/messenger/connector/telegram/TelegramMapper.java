package ru.net.messenger.connector.telegram;

import it.tdlight.client.SimpleTelegramClient;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import ru.net.messenger.connector.model.ExternalAttachmentDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.service.FileService;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Преобразует типы TDLib (чаты, отправителей, контент и вложения) в единые DTO агрегатора.
 */
@Component
public class TelegramMapper {

    private static final Logger log = LoggerFactory.getLogger(TelegramMapper.class);
    private static final Duration CACHE_TTL = Duration.ofMinutes(5);

    private record CachedEntry<T>(T value, Instant expiresAt) {
        boolean isValid() {
            return Instant.now().isBefore(expiresAt);
        }
    }

    private final ConcurrentHashMap<Long, CachedEntry<ChatMeta>> chatMetaCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CachedEntry<String>> senderNameCache = new ConcurrentHashMap<>();

    public void cacheChatMeta(long chatId, String title, ChatType type) {
        if (title != null && !title.isBlank()) {
            chatMetaCache.put(chatId, new CachedEntry<>(new ChatMeta(title, type), Instant.now().plus(CACHE_TTL)));
        }
    }

    public void invalidateChatMeta(long chatId) {
        chatMetaCache.remove(chatId);
    }

    public void invalidateUser(long userId) {
        senderNameCache.remove("u:" + userId);
    }

    public ChatMeta resolveChatMeta(SimpleTelegramClient client, long chatId) {
        CachedEntry<ChatMeta> cached = chatMetaCache.get(chatId);
        if (cached != null && cached.isValid()) {
            return cached.value();
        }
        ChatType fallbackType = chatId < 0 ? ChatType.GROUP : ChatType.PRIVATE;
        if (client == null) {
            return new ChatMeta("Telegram #" + chatId, fallbackType);
        }
        try {
            TdApi.Chat tdChat = client.send(new TdApi.GetChat(chatId)).get(5, TimeUnit.SECONDS);
            if (tdChat != null && tdChat.title != null && !tdChat.title.isBlank()) {
                ChatType resolvedType = (tdChat.type instanceof TdApi.ChatTypePrivate)
                        ? ChatType.PRIVATE
                        : ChatType.GROUP;
                ChatMeta meta = new ChatMeta(tdChat.title, resolvedType);
                chatMetaCache.put(chatId, new CachedEntry<>(meta, Instant.now().plus(CACHE_TTL)));
                return meta;
            }
        } catch (Exception ignored) {
        }
        return new ChatMeta("Telegram #" + chatId, fallbackType);
    }

    public String extractSenderExternalId(TdApi.MessageSender senderId) {
        if (senderId instanceof TdApi.MessageSenderUser u) {
            return String.valueOf(u.userId);
        }
        if (senderId instanceof TdApi.MessageSenderChat c) {
            return String.valueOf(c.chatId);
        }
        return null;
    }

    public String resolveSenderName(SimpleTelegramClient client, TdApi.MessageSender senderId) {
        if (senderId == null) {
            return null;
        }
        if (senderId instanceof TdApi.MessageSenderUser u) {
            String cacheKey = "u:" + u.userId;
            CachedEntry<String> cached = senderNameCache.get(cacheKey);
            if (cached != null && cached.isValid()) {
                return cached.value();
            }
            if (client == null) {
                return null;
            }
            try {
                TdApi.User user = client.send(new TdApi.GetUser(u.userId)).get(5, TimeUnit.SECONDS);
                if (user != null) {
                    String first = user.firstName != null ? user.firstName : "";
                    String last = user.lastName != null ? user.lastName : "";
                    String name = (first + " " + last).trim();
                    if (name.isBlank()
                            && user.usernames != null
                            && user.usernames.activeUsernames != null
                            && user.usernames.activeUsernames.length > 0) {
                        name = user.usernames.activeUsernames[0];
                    }
                    if (!name.isBlank()) {
                        senderNameCache.put(cacheKey, new CachedEntry<>(name, Instant.now().plus(CACHE_TTL)));
                        return name;
                    }
                }
            } catch (Exception e) {
                log.debug("Failed to resolve Telegram user {}: {}", u.userId, e.getMessage());
            }
            return null;
        }
        if (senderId instanceof TdApi.MessageSenderChat c) {
            String cacheKey = "c:" + c.chatId;
            CachedEntry<String> cached = senderNameCache.get(cacheKey);
            if (cached != null && cached.isValid()) {
                return cached.value();
            }
            if (client == null) {
                return null;
            }
            try {
                TdApi.Chat chat = client.send(new TdApi.GetChat(c.chatId)).get(5, TimeUnit.SECONDS);
                if (chat != null && chat.title != null && !chat.title.isBlank()) {
                    senderNameCache.put(cacheKey, new CachedEntry<>(chat.title, Instant.now().plus(CACHE_TTL)));
                    return chat.title;
                }
            } catch (Exception e) {
                log.debug("Failed to resolve Telegram chat {}: {}", c.chatId, e.getMessage());
            }
            return null;
        }
        return null;
    }

    public ExtractedTdContent extractTdContent(TdApi.Message tdMsg) {
        TdApi.MessageContent content = tdMsg.content;
        if (content instanceof TdApi.MessageText textContent) {
            String text = textContent.text != null ? textContent.text.text : "";
            return new ExtractedTdContent(text, null, null, null);
        }
        if (content instanceof TdApi.MessageDocument doc && doc.document != null) {
            String caption = doc.caption != null ? doc.caption.text : "";
            String name = (doc.document.fileName != null && !doc.document.fileName.isBlank())
                    ? doc.document.fileName
                    : "document_" + tdMsg.id;
            return new ExtractedTdContent(caption, doc.document.document, name, doc.document.mimeType);
        }
        if (content instanceof TdApi.MessagePhoto photo && photo.photo != null
                && photo.photo.sizes != null && photo.photo.sizes.length > 0) {
            String caption = photo.caption != null ? photo.caption.text : "";
            TdApi.PhotoSize largest = photo.photo.sizes[photo.photo.sizes.length - 1];
            return new ExtractedTdContent(caption, largest.photo, "photo_" + tdMsg.id + ".jpg", "image/jpeg");
        }
        if (content instanceof TdApi.MessageVideo video && video.video != null) {
            String caption = video.caption != null ? video.caption.text : "";
            String name = (video.video.fileName != null && !video.video.fileName.isBlank())
                    ? video.video.fileName
                    : "video_" + tdMsg.id + ".mp4";
            return new ExtractedTdContent(caption, video.video.video, name, video.video.mimeType);
        }
        if (content instanceof TdApi.MessageAudio audio && audio.audio != null) {
            String caption = audio.caption != null ? audio.caption.text : "";
            String name = (audio.audio.fileName != null && !audio.audio.fileName.isBlank())
                    ? audio.audio.fileName
                    : "audio_" + tdMsg.id + ".mp3";
            return new ExtractedTdContent(caption, audio.audio.audio, name, audio.audio.mimeType);
        }
        if (content instanceof TdApi.MessageVoiceNote voice && voice.voiceNote != null) {
            String caption = voice.caption != null ? voice.caption.text : "";
            return new ExtractedTdContent(caption, voice.voiceNote.voice, "voice_" + tdMsg.id + ".ogg", voice.voiceNote.mimeType);
        }
        return null;
    }

    public ExternalMessageDto toExternalMessage(SimpleTelegramClient client, TdApi.Message tdMsg, ExtractedTdContent extracted) {
        return toExternalMessage(client, tdMsg, extracted, List.of());
    }

    public ExternalMessageDto toExternalMessage(
            SimpleTelegramClient client,
            TdApi.Message tdMsg,
            ExtractedTdContent extracted,
            List<ExternalAttachmentDto> attachments
    ) {
        MessageDirection direction = tdMsg.isOutgoing ? MessageDirection.OUTGOING : MessageDirection.INCOMING;
        String senderExtId = extractSenderExternalId(tdMsg.senderId);
        String senderName = resolveSenderName(client, tdMsg.senderId);
        String replyToExtId = null;
        if (tdMsg.replyTo instanceof TdApi.MessageReplyToMessage reply) {
            replyToExtId = String.valueOf(reply.messageId);
        }
        return new ExternalMessageDto(
                String.valueOf(tdMsg.id),
                senderExtId,
                senderName,
                null,
                extracted.text(),
                direction,
                java.time.Instant.ofEpochSecond(tdMsg.date),
                replyToExtId,
                null,
                null,
                null,
                attachments
        );
    }

    /**
     * Копирует аватар только если файл уже скачан локально в кэш TDLib (без сетевых запросов).
     */
    public String copyCachedAvatar(TdApi.File photoFile, String avatarKey, FileService fileService) {
        if (photoFile == null || fileService == null) {
            return null;
        }
        if (photoFile.local != null && photoFile.local.isDownloadingCompleted
                && photoFile.local.path != null && !photoFile.local.path.isBlank()) {
            return fileService.copyAvatarFile(avatarKey, Path.of(photoFile.local.path));
        }
        return null;
    }

    public String downloadAvatar(
            SimpleTelegramClient client,
            TdApi.File photoFile,
            String avatarKey,
            FileService fileService
    ) {
        if (client == null || photoFile == null || fileService == null) {
            return null;
        }
        String cached = copyCachedAvatar(photoFile, avatarKey, fileService);
        if (cached != null) {
            return cached;
        }
        try {
            TdApi.File file = client.send(new TdApi.DownloadFile(photoFile.id, 1, 0, 0, true))
                    .get(5, TimeUnit.SECONDS);
            return copyCachedAvatar(file, avatarKey, fileService);
        } catch (Exception e) {
            if (isFloodWait(e) || isTimeout(e)) {
                throw new IllegalStateException("Telegram rate limit or timeout during avatar download", e);
            }
            log.debug("Failed to download Telegram avatar {}: {}", avatarKey, e.getMessage());
        }
        return null;
    }

    static boolean isFloodWait(Throwable error) {
        Throwable current = error;
        while (current != null) {
            String msg = current.getMessage();
            if (msg != null && (msg.contains("FLOOD_WAIT")
                    || msg.contains("420")
                    || msg.contains("429")
                    || msg.contains("Too Many Requests"))) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    static boolean isTimeout(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof java.util.concurrent.TimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    public PresenceInfo mapUserStatus(TdApi.UserStatus status) {
        if (status instanceof TdApi.UserStatusOnline) {
            return new PresenceInfo(PresenceStatus.ONLINE, null);
        }
        if (status instanceof TdApi.UserStatusOffline offline) {
            Instant seen = offline.wasOnline > 0 ? Instant.ofEpochSecond(offline.wasOnline) : null;
            return new PresenceInfo(PresenceStatus.OFFLINE, seen);
        }
        if (status instanceof TdApi.UserStatusRecently) {
            return new PresenceInfo(PresenceStatus.RECENTLY, null);
        }
        if (status instanceof TdApi.UserStatusLastWeek
                || status instanceof TdApi.UserStatusLastMonth
                || status instanceof TdApi.UserStatusEmpty) {
            return new PresenceInfo(PresenceStatus.OFFLINE, null);
        }
        return new PresenceInfo(PresenceStatus.UNKNOWN, null);
    }

    public record PresenceInfo(PresenceStatus status, Instant lastSeenAt) {
    }

    public record ChatMeta(String title, ChatType type) {
    }

    public record ExtractedTdContent(String text, TdApi.File file, String fileName, String mimeType) {
    }
}
