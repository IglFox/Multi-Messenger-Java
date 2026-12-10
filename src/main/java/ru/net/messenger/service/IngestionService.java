package ru.net.messenger.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalAttachmentDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.IngestionSource;
import ru.net.messenger.domain.Attachment;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ChatMember;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.PresenceMode;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.AttachmentDto;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.ChatMemberRepository;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.repo.MessageRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Единый пайплайн записи (ingestion) данных от коннекторов в PostgreSQL и рассылки STOMP-уведомлений.
 */
@Service
public class IngestionService {

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);

    private final MessageRepository messageRepository;
    private final AttachmentRepository attachmentRepository;
    private final ChatRepository chatRepository;
    private final ChatMemberRepository chatMemberRepository;
    private final ConnectedAccountRepository accountRepository;
    private final FileService fileService;
    private final RealtimeEventService realtimeEventService;
    private final ConnectorRegistry connectorRegistry;
    private final TransactionTemplate transactionTemplate;

    public IngestionService(
            MessageRepository messageRepository,
            AttachmentRepository attachmentRepository,
            ChatRepository chatRepository,
            ChatMemberRepository chatMemberRepository,
            ConnectedAccountRepository accountRepository,
            FileService fileService,
            RealtimeEventService realtimeEventService,
            ConnectorRegistry connectorRegistry,
            TransactionTemplate transactionTemplate
    ) {
        this.messageRepository = messageRepository;
        this.attachmentRepository = attachmentRepository;
        this.chatRepository = chatRepository;
        this.chatMemberRepository = chatMemberRepository;
        this.accountRepository = accountRepository;
        this.fileService = fileService;
        this.realtimeEventService = realtimeEventService;
        this.connectorRegistry = connectorRegistry;
        this.transactionTemplate = transactionTemplate;
    }

    @EventListener
    public void onConnectorEvent(ConnectorEvent event) {
        switch (event) {
            case ConnectorEvent.MessageUpsertedEvent msg -> ingestMessage(msg);
            case ConnectorEvent.MessageEditedEvent edited -> onMessageEdited(edited);
            case ConnectorEvent.MessageDeletedEvent deleted -> onMessageDeleted(deleted);
            case ConnectorEvent.ChatReadStateUpdatedEvent readState -> onChatReadStateUpdated(readState);
            case ConnectorEvent.ChatUpsertedEvent chat -> ingestChat(chat);
            case ConnectorEvent.PresenceUpdatedEvent presence -> onPresenceUpdated(presence);
            case ConnectorEvent.AccountStatusChangedEvent status -> onAccountStatusChanged(status);
            case ConnectorEvent.AccountRateLimitedEvent rateLimit -> onAccountRateLimited(rateLimit);
            case ConnectorEvent.SelfPresenceChangedEvent selfPresence -> onSelfPresenceChanged(selfPresence);
        }
    }

    public void ingestChat(ConnectorEvent.ChatUpsertedEvent event) {
        if (event == null || event.chat() == null) {
            return;
        }
        ExternalChatDto ext = event.chat();
        transactionTemplate.executeWithoutResult(tx -> {
            if (ext.type() != null && ext.title() != null && !ext.title().isBlank()) {
                if (!accountRepository.existsById(event.accountId())) {
                    return;
                }
                chatRepository.upsertChat(
                        event.accountId(),
                        ext.externalChatId(),
                        ext.type().name(),
                        ext.title(),
                        ext.avatarPath() != null && !ext.avatarPath().isBlank() ? ext.avatarPath() : null,
                        ext.presenceStatus() != null ? ext.presenceStatus().name() : null,
                        ext.lastSeenAt(),
                        ext.lastMessageAt()
                );
                return;
            }
            Chat existing = chatRepository
                    .findByConnectedAccountIdAndExternalChatId(event.accountId(), ext.externalChatId())
                    .orElse(null);
            if (existing == null) {
                return;
            }
            if (ext.type() != null) {
                existing.setType(ext.type());
            }
            if (ext.title() != null && !ext.title().isBlank()) {
                existing.setTitle(ext.title());
            }
            if (ext.avatarPath() != null && !ext.avatarPath().isBlank()) {
                existing.setAvatarPath(ext.avatarPath());
            }
            if (ext.presenceStatus() != null) {
                existing.setPresenceStatus(ext.presenceStatus());
            }
            if (ext.lastSeenAt() != null) {
                existing.setLastSeenAt(ext.lastSeenAt());
            }
            if (ext.lastMessageAt() != null
                    && (existing.getLastMessageAt() == null || ext.lastMessageAt().isAfter(existing.getLastMessageAt()))) {
                existing.setLastMessageAt(ext.lastMessageAt());
            }
            chatRepository.save(existing);
        });
    }

    public void ingestMessage(ConnectorEvent.MessageUpsertedEvent event) {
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

            ExternalMessageDto ext = event.message();
            String memberExtId = (ext.senderExternalId() != null && !ext.senderExternalId().isBlank())
                    ? ext.senderExternalId()
                    : event.externalChatId();
            String memberName = (ext.senderName() != null && !ext.senderName().isBlank())
                    ? ext.senderName()
                    : event.chatTitle();
            ChatMember senderMember = ensureMember(
                    chatInfo.chatId(), chatInfo.provider(), memberExtId, memberName, event.chatTitle(), ext.senderAvatarPath());

            PersistedMessage persisted;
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
                                .map(m -> MessageService.truncatePreview(m.getBody()))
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
                                && !isPlaceholderTitle(chatInfo.provider(), ext.senderName())) {
                            chat.setTitle(ext.senderName());
                        }
                    }
                    if (chat.getLastMessageAt() == null || timestamp.isAfter(chat.getLastMessageAt())) {
                        chat.setLastMessageAt(timestamp);
                    }
                    Integer updatedUnreadCount = null;
                    if (event.source() == IngestionSource.REALTIME && ext.direction() == MessageDirection.INCOMING) {
                        chatRepository.saveAndFlush(chat);
                        updatedUnreadCount = chatRepository.incrementUnreadCount(chat.getId());
                        if (updatedUnreadCount == null) {
                            updatedUnreadCount = chat.getUnreadCount() + 1;
                        }
                    }
                    return new PersistedMessage(MessageDto.from(saved, chatInfo.provider()), true, updatedUnreadCount);
                });
            } catch (DataIntegrityViolationException ignored) {
                return;
            }

            if (persisted == null) {
                return;
            }

            MessageDto finalDto = persisted.dto();
            if (event.attachmentTempPath() != null) {
                try {
                    AttachmentDto attDto = fileService.storeLocalAttachment(
                            finalDto.id(),
                            event.attachmentTempPath(),
                            event.attachmentFileName(),
                            event.attachmentMimeType()
                    );
                    if (attDto != null) {
                        finalDto = withAttachments(finalDto, List.of(attDto));
                    }
                } catch (Exception attEx) {
                    log.warn("Failed to store incoming attachment for message {}: {}", finalDto.id(), attEx.getMessage());
                }
            }

            if (event.source() == IngestionSource.REALTIME) {
                realtimeEventService.notifyNewMessage(chatInfo.userId(), finalDto);
                if (persisted.unreadCount() != null) {
                    realtimeEventService.notifyChatReadState(
                            chatInfo.userId(),
                            chatInfo.chatId(),
                            null,
                            null,
                            persisted.unreadCount()
                    );
                }
            }
        } catch (Exception e) {
            log.warn("Failed to process incoming message event for chat {}: {}", event.externalChatId(), e.getMessage());
        }
    }

    /**
     * Пакетная запись батча истории в одной короткой транзакции без отправки STOMP-сообщений.
     */
    public List<MessageDto> ingestHistoryBatch(Long accountId, Long chatId, List<ExternalMessageDto> rawMessages) {
        if (chatId == null || rawMessages == null || rawMessages.isEmpty()) {
            return List.of();
        }
        List<ExternalMessageDto> sortedMessages = rawMessages.stream()
                .sorted(Comparator.comparing(ExternalMessageDto::sentAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        try {
            List<SavedHistoryItem> persistedItems = transactionTemplate.execute(status -> {
                Chat chat = chatRepository.findById(chatId).orElse(null);
                if (chat == null) {
                    return List.of();
                }
                ProviderType provider = chat.getConnectedAccount() != null ? chat.getConnectedAccount().getProvider() : null;
                Map<String, ChatMember> memberCache = new HashMap<>();
                List<SavedHistoryItem> savedItems = new ArrayList<>();
                Instant maxTimestamp = chat.getLastMessageAt();

                List<String> lookupExtIds = sortedMessages.stream()
                        .flatMap(m -> java.util.stream.Stream.of(m.externalMessageId(), m.replyToExternalId()))
                        .filter(id -> id != null && !id.isBlank())
                        .distinct()
                        .toList();
                Map<String, Message> existingByExternalId = new HashMap<>();
                if (!lookupExtIds.isEmpty()) {
                    for (Message existing : messageRepository.findAllByChatIdAndExternalMessageIdIn(chatId, lookupExtIds)) {
                        if (existing.getExternalMessageId() != null) {
                            existingByExternalId.put(existing.getExternalMessageId(), existing);
                        }
                    }
                }

                for (ExternalMessageDto extMsg : sortedMessages) {
                    if (extMsg.externalMessageId() != null
                            && existingByExternalId.containsKey(extMsg.externalMessageId())) {
                        continue;
                    }
                    ChatMember senderMember = null;
                    if (extMsg.senderExternalId() != null || extMsg.senderName() != null) {
                        String extUserId = extMsg.senderExternalId() != null
                                ? extMsg.senderExternalId()
                                : extMsg.senderName();
                        senderMember = memberCache.get(extUserId);
                        if (senderMember == null) {
                            senderMember = ensureMemberInTx(
                                    chat, provider, extUserId, extMsg.senderName(), null, extMsg.senderAvatarPath());
                            if (senderMember != null) {
                                memberCache.put(extUserId, senderMember);
                            }
                        }
                    }

                    Instant timestamp = extMsg.sentAt() != null ? extMsg.sentAt() : Instant.now();
                    String preview = extMsg.replyPreview();
                    if (preview == null && extMsg.replyToExternalId() != null) {
                        Message replyTarget = existingByExternalId.get(extMsg.replyToExternalId());
                        preview = replyTarget != null
                                ? MessageService.truncatePreview(replyTarget.getBody())
                                : "Исходное сообщение недоступно";
                    }

                    Message msg = new Message(
                            chat,
                            senderMember,
                            extMsg.externalMessageId(),
                            extMsg.subject(),
                            extMsg.body(),
                            extMsg.direction(),
                            timestamp
                    );
                    msg.setReplyToExternalId(extMsg.replyToExternalId());
                    msg.setThreadRootExternalId(extMsg.threadRootExternalId());
                    msg.setReplyPreview(preview);

                    Message saved = messageRepository.save(msg);
                    if (saved.getExternalMessageId() != null) {
                        existingByExternalId.put(saved.getExternalMessageId(), saved);
                    }
                    if (maxTimestamp == null || timestamp.isAfter(maxTimestamp)) {
                        maxTimestamp = timestamp;
                    }
                    savedItems.add(new SavedHistoryItem(MessageDto.from(saved, provider), extMsg.attachments()));
                }

                if (maxTimestamp != null && !maxTimestamp.equals(chat.getLastMessageAt())) {
                    chat.setLastMessageAt(maxTimestamp);
                }
                return savedItems;
            });
            if (persistedItems == null || persistedItems.isEmpty()) {
                return List.of();
            }
            List<MessageDto> result = new ArrayList<>(persistedItems.size());
            for (SavedHistoryItem item : persistedItems) {
                result.add(storeHistoryAttachments(item.dto(), item.attachments()));
            }
            return result;
        } catch (DataIntegrityViolationException e) {
            log.debug("Concurrent duplicate during ingestHistoryBatch for chat {}, falling back to per-message upsert", chatId);
            return ingestHistoryPerMessageFallback(chatId, sortedMessages);
        }
    }

    private List<MessageDto> ingestHistoryPerMessageFallback(Long chatId, List<ExternalMessageDto> sortedMessages) {
        List<MessageDto> savedDtos = new ArrayList<>();
        for (ExternalMessageDto extMsg : sortedMessages) {
            try {
                MessageDto dto = transactionTemplate.execute(status -> {
                    Chat chat = chatRepository.findById(chatId).orElse(null);
                    if (chat == null) {
                        return null;
                    }
                    if (extMsg.externalMessageId() != null
                            && messageRepository.findByChatIdAndExternalMessageId(chatId, extMsg.externalMessageId()).isPresent()) {
                        return null;
                    }
                    ProviderType provider = chat.getConnectedAccount() != null ? chat.getConnectedAccount().getProvider() : null;
                    ChatMember senderMember = null;
                    if (extMsg.senderExternalId() != null || extMsg.senderName() != null) {
                        String extUserId = extMsg.senderExternalId() != null ? extMsg.senderExternalId() : extMsg.senderName();
                        senderMember = ensureMember(chatId, provider, extUserId, extMsg.senderName(), null, extMsg.senderAvatarPath());
                    }
                    Instant timestamp = extMsg.sentAt() != null ? extMsg.sentAt() : Instant.now();
                    String preview = extMsg.replyPreview();
                    if (preview == null && extMsg.replyToExternalId() != null) {
                        preview = messageRepository.findByChatIdAndExternalMessageId(chatId, extMsg.replyToExternalId())
                                .map(m -> MessageService.truncatePreview(m.getBody()))
                                .orElse("Исходное сообщение недоступно");
                    }
                    Message msg = new Message(
                            chat, senderMember, extMsg.externalMessageId(),
                            extMsg.subject(), extMsg.body(), extMsg.direction(), timestamp
                    );
                    msg.setReplyToExternalId(extMsg.replyToExternalId());
                    msg.setThreadRootExternalId(extMsg.threadRootExternalId());
                    msg.setReplyPreview(preview);
                    Message saved = messageRepository.save(msg);
                    if (chat.getLastMessageAt() == null || timestamp.isAfter(chat.getLastMessageAt())) {
                        chat.setLastMessageAt(timestamp);
                    }
                    return MessageDto.from(saved, provider);
                });
                if (dto != null) {
                    savedDtos.add(storeHistoryAttachments(dto, extMsg.attachments()));
                }
            } catch (DataIntegrityViolationException ignored) {
                // Сообщение уже вставлено параллельным потоком
            }
        }
        return savedDtos;
    }

    private MessageDto storeHistoryAttachments(MessageDto dto, List<ExternalAttachmentDto> attachments) {
        if (dto == null || attachments == null || attachments.isEmpty()) {
            return dto;
        }
        List<AttachmentDto> stored = new ArrayList<>();
        for (ExternalAttachmentDto att : attachments) {
            if (att == null || att.tempFilePath() == null) {
                continue;
            }
            try {
                AttachmentDto attDto = fileService.storeLocalAttachment(
                        dto.id(),
                        att.tempFilePath(),
                        att.fileName(),
                        att.mimeType()
                );
                if (attDto != null) {
                    stored.add(attDto);
                }
            } catch (Exception attEx) {
                log.warn("Failed to store history attachment for message {}: {}", dto.id(), attEx.getMessage());
            }
        }
        return stored.isEmpty() ? dto : withAttachments(dto, stored);
    }

    private static MessageDto withAttachments(MessageDto dto, List<AttachmentDto> attachments) {
        return new MessageDto(
                dto.id(),
                dto.chatId(),
                dto.externalMessageId(),
                dto.provider(),
                dto.senderName(),
                dto.senderAvatarUrl(),
                dto.subject(),
                dto.body(),
                dto.direction(),
                dto.sentAt(),
                dto.replyToExternalId(),
                dto.threadRootExternalId(),
                dto.replyPreview(),
                attachments,
                dto.editedAt(),
                dto.deletedAt()
        );
    }

    private record SavedHistoryItem(MessageDto dto, List<ExternalAttachmentDto> attachments) {
    }

    public void onAccountRateLimited(ConnectorEvent.AccountRateLimitedEvent event) {
        if (event == null || event.accountId() == null) {
            return;
        }
        AccountNotifyInfo info = transactionTemplate.execute(tx -> {
            accountRepository.updateRateLimit(event.accountId(), event.blockedUntil(), event.reason());
            return accountRepository.findById(event.accountId())
                    .map(acc -> new AccountNotifyInfo(acc.getUser().getId(), acc.getProvider(), acc.getStatus()))
                    .orElse(null);
        });
        if (info != null) {
            realtimeEventService.notifyAccountRateLimited(
                    info.userId(),
                    event.accountId(),
                    event.provider() != null ? event.provider() : info.provider(),
                    info.status(),
                    event.blockedUntil(),
                    event.reason()
            );
        }
    }

    public void onSelfPresenceChanged(ConnectorEvent.SelfPresenceChangedEvent event) {
        if (event == null || event.accountId() == null || event.status() == null) {
            return;
        }
        SelfPresenceNotifyInfo info = transactionTemplate.execute(tx ->
                accountRepository.findById(event.accountId())
                        .map(acc -> {
                            acc.setSelfPresence(event.status());
                            accountRepository.save(acc);
                            return new SelfPresenceNotifyInfo(
                                    acc.getUser().getId(),
                                    acc.getProvider(),
                                    acc.getPresenceMode(),
                                    acc.getSelfPresence()
                            );
                        })
                        .orElse(null)
        );
        if (info != null) {
            realtimeEventService.notifyAccountSelfPresence(
                    info.userId(),
                    event.accountId(),
                    info.provider(),
                    info.presenceMode(),
                    info.selfPresence()
            );
        }
    }

    public void onPresenceUpdated(ConnectorEvent.PresenceUpdatedEvent event) {
        if (event == null || event.externalChatId() == null) {
            return;
        }
        var updated = transactionTemplate.execute(tx ->
                chatRepository.findByConnectedAccountIdAndExternalChatId(event.accountId(), event.externalChatId())
                        .map(chat -> {
                            chat.setPresenceStatus(event.status());
                            if (event.lastSeenAt() != null) {
                                chat.setLastSeenAt(event.lastSeenAt());
                            }
                            chatRepository.save(chat);
                            return new Object[]{chat.getId(), chat.getConnectedAccount().getUser().getId(), chat.getLastSeenAt()};
                        })
                        .orElse(null)
        );
        if (updated != null) {
            realtimeEventService.notifyPresence(
                    (Long) updated[1],
                    (Long) updated[0],
                    event.status(),
                    (Instant) updated[2]
            );
        }
    }

    public void onAccountStatusChanged(ConnectorEvent.AccountStatusChangedEvent event) {
        if (event == null || event.accountId() == null) {
            return;
        }
        AccountNotifyInfo info = transactionTemplate.execute(tx ->
                accountRepository.findById(event.accountId())
                        .map(acc -> {
                            acc.setStatus(event.status());
                            accountRepository.save(acc);
                            return new AccountNotifyInfo(acc.getUser().getId(), acc.getProvider(), acc.getStatus());
                        })
                        .orElse(null)
        );
        if (info != null) {
            realtimeEventService.notifyAccountStatus(
                    info.userId(), event.accountId(), info.provider(), event.status());
        }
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
                if (fallbackTitle != null && !fallbackTitle.isBlank()
                        && !isPlaceholderTitle(account.getProvider(), fallbackTitle)) {
                    String currentTitle = chat.getTitle();
                    if (currentTitle == null || currentTitle.isBlank()
                            || isPlaceholderTitle(account.getProvider(), currentTitle)) {
                        chat.setTitle(fallbackTitle);
                        chat.setType(fallbackType);
                        chatRepository.save(chat);
                    }
                }
                return new ChatInfo(chat.getId(), account.getUser().getId(), account.getProvider());
            });
        } catch (DataIntegrityViolationException e) {
            return transactionTemplate.execute(status -> {
                ConnectedAccount account = accountRepository.findById(accountId).orElse(null);
                if (account == null) {
                    return null;
                }
                return chatRepository.findByConnectedAccountIdAndExternalChatId(accountId, externalChatId)
                        .map(c -> new ChatInfo(c.getId(), account.getUser().getId(), account.getProvider()))
                        .orElse(null);
            });
        }
    }

    private ChatMember ensureMember(
            Long chatId,
            ProviderType provider,
            String externalUserId,
            String displayName,
            String chatTitle,
            String avatarPath
    ) {
        String resolvedName = (displayName != null && !displayName.isBlank())
                ? displayName
                : (chatTitle != null && !chatTitle.isBlank() ? chatTitle : externalUserId);
        try {
            return transactionTemplate.execute(status -> {
                Chat chat = chatRepository.findById(chatId).orElse(null);
                if (chat == null) {
                    return null;
                }
                return ensureMemberInTx(chat, provider, externalUserId, resolvedName, chatTitle, avatarPath);
            });
        } catch (DataIntegrityViolationException e) {
            return transactionTemplate.execute(status ->
                    chatMemberRepository.findByChatIdAndExternalUserId(chatId, externalUserId).orElse(null)
            );
        }
    }

    private ChatMember ensureMemberInTx(
            Chat chat,
            ProviderType provider,
            String externalUserId,
            String displayName,
            String chatTitle,
            String avatarPath
    ) {
        String resolvedName = (displayName != null && !displayName.isBlank())
                ? displayName
                : (chatTitle != null && !chatTitle.isBlank() ? chatTitle : externalUserId);
        ChatMember existing = chatMemberRepository
                .findByChatIdAndExternalUserId(chat.getId(), externalUserId)
                .orElse(null);
        if (existing != null) {
            boolean dirty = false;
            if (resolvedName != null && !resolvedName.isBlank()
                    && !isPlaceholderTitle(provider, resolvedName)
                    && !resolvedName.equals(existing.getDisplayName())) {
                existing.setDisplayName(resolvedName);
                dirty = true;
            }
            if (avatarPath != null && !avatarPath.isBlank() && !avatarPath.equals(existing.getAvatarPath())) {
                existing.setAvatarPath(avatarPath);
                dirty = true;
            }
            return dirty ? chatMemberRepository.save(existing) : existing;
        }
        return chatMemberRepository.save(new ChatMember(chat, externalUserId, resolvedName, avatarPath));
    }

    private boolean isPlaceholderTitle(ProviderType provider, String title) {
        if (provider == null || title == null || title.isBlank()) {
            return false;
        }
        return connectorRegistry.find(provider)
                .map(c -> c.isPlaceholderTitle(title))
                .orElse(false);
    }

    private void onMessageEdited(ConnectorEvent.MessageEditedEvent event) {
        if (event == null || event.externalChatId() == null || event.externalMessageId() == null) {
            return;
        }
        EditedNotifyInfo info = transactionTemplate.execute(status -> {
            Chat chat = chatRepository
                    .findByConnectedAccountIdAndExternalChatId(event.accountId(), event.externalChatId())
                    .orElse(null);
            if (chat == null) {
                return null;
            }
            Message message = messageRepository
                    .findByChatIdAndExternalMessageId(chat.getId(), event.externalMessageId())
                    .orElse(null);
            if (message == null || message.getDeletedAt() != null) {
                return null;
            }
            message.setBody(event.newBody());
            message.setEditedAt(event.editedAt() != null ? event.editedAt() : Instant.now());
            Message saved = messageRepository.save(message);
            List<AttachmentDto> attachments = attachmentRepository.findAllByMessageIdIn(List.of(saved.getId()))
                    .stream()
                    .map(AttachmentDto::from)
                    .toList();
            return new EditedNotifyInfo(chat.getConnectedAccount().getUser().getId(), MessageDto.from(saved, attachments));
        });
        if (info != null) {
            realtimeEventService.notifyNewMessage(info.userId(), info.dto());
        }
    }

    private void onMessageDeleted(ConnectorEvent.MessageDeletedEvent event) {
        if (event == null || event.externalChatId() == null || event.externalMessageIds().isEmpty()) {
            return;
        }
        DeletedNotifyInfo info = transactionTemplate.execute(status -> {
            Chat chat = chatRepository
                    .findByConnectedAccountIdAndExternalChatId(event.accountId(), event.externalChatId())
                    .orElse(null);
            if (chat == null) {
                return null;
            }
            List<Message> messages = messageRepository
                    .findAllByChatIdAndExternalMessageIdIn(chat.getId(), event.externalMessageIds())
                    .stream()
                    .filter(m -> m.getDeletedAt() == null)
                    .toList();
            if (messages.isEmpty()) {
                return null;
            }
            List<Long> msgIds = messages.stream().map(Message::getId).toList();
            List<String> storagePaths = attachmentRepository.findAllByMessageIdIn(msgIds)
                    .stream()
                    .map(Attachment::getStoragePath)
                    .toList();
            if (!storagePaths.isEmpty()) {
                attachmentRepository.deleteAllByMessageIdIn(msgIds);
            }
            Instant now = Instant.now();
            List<MessageDto> dtos = new ArrayList<>(messages.size());
            for (Message msg : messages) {
                msg.setBody(null);
                msg.setSubject(null);
                msg.setDeletedAt(now);
                Message saved = messageRepository.save(msg);
                dtos.add(MessageDto.from(saved));
            }
            return new DeletedNotifyInfo(chat.getConnectedAccount().getUser().getId(), dtos, storagePaths);
        });
        if (info != null) {
            if (!info.storagePaths().isEmpty()) {
                fileService.deleteFilesQuietly(info.storagePaths());
            }
            for (MessageDto dto : info.dtos()) {
                realtimeEventService.notifyNewMessage(info.userId(), dto);
            }
        }
    }

    private void onChatReadStateUpdated(ConnectorEvent.ChatReadStateUpdatedEvent event) {
        if (event == null || event.externalChatId() == null) {
            return;
        }
        ReadStateNotifyInfo info = transactionTemplate.execute(status -> {
            Chat chat = chatRepository
                    .findByConnectedAccountIdAndExternalChatId(event.accountId(), event.externalChatId())
                    .orElse(null);
            if (chat == null) {
                return null;
            }
            boolean dirty = false;
            String outboxToSend = null;
            String inboxToSend = null;
            Integer unreadToSend = null;

            if (event.lastReadOutboxExternalId() != null
                    && !event.lastReadOutboxExternalId().isBlank()
                    && shouldAdvanceWatermark(chat.getLastReadOutboxExternalId(), event.lastReadOutboxExternalId())) {
                chat.setLastReadOutboxExternalId(event.lastReadOutboxExternalId());
                outboxToSend = event.lastReadOutboxExternalId();
                dirty = true;
            }
            if (event.lastReadInboxExternalId() != null
                    && !event.lastReadInboxExternalId().isBlank()
                    && shouldAdvanceWatermark(chat.getLastReadInboxExternalId(), event.lastReadInboxExternalId())) {
                chat.setLastReadInboxExternalId(event.lastReadInboxExternalId());
                inboxToSend = event.lastReadInboxExternalId();
                dirty = true;
            }
            if (event.unreadCount() != null) {
                int normalized = Math.max(0, event.unreadCount());
                if (chat.getUnreadCount() != normalized) {
                    chat.setUnreadCount(normalized);
                    dirty = true;
                }
                unreadToSend = normalized;
            }
            if (!dirty && unreadToSend == null) {
                return null;
            }
            if (dirty) {
                chatRepository.save(chat);
            }
            return new ReadStateNotifyInfo(
                    chat.getConnectedAccount().getUser().getId(),
                    chat.getId(),
                    outboxToSend,
                    inboxToSend,
                    unreadToSend
            );
        });
        if (info != null) {
            realtimeEventService.notifyChatReadState(
                    info.userId(),
                    info.chatId(),
                    info.lastReadOutboxExternalId(),
                    info.lastReadInboxExternalId(),
                    info.unreadCount()
            );
        }
    }

    public static boolean shouldAdvanceWatermark(String current, String incoming) {
        if (current == null || current.isBlank()) {
            return true;
        }
        try {
            long currNum = Long.parseLong(current.trim());
            long incNum = Long.parseLong(incoming.trim());
            return incNum >= currNum;
        } catch (NumberFormatException ignored) {
            return !current.equals(incoming);
        }
    }

    private record ChatInfo(Long chatId, Long userId, ProviderType provider) {
    }

    private record PersistedMessage(MessageDto dto, boolean created, Integer unreadCount) {
    }

    private record EditedNotifyInfo(Long userId, MessageDto dto) {
    }

    private record DeletedNotifyInfo(Long userId, List<MessageDto> dtos, List<String> storagePaths) {
    }

    private record ReadStateNotifyInfo(
            Long userId,
            Long chatId,
            String lastReadOutboxExternalId,
            String lastReadInboxExternalId,
            Integer unreadCount
    ) {
    }

    private record AccountNotifyInfo(Long userId, ProviderType provider, AccountStatus status) {
    }

    private record SelfPresenceNotifyInfo(
            Long userId,
            ProviderType provider,
            PresenceMode presenceMode,
            PresenceStatus selfPresence
    ) {
    }
}
