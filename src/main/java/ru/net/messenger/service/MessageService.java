package ru.net.messenger.service;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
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
    private final RealtimeEventService realtimeEventService;
    private final TransactionTemplate transactionTemplate;

    public MessageService(
            MessageRepository messageRepository,
            ChatService chatService,
            ConnectorRegistry connectorRegistry,
            RealtimeEventService realtimeEventService,
            TransactionTemplate transactionTemplate
    ) {
        this.messageRepository = messageRepository;
        this.chatService = chatService;
        this.connectorRegistry = connectorRegistry;
        this.realtimeEventService = realtimeEventService;
        this.transactionTemplate = transactionTemplate;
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

    /**
     * Отправка сообщения: сетевой вызов к внешнему API выполняется вне транзакции БД,
     * чтобы не удерживать соединение из пула HikariCP на время сетевого ожидания.
     */
    public MessageDto sendMessage(Long userId, Long chatId, SendMessageRequest request) {
        OutboundTarget target = transactionTemplate.execute(status -> {
            Chat chat = chatService.getOwnedChat(userId, chatId);
            ConnectedAccount account = chat.getConnectedAccount();
            account.getUser().getId();

            String replyToExtId = null;
            String threadRootExtId = null;
            String replyPreview = null;

            if (request.replyToMessageId() != null) {
                Message parent = messageRepository.findById(request.replyToMessageId())
                        .filter(m -> m.getChat().getId().equals(chatId))
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Reply target not found in this chat"));
                replyToExtId = parent.getExternalMessageId();
                threadRootExtId = parent.getThreadRootExternalId() != null
                        ? parent.getThreadRootExternalId()
                        : parent.getExternalMessageId();
                replyPreview = IncomingMessageService.truncatePreview(parent.getBody());
                if (replyPreview == null) {
                    replyPreview = "Исходное сообщение недоступно";
                }
            }

            return new OutboundTarget(
                    account,
                    account.getProvider(),
                    chat.getExternalChatId(),
                    replyToExtId,
                    threadRootExtId,
                    replyPreview
            );
        });

        var connector = connectorRegistry.getRequired(target.provider());
        String connectorReplyId = connector.useThreadRootForReply()
                ? target.threadRootExtId()
                : target.replyToExtId();

        String externalId = connector.sendMessage(
                target.account(), target.externalChatId(), request.subject(), request.body(), connectorReplyId
        );

        Instant now = Instant.now();
        MessageDto dto;
        try {
            dto = transactionTemplate.execute(status -> {
                Chat chat = chatService.getOwnedChat(userId, chatId);
                Message msg = new Message(
                        chat,
                        null,
                        externalId,
                        request.subject(),
                        request.body(),
                        MessageDirection.OUTGOING,
                        now
                );
                msg.setReplyToExternalId(target.replyToExtId());
                msg.setThreadRootExternalId(connector.useThreadRootForReply() ? target.threadRootExtId() : null);
                msg.setReplyPreview(target.replyPreview());

                Message saved = messageRepository.save(msg);
                chat.setLastMessageAt(now);
                return MessageDto.from(saved);
            });
        } catch (DataIntegrityViolationException e) {
            // Гонка с WS-эхом: сообщение с этим externalId уже сохранено фоновым потоком
            dto = transactionTemplate.execute(status -> messageRepository
                    .findByChatIdAndExternalMessageId(chatId, externalId)
                    .map(MessageDto::from)
                    .orElseThrow(() -> e));
        }

        realtimeEventService.notifyNewMessage(userId, dto);
        return dto;
    }

    public MessageDto forwardMessage(Long userId, Long messageId, Long targetChatId) {
        ForwardSource source = transactionTemplate.execute(status -> {
            Message original = messageRepository.findById(messageId)
                    .filter(m -> m.getChat().getConnectedAccount().getUser().getId().equals(userId))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
            return new ForwardSource(
                    original.getChat().getConnectedAccount().getProvider(),
                    original.getSubject(),
                    original.getBody()
            );
        });

        String forwardedBody = "[Переслано из " + source.provider() + "]\n"
                + (source.body() != null ? source.body() : "");

        return sendMessage(userId, targetChatId, new SendMessageRequest(forwardedBody, source.subject(), null));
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

    private record OutboundTarget(
            ConnectedAccount account,
            ProviderType provider,
            String externalChatId,
            String replyToExtId,
            String threadRootExtId,
            String replyPreview
    ) {
    }

    private record ForwardSource(ProviderType provider, String subject, String body) {
    }
}
