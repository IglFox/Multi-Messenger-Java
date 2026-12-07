package ru.net.messenger.service;

import org.hibernate.Hibernate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.IncomingMessageEvent;
import ru.net.messenger.connector.MessengerConnector.ExternalMessage;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ChatMember;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.AttachmentDto;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.dto.SendMessageRequest;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.ChatMemberRepository;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.repo.MessageRepository;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class MessageService {

    private static final Logger log = LoggerFactory.getLogger(MessageService.class);

    private final MessageRepository messageRepository;
    private final AttachmentRepository attachmentRepository;
    private final ChatRepository chatRepository;
    private final ChatMemberRepository chatMemberRepository;
    private final ConnectedAccountRepository accountRepository;
    private final FileService fileService;
    private final ConnectorRegistry connectorRegistry;
    private final RealtimeEventService realtimeEventService;
    private final TransactionTemplate transactionTemplate;

    public MessageService(
            MessageRepository messageRepository,
            AttachmentRepository attachmentRepository,
            ChatRepository chatRepository,
            ChatMemberRepository chatMemberRepository,
            ConnectedAccountRepository accountRepository,
            FileService fileService,
            ConnectorRegistry connectorRegistry,
            RealtimeEventService realtimeEventService,
            TransactionTemplate transactionTemplate
    ) {
        this.messageRepository = messageRepository;
        this.attachmentRepository = attachmentRepository;
        this.chatRepository = chatRepository;
        this.chatMemberRepository = chatMemberRepository;
        this.accountRepository = accountRepository;
        this.fileService = fileService;
        this.connectorRegistry = connectorRegistry;
        this.realtimeEventService = realtimeEventService;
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
            // Гонка с WS-эхом: сообщение с этим externalId уже сохранено фоновым потоком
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

    private MessageDto toMessageDtoWithAttachments(Message message) {
        List<AttachmentDto> attachments = attachmentRepository.findAllByMessageIdIn(List.of(message.getId()))
                .stream()
                .map(AttachmentDto::from)
                .toList();
        return MessageDto.from(message, attachments);
    }

    /**
     * Единый приёмник входящих push-сообщений от коннекторов (TDLib, Mattermost WS).
     * Транзакция БД короткая; дисковый I/O (FileService) и push в STOMP выполняются вне/после транзакции.
     */
    @Async("incomingEventExecutor")
    @EventListener
    public void onIncomingMessage(IncomingMessageEvent event) {
        if (event == null || event.message() == null) {
            return;
        }
        try {
            ChatInfo chatInfo = ensureChat(
                    event.accountId(),
                    event.externalChatId(),
                    event.chatTitle(),
                    event.chatType()
            );
            if (chatInfo == null) {
                return;
            }

            ExternalMessage ext = event.message();
            String memberExtId = (ext.senderExternalId() != null && !ext.senderExternalId().isBlank())
                    ? ext.senderExternalId()
                    : event.externalChatId();
            String memberName = (ext.senderName() != null && !ext.senderName().isBlank())
                    ? ext.senderName()
                    : event.chatTitle();
            ChatMember senderMember = ensureMember(chatInfo.chatId(), memberExtId, memberName, event.chatTitle(), ext.senderAvatarPath());

            PersistedMessage persisted = null;
            try {
                persisted = transactionTemplate.execute(status -> {
                    Chat chat = chatRepository.findById(chatInfo.chatId()).orElse(null);
                    if (chat == null) {
                        return null;
                    }
                    if (ext.externalMessageId() != null
                            && messageRepository.findByChatIdAndExternalMessageId(chat.getId(), ext.externalMessageId()).isPresent()) {
                        return null;
                    }

                    String resolvedPreview = ext.replyPreview();
                    if (resolvedPreview == null && ext.replyToExternalId() != null) {
                        resolvedPreview = messageRepository.findByChatIdAndExternalMessageId(chat.getId(), ext.replyToExternalId())
                                .map(m -> truncatePreview(m.getBody()))
                                .orElse("Исходное сообщение недоступно");
                    }

                    Instant timestamp = ext.sentAt() != null ? ext.sentAt() : Instant.now();
                    Message msg = new Message(
                            chat,
                            senderMember,
                            ext.externalMessageId(),
                            ext.subject(),
                            ext.body(),
                            ext.direction(),
                            timestamp
                    );
                    msg.setReplyToExternalId(ext.replyToExternalId());
                    msg.setThreadRootExternalId(ext.threadRootExternalId());
                    msg.setReplyPreview(resolvedPreview);

                    Message saved = messageRepository.save(msg);
                    if (chat.getType() == ChatType.PRIVATE && ext.direction() == MessageDirection.INCOMING) {
                        if (ext.senderAvatarPath() != null && !ext.senderAvatarPath().isBlank()) {
                            chat.setAvatarPath(ext.senderAvatarPath());
                        }
                        if (ext.senderName() != null && !ext.senderName().isBlank()
                                && !ext.senderName().startsWith("Telegram #")) {
                            chat.setTitle(ext.senderName());
                        }
                    }
                    if (chat.getLastMessageAt() == null || timestamp.isAfter(chat.getLastMessageAt())) {
                        chat.setLastMessageAt(timestamp);
                    }
                    return new PersistedMessage(MessageDto.from(saved), true);
                });
            } catch (DataIntegrityViolationException ignored) {
                return;
            }

            if (persisted == null) {
                return;
            }

            MessageDto finalDto = persisted.dto();
            if (event.attachmentPath() != null) {
                try {
                    AttachmentDto attDto = fileService.storeLocalAttachment(
                            finalDto.id(),
                            event.attachmentPath(),
                            event.attachmentFileName(),
                            event.attachmentMimeType()
                    );
                    if (attDto != null) {
                        finalDto = new MessageDto(
                                finalDto.id(),
                                finalDto.chatId(),
                                finalDto.externalMessageId(),
                                finalDto.provider(),
                                finalDto.senderName(),
                                finalDto.senderAvatarUrl(),
                                finalDto.subject(),
                                finalDto.body(),
                                finalDto.direction(),
                                finalDto.sentAt(),
                                finalDto.replyToExternalId(),
                                finalDto.threadRootExternalId(),
                                finalDto.replyPreview(),
                                List.of(attDto)
                        );
                    }
                } catch (Exception attEx) {
                    log.warn("Failed to store incoming attachment for message {}: {}", finalDto.id(), attEx.getMessage());
                }
            }

            realtimeEventService.notifyNewMessage(chatInfo.userId(), finalDto);
        } catch (Exception e) {
            log.warn("Failed to process incoming message event for chat {}: {}", event.externalChatId(), e.getMessage());
        }
    }

    /**
     * Сохраняет пакет синхронизированных/докачанных сообщений из коннектора в БД с дедупликацией.
     */
    public void saveSyncedMessages(Chat savedChat, List<ExternalMessage> rawMessages) {
        if (savedChat == null || rawMessages == null || rawMessages.isEmpty()) {
            return;
        }
        List<ExternalMessage> sortedMessages = rawMessages.stream()
                .sorted(Comparator.comparing(ExternalMessage::sentAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        for (ExternalMessage extMsg : sortedMessages) {
            ChatMember senderMember = null;
            if (extMsg.senderExternalId() != null || extMsg.senderName() != null) {
                String extUserId = extMsg.senderExternalId() != null ? extMsg.senderExternalId() : extMsg.senderName();
                senderMember = ensureMember(savedChat.getId(), extUserId, extMsg.senderName(), null, extMsg.senderAvatarPath());
            }
            ChatMember finalSender = senderMember;
            try {
                transactionTemplate.executeWithoutResult(status -> {
                    if (extMsg.externalMessageId() != null
                            && messageRepository.findByChatIdAndExternalMessageId(savedChat.getId(), extMsg.externalMessageId()).isPresent()) {
                        return;
                    }
                    Instant timestamp = extMsg.sentAt() != null ? extMsg.sentAt() : Instant.now();
                    Message msg = new Message(
                            savedChat,
                            finalSender,
                            extMsg.externalMessageId(),
                            extMsg.subject(),
                            extMsg.body(),
                            extMsg.direction(),
                            timestamp
                    );
                    String preview = extMsg.replyPreview();
                    if (preview == null && extMsg.replyToExternalId() != null) {
                        preview = messageRepository.findByChatIdAndExternalMessageId(savedChat.getId(), extMsg.replyToExternalId())
                                .map(m -> truncatePreview(m.getBody()))
                                .orElse("Исходное сообщение недоступно");
                    }
                    msg.setReplyToExternalId(extMsg.replyToExternalId());
                    msg.setThreadRootExternalId(extMsg.threadRootExternalId());
                    msg.setReplyPreview(preview);
                    messageRepository.save(msg);
                    chatRepository.findById(savedChat.getId()).ifPresent(c -> {
                        if (c.getLastMessageAt() == null || timestamp.isAfter(c.getLastMessageAt())) {
                            c.setLastMessageAt(timestamp);
                        }
                    });
                });
            } catch (DataIntegrityViolationException ignored) {
                // Сообщение уже записано параллельным потоком
            }
        }
    }

    private Chat getOwnedChat(Long userId, Long chatId) {
        return chatRepository.findByIdAndConnectedAccountUserId(chatId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat not found"));
    }

    private ChatInfo ensureChat(Long accountId, String externalChatId, String fallbackTitle, ChatType fallbackType) {
        try {
            return transactionTemplate.execute(status -> {
                ConnectedAccount account = accountRepository.findById(accountId).orElse(null);
                if (account == null) {
                    return null;
                }
                Chat chat = chatRepository.findByConnectedAccountIdAndExternalChatId(accountId, externalChatId)
                        .orElseGet(() -> chatRepository.save(new Chat(account, externalChatId, fallbackType, fallbackTitle)));
                if (fallbackTitle != null && !fallbackTitle.isBlank() && !fallbackTitle.startsWith("Telegram #")) {
                    String currentTitle = chat.getTitle();
                    if (currentTitle == null || currentTitle.isBlank() || currentTitle.startsWith("Telegram #")) {
                        chat.setTitle(fallbackTitle);
                        chat.setType(fallbackType);
                        chatRepository.save(chat);
                    }
                }
                return new ChatInfo(chat.getId(), account.getUser().getId());
            });
        } catch (DataIntegrityViolationException e) {
            return transactionTemplate.execute(status -> {
                ConnectedAccount account = accountRepository.findById(accountId).orElse(null);
                if (account == null) {
                    return null;
                }
                return chatRepository.findByConnectedAccountIdAndExternalChatId(accountId, externalChatId)
                        .map(c -> new ChatInfo(c.getId(), account.getUser().getId()))
                        .orElse(null);
            });
        }
    }

    private ChatMember ensureMember(
            Long chatId,
            String externalUserId,
            String displayName,
            String fallbackChatTitle,
            String avatarPath
    ) {
        String raw = (displayName != null && !displayName.isBlank()) ? displayName : externalUserId;
        String safeName = raw.length() > 150 ? raw.substring(0, 150) : raw;
        try {
            return transactionTemplate.execute(status -> {
                ChatMember existing = chatMemberRepository.findByChatIdAndExternalUserId(chatId, externalUserId).orElse(null);
                if (existing != null) {
                    boolean changed = false;
                    String current = existing.getDisplayName();
                    boolean isPlaceholder = current == null || current.isBlank()
                            || current.equals(externalUserId)
                            || current.startsWith("Telegram #")
                            || (fallbackChatTitle != null && current.equals(fallbackChatTitle));
                    boolean hasRealName = !safeName.equals(externalUserId)
                            && !safeName.startsWith("Telegram #")
                            && (fallbackChatTitle == null || !safeName.equals(fallbackChatTitle));
                    if (hasRealName && (isPlaceholder || !safeName.equals(current))) {
                        existing.setDisplayName(safeName);
                        changed = true;
                    }
                    if (avatarPath != null && !avatarPath.isBlank() && !avatarPath.equals(existing.getAvatarPath())) {
                        existing.setAvatarPath(avatarPath);
                        changed = true;
                    }
                    return changed ? chatMemberRepository.save(existing) : existing;
                }
                Chat chat = chatRepository.getReferenceById(chatId);
                ChatMember member = new ChatMember(chat, externalUserId, safeName, null);
                if (avatarPath != null && !avatarPath.isBlank()) {
                    member.setAvatarPath(avatarPath);
                }
                return chatMemberRepository.save(member);
            });
        } catch (DataIntegrityViolationException e) {
            return transactionTemplate.execute(status ->
                    chatMemberRepository.findByChatIdAndExternalUserId(chatId, externalUserId).orElse(null)
            );
        }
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

    private record ChatInfo(Long chatId, Long userId) {
    }

    private record PersistedMessage(MessageDto dto, boolean created) {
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

    private record ForwardSource(ProviderType provider, String senderName, String subject, String body) {
    }
}
