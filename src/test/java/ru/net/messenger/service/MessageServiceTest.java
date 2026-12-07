package ru.net.messenger.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.IncomingMessageEvent;
import ru.net.messenger.connector.MessengerConnector;
import ru.net.messenger.connector.MessengerConnector.ExternalMessage;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.User;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.dto.SendMessageRequest;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.ChatMemberRepository;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.repo.MessageRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MessageServiceTest {

    @Mock MessageRepository messageRepository;
    @Mock AttachmentRepository attachmentRepository;
    @Mock ChatRepository chatRepository;
    @Mock ChatMemberRepository chatMemberRepository;
    @Mock ConnectedAccountRepository accountRepository;
    @Mock FileService fileService;
    @Mock ConnectorRegistry connectorRegistry;
    @Mock RealtimeEventService realtimeEventService;
    @Mock TransactionTemplate transactionTemplate;
    @Mock MessengerConnector connector;

    @InjectMocks MessageService messageService;

    private User user;
    private ConnectedAccount account;
    private Chat chat;

    @BeforeEach
    void runCallbacksInline() {
        lenient().when(transactionTemplate.execute(any()))
                .thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));

        user = new User("alice", "alice@example.com", "hash");
        ReflectionTestUtils.setField(user, "id", 1L);

        account = new ConnectedAccount(user, ProviderType.TELEGRAM, "+7999");
        ReflectionTestUtils.setField(account, "id", 10L);

        chat = new Chat(account, "101", ChatType.PRIVATE, "Ivan");
        ReflectionTestUtils.setField(chat, "id", 50L);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", " \t ", " \n\n "})
    void search_blankQuery_returnEmptyList(String query) {
        List<MessageDto> result = messageService.search(123L, query);

        assertTrue(result.isEmpty());
        verifyNoInteractions(messageRepository);
    }

    @Test
    void sendMessage_validText_dispatchesSavesAndNotifies() {
        when(chatRepository.findByIdAndConnectedAccountUserId(50L, 1L)).thenReturn(Optional.of(chat));
        when(connectorRegistry.getRequired(ProviderType.TELEGRAM)).thenReturn(connector);
        when(connector.sendMessage(account, "101", null, "hello", null)).thenReturn("ext-777");
        when(messageRepository.findByChatIdAndExternalMessageId(50L, "ext-777")).thenReturn(Optional.empty());
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", 900L);
            return m;
        });

        MessageDto dto = messageService.sendMessage(1L, 50L, new SendMessageRequest("hello", null, null));

        assertEquals(900L, dto.id());
        assertEquals("ext-777", dto.externalMessageId());
        assertEquals("hello", dto.body());
        assertEquals(MessageDirection.OUTGOING, dto.direction());
        verify(realtimeEventService).notifyNewMessage(eq(1L), any(MessageDto.class));
    }

    @Test
    void sendMessage_duplicateExternalId_doesNotSaveOrNotifyTwice() {
        Message existing = new Message(chat, null, "ext-777", null, "hello", MessageDirection.OUTGOING, Instant.now());
        ReflectionTestUtils.setField(existing, "id", 900L);

        when(chatRepository.findByIdAndConnectedAccountUserId(50L, 1L)).thenReturn(Optional.of(chat));
        when(connectorRegistry.getRequired(ProviderType.TELEGRAM)).thenReturn(connector);
        when(connector.sendMessage(account, "101", null, "hello", null)).thenReturn("ext-777");
        when(messageRepository.findByChatIdAndExternalMessageId(50L, "ext-777")).thenReturn(Optional.of(existing));
        when(attachmentRepository.findAllByMessageIdIn(List.of(900L))).thenReturn(List.of());

        MessageDto dto = messageService.sendMessage(1L, 50L, new SendMessageRequest("hello", null, null));

        assertEquals(900L, dto.id());
        verify(messageRepository, never()).save(any());
        verifyNoInteractions(realtimeEventService);
    }

    @Test
    void sendMessage_replyTargetNotInChat_throwsBadRequest() {
        Chat otherChat = new Chat(account, "999", ChatType.PRIVATE, "Other");
        ReflectionTestUtils.setField(otherChat, "id", 99L);
        Message foreignMsg = new Message(otherChat, null, "ext-1", null, "x", MessageDirection.INCOMING, Instant.now());

        when(chatRepository.findByIdAndConnectedAccountUserId(50L, 1L)).thenReturn(Optional.of(chat));
        when(messageRepository.findById(555L)).thenReturn(Optional.of(foreignMsg));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> messageService.sendMessage(1L, 50L, new SendMessageRequest("reply", null, 555L)));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(connectorRegistry);
    }

    @Test
    void forwardMessage_formatsHeaderAndSendsToTargetChat() {
        Message original = new Message(chat, null, "ext-1", "Subj", "Original text", MessageDirection.INCOMING, Instant.now());
        ReflectionTestUtils.setField(original, "id", 300L);

        when(messageRepository.findById(300L)).thenReturn(Optional.of(original));
        when(chatRepository.findByIdAndConnectedAccountUserId(50L, 1L)).thenReturn(Optional.of(chat));
        when(connectorRegistry.getRequired(ProviderType.TELEGRAM)).thenReturn(connector);
        when(connector.sendMessage(eq(account), eq("101"), eq("Subj"),
                eq("[Переслано из TELEGRAM]\nOriginal text"), isNull())).thenReturn("ext-301");
        when(messageRepository.findByChatIdAndExternalMessageId(50L, "ext-301")).thenReturn(Optional.empty());
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", 301L);
            return m;
        });

        MessageDto forwarded = messageService.forwardMessage(1L, 300L, 50L);

        assertEquals(301L, forwarded.id());
        assertEquals("[Переслано из TELEGRAM]\nOriginal text", forwarded.body());
    }

    @Test
    void onIncomingMessage_savesNewMessageAndNotifiesUser() {
        when(accountRepository.findById(10L)).thenReturn(Optional.of(account));
        when(chatRepository.findByConnectedAccountIdAndExternalChatId(10L, "101")).thenReturn(Optional.of(chat));
        when(chatRepository.findById(50L)).thenReturn(Optional.of(chat));
        when(chatMemberRepository.findByChatIdAndExternalUserId(50L, "u1")).thenReturn(Optional.empty());
        when(chatMemberRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(messageRepository.findByChatIdAndExternalMessageId(50L, "in-1")).thenReturn(Optional.empty());
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", 801L);
            return m;
        });

        ExternalMessage ext = new ExternalMessage(
                "in-1", "u1", "Ivan", null, "ping", MessageDirection.INCOMING, Instant.now()
        );
        messageService.onIncomingMessage(new IncomingMessageEvent(10L, "101", "Ivan", ChatType.PRIVATE, ext));

        verify(messageRepository).save(any(Message.class));
        verify(realtimeEventService).notifyNewMessage(eq(1L), argThat(dto ->
                dto.id().equals(801L) && "ping".equals(dto.body())
        ));
    }
}
