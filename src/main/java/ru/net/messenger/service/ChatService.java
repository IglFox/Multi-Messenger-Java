package ru.net.messenger.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.MessengerConnector;
import ru.net.messenger.connector.MessengerConnector.ExternalChat;
import ru.net.messenger.connector.MessengerConnector.ExternalMessage;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.ChatDto;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final int INITIAL_SYNC_CHATS = 15;
    private static final int INITIAL_SYNC_LIMIT = 15;
    private static final int BACKFILL_PAGE_SIZE = 50;
    private static final int BACKFILL_MAX_PER_CHAT = 200;
    private static final long BACKFILL_DELAY_MS = 1000L;

    private final ChatRepository chatRepository;
    private final ConnectedAccountRepository accountRepository;
    private final MessageService messageService;
    private final ConnectorRegistry connectorRegistry;
    private final TransactionTemplate transactionTemplate;
    private final Set<Long> activeBackfills = ConcurrentHashMap.newKeySet();

    public ChatService(
            ChatRepository chatRepository,
            ConnectedAccountRepository accountRepository,
            MessageService messageService,
            ConnectorRegistry connectorRegistry,
            TransactionTemplate transactionTemplate
    ) {
        this.chatRepository = chatRepository;
        this.accountRepository = accountRepository;
        this.messageService = messageService;
        this.connectorRegistry = connectorRegistry;
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional(readOnly = true)
    public List<ChatDto> listChats(Long userId, ProviderType provider, Long accountId) {
        return chatRepository.findAllByUserIdWithAccount(userId)
                .stream()
                .filter(chat -> provider == null || chat.getConnectedAccount().getProvider() == provider)
                .filter(chat -> accountId == null || chat.getConnectedAccount().getId().equals(accountId))
                .map(ChatDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public ChatDto getChat(Long userId, Long chatId) {
        Chat chat = getOwnedChat(userId, chatId);
        return ChatDto.from(chat);
    }

    /**
     * Сетевой опрос внешнего провайдера выполняется вне транзакции БД,
     * чтобы не удерживать соединение из пула HikariCP на время I/O.
     */
    public void syncAccountChats(Long userId, Long accountId) {
        ConnectedAccount account = transactionTemplate.execute(status -> {
            ConnectedAccount acc = accountRepository.findByIdAndUserId(accountId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
            acc.getUser().getId();
            return acc;
        });

        MessengerConnector connector = connectorRegistry.getRequired(account.getProvider());
        List<ExternalChat> externalChats = connector.syncChats(account);
        List<String> topChatIds = externalChats.stream()
                .limit(INITIAL_SYNC_CHATS)
                .map(ExternalChat::externalChatId)
                .toList();
        Map<String, List<ExternalMessage>> messagesByChat = connector.fetchMessagesForChats(account, topChatIds, INITIAL_SYNC_LIMIT);

        for (ExternalChat ext : externalChats) {
            Chat savedChat = upsertChat(account, ext);
            if (savedChat == null) {
                continue;
            }
            messageService.saveSyncedMessages(savedChat, messagesByChat.getOrDefault(ext.externalChatId(), List.of()));
        }

        try {
            healPlaceholderChatTitles(account, connector);
        } catch (Exception e) {
            log.debug("Placeholder title healing failed for account {}: {}", account.getId(), e.getMessage());
        }
        startBackgroundBackfill(account, connector, externalChats.stream().limit(INITIAL_SYNC_CHATS).toList());
    }

    private void healPlaceholderChatTitles(ConnectedAccount account, MessengerConnector connector) {
        List<Chat> broken = transactionTemplate.execute(status ->
                chatRepository.findAllByConnectedAccountIdAndTitleStartingWith(account.getId(), "Telegram #")
        );
        if (broken == null || broken.isEmpty()) {
            return;
        }
        for (Chat chat : broken) {
            try {
                String resolvedTitle = connector.resolveChatTitle(account, chat.getExternalChatId());
                if (resolvedTitle != null && !resolvedTitle.isBlank()) {
                    transactionTemplate.executeWithoutResult(status ->
                            chatRepository.findById(chat.getId()).ifPresent(c -> {
                                c.setTitle(resolvedTitle);
                                chatRepository.save(c);
                            })
                    );
                }
            } catch (Exception e) {
                log.debug("Failed to heal title for chat {}: {}", chat.getId(), e.getMessage());
            }
        }
    }

    private void startBackgroundBackfill(
            ConnectedAccount account,
            MessengerConnector connector,
            List<ExternalChat> externalChats
    ) {
        if (externalChats == null || externalChats.isEmpty()) {
            return;
        }
        if (!activeBackfills.add(account.getId())) {
            return;
        }
        Thread.startVirtualThread(() -> {
            try {
                for (int i = 0; i < externalChats.size(); i++) {
                    if (i > 0) {
                        Thread.sleep(BACKFILL_DELAY_MS);
                    }
                    ExternalChat ext = externalChats.get(i);
                    Chat savedChat = transactionTemplate.execute(status ->
                            chatRepository.findByConnectedAccountIdAndExternalChatId(account.getId(), ext.externalChatId())
                                    .orElse(null)
                    );
                    if (savedChat == null) {
                        continue;
                    }
                    backfillSingleChat(account, connector, savedChat);
                }
            } catch (Exception e) {
                log.debug("Background backfill stopped for account {}: {}", account.getId(), e.getMessage());
            } finally {
                activeBackfills.remove(account.getId());
            }
        });
    }

    private void backfillSingleChat(ConnectedAccount account, MessengerConnector connector, Chat chat) {
        String cursor = null;
        int totalFetched = 0;
        while (totalFetched < BACKFILL_MAX_PER_CHAT) {
            Boolean stillExists = transactionTemplate.execute(status -> accountRepository.existsById(account.getId()));
            if (!Boolean.TRUE.equals(stillExists)) {
                break;
            }
            List<ExternalMessage> batch = connector.fetchMessagesBefore(
                    account,
                    chat.getExternalChatId(),
                    cursor,
                    BACKFILL_PAGE_SIZE
            );
            if (batch == null || batch.isEmpty()) {
                break;
            }
            messageService.saveSyncedMessages(chat, batch);
            totalFetched += batch.size();

            String nextCursor = batch.stream()
                    .filter(m -> m.externalMessageId() != null && !m.externalMessageId().isBlank())
                    .min(Comparator.comparing(ExternalMessage::sentAt, Comparator.nullsLast(Comparator.naturalOrder())))
                    .map(ExternalMessage::externalMessageId)
                    .orElse(null);

            if (nextCursor == null || nextCursor.equals(cursor) || batch.size() < BACKFILL_PAGE_SIZE) {
                break;
            }
            cursor = nextCursor;
            try {
                Thread.sleep(BACKFILL_DELAY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private Chat upsertChat(ConnectedAccount account, ExternalChat ext) {
        try {
            return transactionTemplate.execute(status -> saveOrUpdateChat(account, ext));
        } catch (DataIntegrityViolationException e) {
            return transactionTemplate.execute(status -> saveOrUpdateChat(account, ext));
        }
    }

    private Chat saveOrUpdateChat(ConnectedAccount account, ExternalChat ext) {
        Chat chat = chatRepository
                .findByConnectedAccountIdAndExternalChatId(account.getId(), ext.externalChatId())
                .orElseGet(() -> new Chat(account, ext.externalChatId(), ext.type(), ext.title()));
        chat.setType(ext.type());
        chat.setTitle(ext.title());
        if (ext.avatarPath() != null && !ext.avatarPath().isBlank()) {
            chat.setAvatarPath(ext.avatarPath());
        }
        if (ext.presenceStatus() != null) {
            chat.setPresenceStatus(ext.presenceStatus());
        }
        if (ext.lastSeenAt() != null) {
            chat.setLastSeenAt(ext.lastSeenAt());
        }
        if (ext.lastMessageAt() != null
                && (chat.getLastMessageAt() == null || ext.lastMessageAt().isAfter(chat.getLastMessageAt()))) {
            chat.setLastMessageAt(ext.lastMessageAt());
        }
        return chatRepository.save(chat);
    }

    public Chat getOwnedChat(Long userId, Long chatId) {
        return chatRepository.findByIdAndConnectedAccountUserId(chatId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat not found"));
    }
}
