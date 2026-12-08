package ru.net.messenger.web;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.net.messenger.dto.EditMessageRequest;
import ru.net.messenger.dto.ForwardMessageRequest;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.dto.SendMessageRequest;
import ru.net.messenger.service.MessageService;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api")
public class MessageController {

    private final MessageService messageService;

    public MessageController(MessageService messageService) {
        this.messageService = messageService;
    }

    @GetMapping("/chats/{chatId}/messages")
    public List<MessageDto> history(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long chatId,
            @RequestParam(required = false) Instant before,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return messageService.getChatMessages(userId, chatId, before, limit);
    }

    @PostMapping("/chats/{chatId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public MessageDto send(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long chatId,
            @Valid @RequestBody SendMessageRequest request
    ) {
        return messageService.sendMessage(userId, chatId, request);
    }

    @PostMapping("/messages/{id}/forward")
    @ResponseStatus(HttpStatus.CREATED)
    public MessageDto forward(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long id,
            @Valid @RequestBody ForwardMessageRequest request
    ) {
        return messageService.forwardMessage(userId, id, request.targetChatId());
    }

    @PatchMapping("/messages/{id}")
    public MessageDto edit(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long id,
            @Valid @RequestBody EditMessageRequest request
    ) {
        return messageService.editMessage(userId, id, request.body());
    }

    @DeleteMapping("/messages/{id}")
    public MessageDto delete(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long id,
            @RequestParam(defaultValue = "false") boolean forEveryone
    ) {
        return messageService.deleteMessage(userId, id, forEveryone);
    }

    @GetMapping("/messages/search")
    public List<MessageDto> search(
            @AuthenticationPrincipal Long userId,
            @RequestParam String q
    ) {
        return messageService.search(userId, q);
    }
}
