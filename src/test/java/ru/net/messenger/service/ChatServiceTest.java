package ru.net.messenger.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorCapabilities;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.MessengerConnector;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.User;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.ChatDto;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    @Mock ChatRepository chatRepository;
    @Mock ConnectedAccountRepository accountRepository;
    @Mock IngestionService ingestionService;
    @Mock ConnectorRegistry connectorRegistry;
    @Mock TransactionTemplate transactionTemplate;
    @Mock MessengerConnector connector;

    private ChatService chatService;

    private User user;
    private ConnectedAccount tgAccount;
    private ConnectedAccount mmAccount;

    @BeforeEach
    void setup() {
        chatService = new ChatService(
                chatRepository, accountRepository, ingestionService, connectorRegistry, transactionTemplate);
        user = new User("alice", "alice@example.com", "hash");
        ReflectionTestUtils.setField(user, "id", 1L);

        tgAccount = new ConnectedAccount(user, ProviderType.TELEGRAM, "+7999");
        ReflectionTestUtils.setField(tgAccount, "id", 10L);

        mmAccount = new ConnectedAccount(user, ProviderType.MATTERMOST, "mm");
        ReflectionTestUtils.setField(mmAccount, "id", 20L);

        lenient().when(transactionTemplate.execute(any()))
                .thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
    }

    @Test
    void listChats_filtersByProviderAndAccountId() {
        Chat tgChat = new Chat(tgAccount, "101", ChatType.PRIVATE, "TG");
        ReflectionTestUtils.setField(tgChat, "id", 1L);
        Chat mmChat = new Chat(mmAccount, "202", ChatType.GROUP, "MM");
        ReflectionTestUtils.setField(mmChat, "id", 2L);

        when(chatRepository.findAllByUserIdWithAccount(1L)).thenReturn(List.of(tgChat, mmChat));

        List<ChatDto> onlyTg = chatService.listChats(1L, ProviderType.TELEGRAM, null);
        assertEquals(1, onlyTg.size());
        assertEquals("TG", onlyTg.get(0).title());

        List<ChatDto> onlyAcc20 = chatService.listChats(1L, null, 20L);
        assertEquals(1, onlyAcc20.size());
        assertEquals("MM", onlyAcc20.get(0).title());
    }

    @Test
    void getChat_notOwned_throwsNotFound() {
        when(chatRepository.findByIdAndConnectedAccountUserId(99L, 1L)).thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> chatService.getChat(1L, 99L));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    void syncAccountChats_telegram_syncsOnlyChatsWithoutFetchingHistory() {
        when(accountRepository.findByIdAndUserId(10L, 1L)).thenReturn(Optional.of(tgAccount));
        when(connectorRegistry.getRequired(ProviderType.TELEGRAM)).thenReturn(connector);
        when(connector.capabilities()).thenReturn(new ConnectorCapabilities(true, false, false, true));

        ExternalChatDto extChat = new ExternalChatDto("101", ChatType.PRIVATE, "Ivan", Instant.now(), null, null, null);
        when(connector.syncChats(any(ConnectorAccountContext.class))).thenReturn(List.of(extChat));

        when(chatRepository.findByConnectedAccountIdAndExternalChatId(10L, "101")).thenReturn(Optional.empty());
        when(chatRepository.save(any(Chat.class))).thenAnswer(inv -> {
            Chat c = inv.getArgument(0);
            ReflectionTestUtils.setField(c, "id", 50L);
            return c;
        });
        when(chatRepository.findAllByConnectedAccountId(10L))
                .thenReturn(List.of());

        chatService.syncAccountChats(1L, 10L);

        verify(connector).syncChats(any(ConnectorAccountContext.class));
        verify(connector, never()).fetchMessagesForChats(any(), anyList(), anyInt());
        verifyNoInteractions(ingestionService);
    }

    @Test
    void syncAccountChats_mattermost_syncsChatsAndMessages() {
        when(accountRepository.findByIdAndUserId(20L, 1L)).thenReturn(Optional.of(mmAccount));
        when(connectorRegistry.getRequired(ProviderType.MATTERMOST)).thenReturn(connector);
        when(connector.capabilities()).thenReturn(ConnectorCapabilities.pollingDefault());

        ExternalChatDto extChat = new ExternalChatDto("202", ChatType.GROUP, "MM", Instant.now(), null, null, null);
        when(connector.syncChats(any(ConnectorAccountContext.class))).thenReturn(List.of(extChat));
        when(connector.fetchMessagesForChats(any(ConnectorAccountContext.class), eq(List.of("202")), anyInt()))
                .thenReturn(Map.<String, List<ExternalMessageDto>>of("202", List.of()));

        when(chatRepository.findByConnectedAccountIdAndExternalChatId(20L, "202")).thenReturn(Optional.empty());
        when(chatRepository.save(any(Chat.class))).thenAnswer(inv -> {
            Chat c = inv.getArgument(0);
            ReflectionTestUtils.setField(c, "id", 51L);
            return c;
        });
        when(chatRepository.findAllByConnectedAccountId(20L))
                .thenReturn(List.of());

        chatService.syncAccountChats(1L, 20L);

        verify(connector).syncChats(any(ConnectorAccountContext.class));
        verify(connector).fetchMessagesForChats(any(ConnectorAccountContext.class), eq(List.of("202")), eq(15));
        verify(ingestionService).ingestHistoryBatch(eq(20L), eq(51L), eq(List.of()));
    }
}
