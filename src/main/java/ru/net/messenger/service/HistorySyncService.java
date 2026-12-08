package ru.net.messenger.service;

import org.hibernate.Hibernate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.capability.HistoryLoader;
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.HistoryPageResult;
import ru.net.messenger.connector.model.LoadHistoryCommand;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.dto.HistoryLoadResponse;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.repo.ChatRepository;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Сервис ленивой подгрузки старой истории чатов с single-flight защитой по chatId.
 */
@Service
public class HistorySyncService {

    private static final Logger log = LoggerFactory.getLogger(HistorySyncService.class);

    private final ChatRepository chatRepository;
    private final ConnectorRegistry connectorRegistry;
    private final IngestionService ingestionService;
    private final TransactionTemplate transactionTemplate;
    private final ConcurrentHashMap<Long, AtomicBoolean> inFlightByChat = new ConcurrentHashMap<>();

    public HistorySyncService(
            ChatRepository chatRepository,
            ConnectorRegistry connectorRegistry,
            IngestionService ingestionService,
            TransactionTemplate transactionTemplate
    ) {
        this.chatRepository = chatRepository;
        this.connectorRegistry = connectorRegistry;
        this.ingestionService = ingestionService;
        this.transactionTemplate = transactionTemplate;
    }

    public HistoryLoadResponse loadOlderHistory(Long userId, Long chatId, int limit) {
        int safeLimit = Math.clamp(limit, 1, 100);

        AtomicBoolean flag = inFlightByChat.computeIfAbsent(chatId, id -> new AtomicBoolean(false));
        if (!flag.compareAndSet(false, true)) {
            return new HistoryLoadResponse(
                    HistoryLoadResponse.Status.IN_PROGRESS, 0, true, null, List.of());
        }

        try {
            ChatSyncTarget target = transactionTemplate.execute(tx -> {
                Chat chat = chatRepository.findByIdAndConnectedAccountUserId(chatId, userId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat not found"));
                ConnectedAccount account = Hibernate.unproxy(chat.getConnectedAccount(), ConnectedAccount.class);
                Hibernate.initialize(account.getUser());
                return new ChatSyncTarget(
                        chat.getId(),
                        chat.getExternalChatId(),
                        chat.getHistorySyncCursor(),
                        chat.isHistoryFullySynced(),
                        JpaActiveAccountProvider.toContext(account)
                );
            });

            if (target.fullySynced()) {
                return new HistoryLoadResponse(
                        HistoryLoadResponse.Status.ALREADY_SYNCED, 0, false, null, List.of());
            }

            Instant rateLimitUntil = target.accountContext().rateLimitUntil();
            if (rateLimitUntil != null && Instant.now().isBefore(rateLimitUntil)) {
                return new HistoryLoadResponse(
                        HistoryLoadResponse.Status.RATE_LIMITED, 0, true, rateLimitUntil, List.of());
            }

            HistoryLoader historyLoader = connectorRegistry.findHistoryLoader(target.accountContext().provider()).orElse(null);
            if (historyLoader == null) {
                return new HistoryLoadResponse(
                        HistoryLoadResponse.Status.ALREADY_SYNCED, 0, false, null, List.of());
            }

            HistoryPageResult page = historyLoader.loadHistoryBefore(
                    target.accountContext(),
                    new LoadHistoryCommand(target.externalChatId(), target.cursor(), safeLimit)
            );

            if (page.status() == HistoryPageResult.Status.RATE_LIMITED) {
                ingestionService.onAccountRateLimited(new ConnectorEvent.AccountRateLimitedEvent(
                        target.accountContext().accountId(),
                        target.accountContext().provider(),
                        page.rateLimitUntil(),
                        "Rate limit reached during history load"
                ));
                return new HistoryLoadResponse(
                        HistoryLoadResponse.Status.RATE_LIMITED,
                        0,
                        true,
                        page.rateLimitUntil(),
                        List.of()
                );
            }

            List<MessageDto> saved = ingestionService.ingestHistoryBatch(
                    target.accountContext().accountId(),
                    target.chatId(),
                    page.messages()
            );

            Instant now = Instant.now();
            transactionTemplate.executeWithoutResult(tx ->
                    chatRepository.updateSyncState(
                            target.chatId(),
                            page.nextCursor(),
                            page.fullySynced(),
                            now
                    )
            );

            log.debug("Loaded {} history messages for chat {} (fullySynced={}, nextCursor={})",
                    saved.size(), chatId, page.fullySynced(), page.nextCursor());

            return new HistoryLoadResponse(
                    HistoryLoadResponse.Status.OK,
                    saved.size(),
                    !page.fullySynced(),
                    null,
                    saved
            );
        } finally {
            flag.set(false);
        }
    }

    private record ChatSyncTarget(
            Long chatId,
            String externalChatId,
            String cursor,
            boolean fullySynced,
            ConnectorAccountContext accountContext
    ) {
    }
}
