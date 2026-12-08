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
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.model.ExternalAttachmentDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.IngestionSource;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ChatMember;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.User;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.AttachmentDto;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.repo.ChatMemberRepository;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.repo.MessageRepository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IngestionServiceTest {

    @Mock MessageRepository messageRepository;
    @Mock ChatRepository chatRepository;
    @Mock ChatMemberRepository chatMemberRepository;
    @Mock ConnectedAccountRepository accountRepository;
    @Mock FileService fileService;
    @Mock RealtimeEventService realtimeEventService;
    @Mock ConnectorRegistry connectorRegistry;
    @Mock TransactionTemplate transactionTemplate;

    @InjectMocks IngestionService ingestionService;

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
        account.setStatus(AccountStatus.ACTIVE);

        chat = new Chat(account, "101", ChatType.PRIVATE, "Ivan");
        ReflectionTestUtils.setField(chat, "id", 50L);
    }

    @Test
    void ingestMessage_realtime_isIdempotentOnDuplicateExternalId() {
        when(accountRepository.findById(10L)).thenReturn(Optional.of(account));
        when(chatRepository.findByConnectedAccountIdAndExternalChatId(10L, "101")).thenReturn(Optional.of(chat));
        when(chatRepository.findById(50L)).thenReturn(Optional.of(chat));
        when(chatMemberRepository.findByChatIdAndExternalUserId(50L, "u1")).thenReturn(Optional.empty());
        when(chatMemberRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Message existing = new Message(chat, null, "in-1", null, "ping", MessageDirection.INCOMING, Instant.now());
        when(messageRepository.findByChatIdAndExternalMessageId(50L, "in-1"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(existing));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", 801L);
            return m;
        });

        ExternalMessageDto ext = new ExternalMessageDto(
                "in-1", "u1", "Ivan", null, "ping", MessageDirection.INCOMING, Instant.now()
        );
        var event = new ConnectorEvent.MessageUpsertedEvent(
                10L, "101", "Ivan", ChatType.PRIVATE, ext, IngestionSource.REALTIME);

        ingestionService.ingestMessage(event);
        ingestionService.ingestMessage(event);

        verify(messageRepository, times(1)).save(any(Message.class));
        verify(realtimeEventService, times(1)).notifyNewMessage(eq(1L), any(MessageDto.class));
    }

    @Test
    void ingestHistoryBatch_savesMessagesInSingleTransactionWithoutStompPush() {
        when(chatRepository.findById(50L)).thenReturn(Optional.of(chat));
        when(chatMemberRepository.findByChatIdAndExternalUserId(50L, "u1"))
                .thenReturn(Optional.of(new ChatMember(chat, "u1", "Ivan", null)));
        when(messageRepository.findByChatIdAndExternalMessageId(eq(50L), anyString())).thenReturn(Optional.empty());
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", 900L);
            return m;
        });

        List<ExternalMessageDto> batch = List.of(
                new ExternalMessageDto("m1", "u1", "Ivan", null, "first", MessageDirection.INCOMING, Instant.ofEpochSecond(100)),
                new ExternalMessageDto("m2", "u1", "Ivan", null, "second", MessageDirection.INCOMING, Instant.ofEpochSecond(200))
        );

        List<MessageDto> saved = ingestionService.ingestHistoryBatch(10L, 50L, batch);

        assertEquals(2, saved.size());
        verify(messageRepository, times(2)).save(any(Message.class));
        verifyNoInteractions(realtimeEventService);
    }

    @Test
    void ingestHistoryBatch_persistsAttachmentsAndAttachesToReturnedDtos() {
        when(chatRepository.findById(50L)).thenReturn(Optional.of(chat));
        when(chatMemberRepository.findByChatIdAndExternalUserId(50L, "u1"))
                .thenReturn(Optional.of(new ChatMember(chat, "u1", "Ivan", null)));
        when(messageRepository.findByChatIdAndExternalMessageId(eq(50L), anyString())).thenReturn(Optional.empty());
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", 901L);
            return m;
        });

        Path voicePath = Path.of("C:/tdlib-cache/voice_901.ogg");
        AttachmentDto storedAtt = new AttachmentDto(15L, 901L, "voice_901.ogg", "audio/ogg", 1234L, "/api/files/15");
        when(fileService.storeLocalAttachment(901L, voicePath, "voice_901.ogg", "audio/ogg"))
                .thenReturn(storedAtt);

        ExternalMessageDto ext = new ExternalMessageDto(
                "m-voice", "u1", "Ivan", null, "", MessageDirection.INCOMING, Instant.ofEpochSecond(300),
                null, null, null, null,
                List.of(new ExternalAttachmentDto(voicePath, "voice_901.ogg", "audio/ogg"))
        );

        List<MessageDto> saved = ingestionService.ingestHistoryBatch(10L, 50L, List.of(ext));

        assertEquals(1, saved.size());
        assertEquals(1, saved.get(0).attachments().size());
        assertEquals(15L, saved.get(0).attachments().get(0).id());
        verify(fileService).storeLocalAttachment(901L, voicePath, "voice_901.ogg", "audio/ogg");
    }

    @Test
    void onAccountRateLimited_persistsRateLimitAndNotifiesUser() {
        Instant until = Instant.now().plusSeconds(120);
        when(accountRepository.findById(10L)).thenReturn(Optional.of(account));

        ingestionService.onAccountRateLimited(new ConnectorEvent.AccountRateLimitedEvent(
                10L, ProviderType.TELEGRAM, until, "Too Many Requests: retry after 115"
        ));

        verify(accountRepository).updateRateLimit(eq(10L), eq(until), eq("Too Many Requests: retry after 115"));
        verify(realtimeEventService).notifyAccountRateLimited(
                eq(1L), eq(10L), eq(ProviderType.TELEGRAM), eq(AccountStatus.ACTIVE), eq(until), anyString()
        );
    }
}
