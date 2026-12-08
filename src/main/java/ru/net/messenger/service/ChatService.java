package ru.net.messenger.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorCapabilities;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.MessengerConnector;
import ru.net.messenger.connector.capability.HistoryLoader;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.LoadHistoryCommand;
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
    private final IngestionService ingestionService;
    private final ConnectorRegistry connectorRegistry;
    private final TransactionTemplate transactionTemplate;
    private final boolean backgroundBackfillEnabled;
    private final Set<Long> activeBackfills = ConcurrentHashMap.newKeySet();

    public ChatService(
            ChatRepository chatRepository,
            ConnectedAccountRepository accountRepository,
            IngestionService ingestionService,
            ConnectorRegistry connectorRegistry,
            TransactionTemplate transactionTemplate
    ) {
        this(chatRepository, accountRepository, ingestionService, connectorRegistry, transactionTemplate, false);
    }

    @Autowired
    public ChatService(
            ChatRepository chatRepository,
            ConnectedAccountRepository accountRepository,
            IngestionService ingestionService,
            ConnectorRegistry connectorRegistry,
            TransactionTemplate transactionTemplate,
            @Value("${app.sync.background-backfill.enabled:false}") boolean backgroundBackfillEnabled
    ) {
        this.chatRepository = chatRepository;
        this.accountRepository = accountRepository;
        this.ingestionService = ingestionService;
        this.connectorRegistry = connectorRegistry;
        this.transactionTemplate = transactionTemplate;
        this.backgroundBackfillEnabled = backgroundBackfillEnabled;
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

        ConnectorAccountContext accountContext = JpaActiveAccountProvider.toContext(account);
        MessengerConnector connector = connectorRegistry.getRequired(account.getProvider());
        ConnectorCapabilities capabilities = connector.capabilities();
        List<ExternalChatDto> externalChats = connector.syncChats(accountContext);
        Map<String, List<ExternalMessageDto>> messagesByChat = Map.of();
        if (capabilities.supportsInitialBatchFetch()) {
            List<String> topChatIds = externalChats.stream()
                    .limit(INITIAL_SYNC_CHATS)
                    .map(ExternalChatDto::externalChatId)
                    .toList();
            messagesByChat = connector.fetchMessagesForChats(accountContext, topChatIds, INITIAL_SYNC_LIMIT);
        }

        for (ExternalChatDto ext : externalChats) {
            Chat savedChat = upsertChat(account, ext);
            if (savedChat == null) {
                continue;
            }
            if (capabilities.supportsInitialBatchFetch()) {
                ingestionService.ingestHistoryBatch(account.getId(), savedChat.getId(),
                        messagesByChat.getOrDefault(ext.externalChatId(), List.of()));
            }
        }

        try {
            healPlaceholderChatTitles(accountContext, connector);
        } catch (Exception e) {
            log.debug("Placeholder title healing failed for account {}: {}", account.getId(), e.getMessage());
        }
        if (capabilities.supportsBackgroundBackfill()) {
            startBackgroundBackfill(accountContext, externalChats.stream().limit(INITIAL_SYNC_CHATS).toList());
        }
    }

    private void healPlaceholderChatTitles(ConnectorAccountContext account, MessengerConnector connector) {
        List<Chat> broken = transactionTemplate.execute(status ->
                chatRepository.findAllByConnectedAccountId(account.accountId()).stream()
                        .filter(c -> c.getTitle() == null || c.getTitle().isBlank()
                                || connector.isPlaceholderTitle(c.getTitle()))
                        .toList()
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
            ConnectorAccountContext account,
            List<ExternalChatDto> externalChats
    ) {
        if (!backgroundBackfillEnabled || externalChats == null || externalChats.isEmpty()) {
            return;
        }
        if (account.rateLimitUntil() != null && java.time.Instant.now().isBefore(account.rateLimitUntil())) {
            return;
        }
        HistoryLoader historyLoader = connectorRegistry.findHistoryLoader(account.provider()).orElse(null);
        if (historyLoader == null) {
            return;
        }
        if (!activeBackfills.add(account.accountId())) {
            return;
        }
        Thread.startVirtualThread(() -> {
            try {
                for (int i = 0; i < externalChats.size(); i++) {
                    if (i > 0) {
                        Thread.sleep(BACKFILL_DELAY_MS);
                    }
                    ExternalChatDto ext = externalChats.get(i);
                    Chat savedChat = transactionTemplate.execute(status ->
                            chatRepository.findByConnectedAccountIdAndExternalChatId(account.accountId(), ext.externalChatId())
                                    .orElse(null)
                    );
                    if (savedChat == null) {
                        continue;
                    }
                    backfillSingleChat(account, historyLoader, savedChat);
                }
            } catch (Exception e) {
                log.debug("Background backfill stopped for account {}: {}", account.accountId(), e.getMessage());
            } finally {
                activeBackfills.remove(account.accountId());
            }
        });
    }

    private void backfillSingleChat(ConnectorAccountContext account, HistoryLoader historyLoader, Chat chat) {
        String cursor = null;
        int totalFetched = 0;
        while (totalFetched < BACKFILL_MAX_PER_CHAT) {
            Boolean stillExists = transactionTemplate.execute(status -> accountRepository.existsById(account.accountId()));
            if (!Boolean.TRUE.equals(stillExists)) {
                break;
            }
            var page = historyLoader.loadHistoryBefore(
                    account,
                    new LoadHistoryCommand(chat.getExternalChatId(), cursor, BACKFILL_PAGE_SIZE)
            );
            List<ExternalMessageDto> batch = page.messages();
            if (batch == null || batch.isEmpty()) {
                break;
            }
            ingestionService.ingestHistoryBatch(account.accountId(), chat.getId(), batch);
            totalFetched += batch.size();

            String nextCursor = page.nextCursor();
            if (page.fullySynced() || nextCursor == null || nextCursor.equals(cursor) || batch.size() < BACKFILL_PAGE_SIZE) {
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

    private Chat upsertChat(ConnectedAccount account, ExternalChatDto ext) {
        try {
            return transactionTemplate.execute(status -> saveOrUpdateChat(account, ext));
        } catch (DataIntegrityViolationException e) {
            return transactionTemplate.execute(status -> saveOrUpdateChat(account, ext));
        }
    }

    private Chat saveOrUpdateChat(ConnectedAccount account, ExternalChatDto ext) {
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
