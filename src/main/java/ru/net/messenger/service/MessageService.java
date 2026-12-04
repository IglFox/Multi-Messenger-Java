package ru.net.messenger.service;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.dto.SendMessageRequest;
import ru.net.messenger.repo.MessageRepository;

import java.time.Instant;
import java.util.List;

@Service
public class MessageService {

    private final MessageRepository messageRepository;
    private final ChatService chatService;
    private final ConnectorRegistry connectorRegistry;

    public MessageService(
            MessageRepository messageRepository,
            ChatService chatService,
            ConnectorRegistry connectorRegistry
    ) {
        this.messageRepository = messageRepository;
        this.chatService = chatService;
        this.connectorRegistry = connectorRegistry;
    }

    @Transactional(readOnly = true)
    public List<MessageDto> getChatMessages(Long userId, Long chatId, int limit) {
        chatService.getOwnedChat(userId, chatId);
        int safeLimit = Math.clamp(limit, 1, 100);
        return messageRepository.findRecentByChatId(chatId, PageRequest.of(0, safeLimit))
                .stream()
                .map(MessageDto::from)
                .toList();
    }

    @Transactional
    public MessageDto sendMessage(Long userId, Long chatId, SendMessageRequest request) {
        Chat chat = chatService.getOwnedChat(userId, chatId);

        String externalId = connectorRegistry
                .getRequired(chat.getConnectedAccount().getProvider())
                .sendMessage(chat.getConnectedAccount(), chat.getExternalChatId(), request.subject(), request.body());

        Instant now = Instant.now();
        Message saved = messageRepository.save(new Message(
                chat,
                null,
                externalId,
                request.subject(),
                request.body(),
                MessageDirection.OUTGOING,
                now
        ));
        chat.setLastMessageAt(now);
        return MessageDto.from(saved);
    }

    @Transactional
    public MessageDto forwardMessage(Long userId, Long messageId, Long targetChatId) {
        Message original = messageRepository.findById(messageId)
                .filter(m -> m.getChat().getConnectedAccount().getUser().getId().equals(userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));

        String forwardedBody = "[Переслано из " + original.getChat().getConnectedAccount().getProvider() + "]\n"
                + (original.getBody() != null ? original.getBody() : "");

        return sendMessage(userId, targetChatId, new SendMessageRequest(forwardedBody, original.getSubject()));
    }

    @Transactional(readOnly = true)
    public List<MessageDto> search(Long userId, String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        return messageRepository.searchByUserId(userId, query.trim(), PageRequest.of(0, 50))
                .stream()
                .map(MessageDto::from)
                .toList();
    }
}
