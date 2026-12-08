package ru.net.messenger.web;

import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.ChatDto;
import ru.net.messenger.dto.HistoryLoadResponse;
import ru.net.messenger.dto.MarkChatReadRequest;
import ru.net.messenger.service.ChatService;
import ru.net.messenger.service.FileService;
import ru.net.messenger.service.HistorySyncService;

import java.util.List;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/chats")
public class ChatController {

    private final ChatService chatService;
    private final FileService fileService;
    private final HistorySyncService historySyncService;

    public ChatController(
            ChatService chatService,
            FileService fileService,
            HistorySyncService historySyncService
    ) {
        this.chatService = chatService;
        this.fileService = fileService;
        this.historySyncService = historySyncService;
    }

    @GetMapping
    public List<ChatDto> list(
            @AuthenticationPrincipal Long userId,
            @RequestParam(required = false) ProviderType provider,
            @RequestParam(required = false) Long accountId
    ) {
        return chatService.listChats(userId, provider, accountId);
    }

    @GetMapping("/{id}")
    public ChatDto get(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        return chatService.getChat(userId, id);
    }

    @GetMapping("/{id}/avatar")
    public ResponseEntity<Resource> avatar(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        Chat chat = chatService.getOwnedChat(userId, id);
        Resource resource = fileService.loadAvatarResource(chat.getAvatarPath());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.IMAGE_JPEG)
                .body(resource);
    }

    @PostMapping("/{id}/history/load")
    public HistoryLoadResponse loadHistory(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long id,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return historySyncService.loadOlderHistory(userId, id, limit);
    }

    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAsRead(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long id,
            @RequestBody(required = false) MarkChatReadRequest request
    ) {
        chatService.markChatAsRead(userId, id, request != null ? request.lastReadExternalMessageId() : null);
    }
}
