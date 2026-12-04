package ru.net.messenger.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.ChatDto;
import ru.net.messenger.service.ChatService;

import java.util.List;

@RestController
@RequestMapping("/api/chats")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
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
}
