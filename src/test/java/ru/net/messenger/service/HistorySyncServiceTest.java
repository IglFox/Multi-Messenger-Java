package ru.net.messenger.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.capability.HistoryLoader;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.HistoryPageResult;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.User;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.HistoryLoadResponse;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.repo.ChatRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class HistorySyncServiceTest {

    @Mock ChatRepository chatRepository;
    @Mock ConnectorRegistry connectorRegistry;
    @Mock IngestionService ingestionService;
    @Mock TransactionTemplate transactionTemplate;
    @Mock HistoryLoader historyLoader;

    @InjectMocks HistorySyncService historySyncService;

    private User user;
    private ConnectedAccount account;
    private Chat chat;

    @BeforeEach
    void setup() {
        lenient().when(transactionTemplate.execute(any()))
                .thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        lenient().doAnswer(inv -> {
            Consumer<?> cb = inv.getArgument(0);
            cb.accept(null);
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());

        user = new User("alice", "alice@example.com", "hash");
        ReflectionTestUtils.setField(user, "id", 1L);

        account = new ConnectedAccount(user, ProviderType.TELEGRAM, "+7999");
        ReflectionTestUtils.setField(account, "id", 10L);

        chat = new Chat(account, "101", ChatType.PRIVATE, "Ivan");
        ReflectionTestUtils.setField(chat, "id", 50L);
    }

    @Test
    void loadOlderHistory_alreadySynced_skipsConnector() {
        chat.setHistoryFullySynced(true);
        when(chatRepository.findByIdAndConnectedAccountUserId(50L, 1L)).thenReturn(Optional.of(chat));

        HistoryLoadResponse resp = historySyncService.loadOlderHistory(1L, 50L, 50);

        assertEquals(HistoryLoadResponse.Status.ALREADY_SYNCED, resp.status());
        assertFalse(resp.hasMore());
        verifyNoInteractions(connectorRegistry);
    }

    @Test
    void loadOlderHistory_activeRateLimit_skipsConnector() {
        Instant until = Instant.now().plusSeconds(180);
        account.setRateLimitUntil(until);
        when(chatRepository.findByIdAndConnectedAccountUserId(50L, 1L)).thenReturn(Optional.of(chat));

        HistoryLoadResponse resp = historySyncService.loadOlderHistory(1L, 50L, 50);

        assertEquals(HistoryLoadResponse.Status.RATE_LIMITED, resp.status());
        assertEquals(until, resp.rateLimitUntil());
        assertTrue(resp.hasMore());
        verifyNoInteractions(connectorRegistry);
    }

    @Test
    void loadOlderHistory_concurrentCalls_enforcesSingleFlightPerChat() throws Exception {
        when(chatRepository.findByIdAndConnectedAccountUserId(50L, 1L)).thenReturn(Optional.of(chat));
        when(connectorRegistry.findHistoryLoader(ProviderType.TELEGRAM)).thenReturn(Optional.of(historyLoader));

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(historyLoader.loadHistoryBefore(any(), any())).thenAnswer(inv -> {
            entered.countDown();
            release.await(3, TimeUnit.SECONDS);
            return HistoryPageResult.success(List.of(), "400", false);
        });
        when(ingestionService.ingestHistoryBatch(anyLong(), anyLong(), anyList())).thenReturn(List.of());

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<HistoryLoadResponse> first = pool.submit(() -> historySyncService.loadOlderHistory(1L, 50L, 50));
            assertTrue(entered.await(3, TimeUnit.SECONDS));

            HistoryLoadResponse second = historySyncService.loadOlderHistory(1L, 50L, 50);
            assertEquals(HistoryLoadResponse.Status.IN_PROGRESS, second.status());

            release.countDown();
            HistoryLoadResponse firstResp = first.get(3, TimeUnit.SECONDS);
            assertEquals(HistoryLoadResponse.Status.OK, firstResp.status());
        }
    }

    @Test
    void loadOlderHistory_success_ingestsBatchAndUpdatesCursor() {
        when(chatRepository.findByIdAndConnectedAccountUserId(50L, 1L)).thenReturn(Optional.of(chat));
        when(connectorRegistry.findHistoryLoader(ProviderType.TELEGRAM)).thenReturn(Optional.of(historyLoader));

        ExternalMessageDto ext = new ExternalMessageDto(
                "300", "u1", "Ivan", null, "older", MessageDirection.INCOMING, Instant.now());
        when(historyLoader.loadHistoryBefore(any(), any()))
                .thenReturn(HistoryPageResult.success(List.of(ext), "300", false));

        MessageDto dto = new MessageDto(900L, 50L, "300", ProviderType.TELEGRAM, "Ivan", null, null,
                "older", MessageDirection.INCOMING, Instant.now(), null, null, null, List.of());
        when(ingestionService.ingestHistoryBatch(eq(10L), eq(50L), anyList())).thenReturn(List.of(dto));

        HistoryLoadResponse resp = historySyncService.loadOlderHistory(1L, 50L, 50);

        assertEquals(HistoryLoadResponse.Status.OK, resp.status());
        assertEquals(1, resp.loadedCount());
        assertTrue(resp.hasMore());
        assertEquals(1, resp.messages().size());
        verify(chatRepository).updateSyncState(eq(50L), eq("300"), eq(false), any(Instant.class));
    }
}
