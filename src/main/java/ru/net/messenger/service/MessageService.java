package ru.net.messenger.service;

import org.hibernate.Hibernate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.domain.Attachment;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.AttachmentDto;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.dto.SendMessageRequest;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.MessageRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class MessageService {

    private final MessageRepository messageRepository;
    private final AttachmentRepository attachmentRepository;
    private final ChatRepository chatRepository;
    private final ConnectorRegistry connectorRegistry;
    private final RealtimeEventService realtimeEventService;
    private final FileService fileService;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public MessageService(
            MessageRepository messageRepository,
            AttachmentRepository attachmentRepository,
            ChatRepository chatRepository,
            ConnectorRegistry connectorRegistry,
            RealtimeEventService realtimeEventService,
            FileService fileService,
            TransactionTemplate transactionTemplate
    ) {
        this.messageRepository = messageRepository;
        this.attachmentRepository = attachmentRepository;
        this.chatRepository = chatRepository;
        this.connectorRegistry = connectorRegistry;
        this.realtimeEventService = realtimeEventService;
        this.fileService = fileService;
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional(readOnly = true)
    public List<MessageDto> getChatMessages(Long userId, Long chatId, int limit) {
        return getChatMessages(userId, chatId, null, limit);
    }

    @Transactional(readOnly = true)
    public List<MessageDto> getChatMessages(Long userId, Long chatId, Instant before, int limit) {
        getOwnedChat(userId, chatId);
        int safeLimit = Math.clamp(limit, 1, 100);
        List<Message> messages = before != null
                ? messageRepository.findRecentByChatIdBefore(chatId, before, PageRequest.of(0, safeLimit))
                : messageRepository.findRecentByChatId(chatId, PageRequest.of(0, safeLimit));
        return toMessageDtos(messages);
    }

    /**
     * Отправка сообщения: сетевой вызов к внешнему API выполняется вне транзакции БД,
     * чтобы не удерживать соединение из пула HikariCP на время сетевого ожидания.
     */
    public MessageDto sendMessage(Long userId, Long chatId, SendMessageRequest request) {
        OutboundTarget target = transactionTemplate.execute(status -> {
            Chat chat = getOwnedChat(userId, chatId);
            ConnectedAccount account = Hibernate.unproxy(chat.getConnectedAccount(), ConnectedAccount.class);
            Hibernate.initialize(account.getUser());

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
                replyPreview = truncatePreview(parent.getBody());
                if (replyPreview == null) {
                    replyPreview = "Исходное сообщение недоступно";
                }
            }

            return new OutboundTarget(
                    JpaActiveAccountProvider.toContext(account),
                    account.getProvider(),
                    chat.getExternalChatId(),
                    replyToExtId,
                    threadRootExtId,
                    replyPreview
            );
        });

        var connector = connectorRegistry.getRequired(target.provider());
        var sender = connectorRegistry.getRequiredMessageSender(target.provider());
        String connectorReplyId = connector.useThreadRootForReply()
                ? target.threadRootExtId()
                : target.replyToExtId();

        String externalId = sender.sendMessage(
                target.accountContext(), target.externalChatId(), request.subject(), request.body(), connectorReplyId
        );

        Instant now = Instant.now();
        PersistedMessage persisted;
        try {
            persisted = transactionTemplate.execute(status -> {
                Chat chat = getOwnedChat(userId, chatId);
                if (externalId != null && !externalId.isBlank()) {
                    var existing = messageRepository.findByChatIdAndExternalMessageId(chatId, externalId);
                    if (existing.isPresent()) {
                        return new PersistedMessage(toMessageDtoWithAttachments(existing.get()), false);
                    }
                }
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
                if (chat.getLastMessageAt() == null || now.isAfter(chat.getLastMessageAt())) {
                    chat.setLastMessageAt(now);
                }
                return new PersistedMessage(MessageDto.from(saved), true);
            });
        } catch (DataIntegrityViolationException e) {
            if (externalId == null || externalId.isBlank()) {
                throw e;
            }
            persisted = transactionTemplate.execute(status -> messageRepository
                    .findByChatIdAndExternalMessageId(chatId, externalId)
                    .map(existing -> new PersistedMessage(toMessageDtoWithAttachments(existing), false))
                    .orElseThrow(() -> e));
        }

        if (persisted.created()) {
            realtimeEventService.notifyNewMessage(userId, persisted.dto());
        }
        return persisted.dto();
    }

    public MessageDto forwardMessage(Long userId, Long messageId, Long targetChatId) {
        ForwardSource source = transactionTemplate.execute(status -> {
            Message original = messageRepository.findById(messageId)
                    .filter(m -> m.getChat().getConnectedAccount().getUser().getId().equals(userId))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
            String senderName = original.getSenderMember() != null
                    ? original.getSenderMember().getDisplayName()
                    : null;
            return new ForwardSource(
                    original.getChat().getConnectedAccount().getProvider(),
                    senderName,
                    original.getSubject(),
                    original.getBody()
            );
        });

        String header = (source.senderName() != null && !source.senderName().isBlank())
                ? "[Переслано из " + source.provider() + " от " + source.senderName() + "]\n"
                : "[Переслано из " + source.provider() + "]\n";
        String forwardedBody = header + (source.body() != null ? source.body() : "");

        return sendMessage(userId, targetChatId, new SendMessageRequest(forwardedBody, source.subject(), null));
    }

    public void dispatchAttachment(FileService.UploadedAttachment uploaded) {
        connectorRegistry.getRequiredMessageSender(uploaded.account().getProvider()).sendAttachment(
                JpaActiveAccountProvider.toContext(uploaded.account()),
                uploaded.externalChatId(),
                uploaded.storedPath(),
                uploaded.originalName(),
                null
        );
    }

    @Transactional(readOnly = true)
    public List<MessageDto> search(Long userId, String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        List<Message> messages = messageRepository.searchByUserId(userId, query.trim(), PageRequest.of(0, 50));
        return toMessageDtos(messages);
    }

    private List<MessageDto> toMessageDtos(List<Message> messages) {
        if (messages.isEmpty()) {
            return List.of();
        }
        List<Long> ids = messages.stream().map(Message::getId).toList();
        Map<Long, List<AttachmentDto>> attachmentsByMessageId = attachmentRepository.findAllByMessageIdIn(ids)
                .stream()
                .collect(Collectors.groupingBy(
                        a -> a.getMessage().getId(),
                        Collectors.mapping(AttachmentDto::from, Collectors.toList())
                ));
        return messages.stream()
                .map(m -> MessageDto.from(m, attachmentsByMessageId.getOrDefault(m.getId(), List.of())))
                .toList();
    }

    public MessageDto editMessage(Long userId, Long messageId, String newBody) {
        LifecycleTarget target = transactionTemplate.execute(status -> {
            Message msg = messageRepository.findOwnedById(messageId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
            if (msg.getDeletedAt() != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot edit deleted message");
            }
            if (msg.getDirection() != MessageDirection.OUTGOING) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only outgoing messages can be edited");
            }
            if (msg.getExternalMessageId() == null || msg.getExternalMessageId().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message has no external ID");
            }
            ConnectedAccount account = Hibernate.unproxy(msg.getChat().getConnectedAccount(), ConnectedAccount.class);
            Hibernate.initialize(account.getUser());
            return new LifecycleTarget(
                    JpaActiveAccountProvider.toContext(account),
                    account.getProvider(),
                    msg.getChat().getExternalChatId(),
                    msg.getExternalMessageId()
            );
        });

        var editor = connectorRegistry.getRequiredMessageEditor(target.provider());
        editor.editMessage(target.accountContext(), target.externalChatId(), target.externalMessageId(), newBody);

        Instant now = Instant.now();
        MessageDto updated = transactionTemplate.execute(status -> {
            Message msg = messageRepository.findOwnedById(messageId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
            msg.setBody(newBody);
            msg.setEditedAt(now);
            Message saved = messageRepository.save(msg);
            return toMessageDtoWithAttachments(saved);
        });
        realtimeEventService.notifyNewMessage(userId, updated);
        return updated;
    }

    public MessageDto deleteMessage(Long userId, Long messageId, boolean forEveryone) {
        LifecycleTarget target = transactionTemplate.execute(status -> {
            Message msg = messageRepository.findOwnedById(messageId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
            if (msg.getDeletedAt() != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message already deleted");
            }
            ConnectedAccount account = Hibernate.unproxy(msg.getChat().getConnectedAccount(), ConnectedAccount.class);
            Hibernate.initialize(account.getUser());
            return new LifecycleTarget(
                    JpaActiveAccountProvider.toContext(account),
                    account.getProvider(),
                    msg.getChat().getExternalChatId(),
                    msg.getExternalMessageId()
            );
        });

        if (target.externalMessageId() != null && !target.externalMessageId().isBlank()) {
            var deleter = connectorRegistry.getRequiredMessageDeleter(target.provider());
            boolean effectiveForEveryone = forEveryone && deleter.supportsRevokeForEveryone();
            deleter.deleteMessage(
                    target.accountContext(),
                    target.externalChatId(),
                    target.externalMessageId(),
                    effectiveForEveryone
            );
        }

        Instant now = Instant.now();
        DeletedResult result = transactionTemplate.execute(status -> {
            Message msg = messageRepository.findOwnedById(messageId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
            List<String> storagePaths = attachmentRepository.findAllByMessageIdIn(List.of(messageId))
                    .stream()
                    .map(Attachment::getStoragePath)
                    .toList();
            if (!storagePaths.isEmpty()) {
                attachmentRepository.deleteAllByMessageIdIn(List.of(messageId));
            }
            msg.setBody(null);
            msg.setSubject(null);
            msg.setDeletedAt(now);
            Message saved = messageRepository.save(msg);
            return new DeletedResult(MessageDto.from(saved), storagePaths);
        });

        if (result != null) {
            if (!result.storagePaths().isEmpty()) {
                fileService.deleteFilesQuietly(result.storagePaths());
            }
            realtimeEventService.notifyNewMessage(userId, result.dto());
            return result.dto();
        }
        return null;
    }

    private MessageDto toMessageDtoWithAttachments(Message message) {
        List<AttachmentDto> attachments = attachmentRepository.findAllByMessageIdIn(List.of(message.getId()))
                .stream()
                .map(AttachmentDto::from)
                .toList();
        return MessageDto.from(message, attachments);
    }

    private Chat getOwnedChat(Long userId, Long chatId) {
        return chatRepository.findByIdAndConnectedAccountUserId(chatId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat not found"));
    }

    public static String truncatePreview(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String stripped = text
                .replaceAll("(?is)<(style|script)[^>]*>.*?</\\1>", " ")
                .replaceAll("<[^>]+>", " ");
        String singleLine = stripped.replaceAll("\\s+", " ").trim();
        if (singleLine.isEmpty()) {
            return null;
        }
        return singleLine.length() > 120 ? singleLine.substring(0, 117) + "..." : singleLine;
    }

    private record PersistedMessage(MessageDto dto, boolean created) {
    }

    private record OutboundTarget(
            ConnectorAccountContext accountContext,
            ProviderType provider,
            String externalChatId,
            String replyToExtId,
            String threadRootExtId,
            String replyPreview
    ) {
    }

    private record ForwardSource(ProviderType provider, String senderName, String subject, String body) {
    }

    private record LifecycleTarget(
            ConnectorAccountContext accountContext,
            ProviderType provider,
            String externalChatId,
            String externalMessageId
    ) {
    }

    private record DeletedResult(MessageDto dto, List<String> storagePaths) {
    }
}
