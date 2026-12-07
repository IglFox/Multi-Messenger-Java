package ru.net.messenger.connector.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.tdlight.client.SimpleTelegramClient;
import it.tdlight.jni.TdApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.MessengerConnector.ExternalChat;
import ru.net.messenger.connector.MessengerConnector.ExternalMessage;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.User;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.service.CryptoService;
import ru.net.messenger.service.FileService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TelegramConnectorTest {

    @Mock CryptoService cryptoService;
    @Mock TelegramSessionManager sessionManager;
    @Mock TelegramMapper mapper;
    @Mock FileService fileService;
    @Mock ChatRepository chatRepository;
    @Mock TransactionTemplate transactionTemplate;
    @Mock ApplicationEventPublisher eventPublisher;
    @Mock SimpleTelegramClient client;

    private TelegramConnector connector;
    private ConnectedAccount account;

    @BeforeEach
    void setup() {
        connector = new TelegramConnector(
                cryptoService,
                new ObjectMapper(),
                sessionManager,
                mapper,
                fileService,
                chatRepository,
                transactionTemplate,
                eventPublisher
        );
        User user = new User("tester", "tester@example.com", "hash");
        ReflectionTestUtils.setField(user, "id", 1L);
        account = new ConnectedAccount(user, ProviderType.TELEGRAM, "+79990000000");
        ReflectionTestUtils.setField(account, "id", 10L);

        lenient().when(sessionManager.getOrRestoreClient(eq(account), any())).thenReturn(client);
        lenient().when(sessionManager.getActiveClient(10L)).thenReturn(client);
        lenient().doAnswer(inv -> {
            Consumer<?> callback = inv.getArgument(0);
            callback.accept(null);
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());
    }

    @Test
    void syncChats_uncachedAvatars_stopsBackgroundSyncOnFirstRateLimit() throws Exception {
        stubChatsList(101L, 102L, 103L);
        when(mapper.copyCachedAvatar(any(), anyString(), eq(fileService))).thenReturn(null);

        CountDownLatch firstAttempt = new CountDownLatch(1);
        AtomicInteger downloadCalls = new AtomicInteger(0);
        when(mapper.downloadAvatar(eq(client), any(), anyString(), eq(fileService))).thenAnswer(inv -> {
            downloadCalls.incrementAndGet();
            firstAttempt.countDown();
            throw new IllegalStateException("Telegram rate limit or timeout during avatar download");
        });

        List<ExternalChat> chats = connector.syncChats(account);

        assertEquals(3, chats.size());
        assertTrue(chats.stream().allMatch(c -> c.avatarPath() == null));
        assertTrue(firstAttempt.await(3, TimeUnit.SECONDS));
        Thread.sleep(500);

        assertEquals(1, downloadCalls.get());
        verifyNoInteractions(chatRepository);
    }

    @Test
    void syncChats_uncachedAvatar_updatesChatInBackgroundWhenDownloaded() throws Exception {
        stubChatsList(201L);
        when(mapper.copyCachedAvatar(any(), anyString(), eq(fileService))).thenReturn(null);

        Chat savedChat = new Chat(account, "201", ChatType.PRIVATE, "Chat 201");
        when(chatRepository.findByConnectedAccountIdAndExternalChatId(10L, "201"))
                .thenReturn(Optional.of(savedChat));

        CountDownLatch savedLatch = new CountDownLatch(1);
        when(mapper.downloadAvatar(eq(client), any(), eq("tg-chat-10-201"), eq(fileService)))
                .thenReturn("avatars/tg-chat-10-201.jpg");
        when(chatRepository.save(any(Chat.class))).thenAnswer(inv -> {
            savedLatch.countDown();
            return inv.getArgument(0);
        });

        List<ExternalChat> chats = connector.syncChats(account);

        assertEquals(1, chats.size());
        assertNull(chats.get(0).avatarPath());
        assertTrue(savedLatch.await(3, TimeUnit.SECONDS));
        assertEquals("avatars/tg-chat-10-201.jpg", savedChat.getAvatarPath());
    }

    @Test
    void syncChats_cachedAvatar_returnsSynchronouslyWithoutBackgroundDownload() {
        stubChatsList(301L);
        when(mapper.copyCachedAvatar(any(), eq("tg-chat-10-301"), eq(fileService)))
                .thenReturn("avatars/tg-chat-10-301.jpg");

        List<ExternalChat> chats = connector.syncChats(account);

        assertEquals(1, chats.size());
        assertEquals("avatars/tg-chat-10-301.jpg", chats.get(0).avatarPath());
        verify(mapper, never()).downloadAvatar(any(), any(), anyString(), any());
    }

    @Test
    void sendMessage_validText_sendsAndReturnsExternalMessageId() {
        TdApi.Message sent = new TdApi.Message();
        sent.id = 777L;
        sent.date = 1_700_000_000;
        when(client.send(any(TdApi.GetChat.class))).thenReturn(CompletableFuture.completedFuture(new TdApi.Chat()));
        when(client.sendMessage(any(TdApi.SendMessage.class), eq(true)))
                .thenReturn(CompletableFuture.completedFuture(sent));

        String sentId = connector.sendMessage(account, "101", null, "hello world", "555");

        assertEquals("777", sentId);
        verify(client).sendMessage(argThat(req ->
                req.chatId == 101L
                        && req.inputMessageContent instanceof TdApi.InputMessageText t
                        && "hello world".equals(t.text.text)
                        && req.replyTo instanceof TdApi.InputMessageReplyToMessage r
                        && r.messageId == 555L
        ), eq(true));
    }

    @Test
    void sendMessage_invalidChatId_throwsBadGateway() {
        assertThrows(ResponseStatusException.class,
                () -> connector.sendMessage(account, "not-a-number", null, "hello", null));
        verify(client, never()).sendMessage(any(), anyBoolean());
    }

    @Test
    void syncChats_ratePacing_enforcesDelayBetweenGetChatAndBackgroundAvatars() throws Exception {
        List<Long> getChatTimes = Collections.synchronizedList(new ArrayList<>());
        stubChatsListWithTiming(getChatTimes, 101L, 102L, 103L);
        when(mapper.copyCachedAvatar(any(), anyString(), eq(fileService))).thenReturn(null);

        List<Long> avatarTimes = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch allAvatarsDone = new CountDownLatch(3);
        when(mapper.downloadAvatar(eq(client), any(), anyString(), eq(fileService))).thenAnswer(inv -> {
            avatarTimes.add(System.nanoTime());
            allAvatarsDone.countDown();
            return null;
        });

        connector.syncChats(account);

        assertTrue(allAvatarsDone.await(5, TimeUnit.SECONDS));
        verify(client, times(1)).send(any(TdApi.LoadChats.class));
        verify(client, times(1)).send(any(TdApi.GetChats.class));
        verify(client, times(3)).send(any(TdApi.GetChat.class));

        assertEquals(3, getChatTimes.size());
        for (int i = 1; i < getChatTimes.size(); i++) {
            long gapMs = TimeUnit.NANOSECONDS.toMillis(getChatTimes.get(i) - getChatTimes.get(i - 1));
            assertTrue(gapMs >= 130, "Expected >=130ms between GetChat calls, got " + gapMs + "ms");
        }

        assertEquals(3, avatarTimes.size());
        for (int i = 1; i < avatarTimes.size(); i++) {
            long gapMs = TimeUnit.NANOSECONDS.toMillis(avatarTimes.get(i) - avatarTimes.get(i - 1));
            assertTrue(gapMs >= 300, "Expected >=300ms between background avatar downloads, got " + gapMs + "ms");
        }
    }

    @Test
    void syncChats_calledTwiceWhileBackgroundActive_deduplicatesAvatarSync() throws Exception {
        stubChatsList(101L);
        when(mapper.copyCachedAvatar(any(), anyString(), eq(fileService))).thenReturn(null);

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger(0);

        when(mapper.downloadAvatar(eq(client), any(), anyString(), eq(fileService))).thenAnswer(inv -> {
            calls.incrementAndGet();
            entered.countDown();
            release.await(3, TimeUnit.SECONDS);
            return null;
        });

        connector.syncChats(account);
        assertTrue(entered.await(3, TimeUnit.SECONDS));

        connector.syncChats(account);
        release.countDown();
        Thread.sleep(200);

        assertEquals(1, calls.get());
    }

    @Test
    void fetchMessagesForChats_enforcesDelayAndClampsLimit() {
        List<Long> historyTimes = Collections.synchronizedList(new ArrayList<>());
        TdApi.Messages emptyMessages = new TdApi.Messages();
        emptyMessages.messages = new TdApi.Message[0];

        when(client.send(any(TdApi.GetChatHistory.class))).thenAnswer(inv -> {
            TdApi.GetChatHistory req = inv.getArgument(0);
            assertEquals(100, req.limit);
            historyTimes.add(System.nanoTime());
            return CompletableFuture.completedFuture(emptyMessages);
        });

        connector.fetchMessagesForChats(account, List.of("101", "102", "103"), 500);

        assertEquals(3, historyTimes.size());
        for (int i = 1; i < historyTimes.size(); i++) {
            long gapMs = TimeUnit.NANOSECONDS.toMillis(historyTimes.get(i) - historyTimes.get(i - 1));
            assertTrue(gapMs >= 180, "Expected >=180ms between GetChatHistory calls, got " + gapMs + "ms");
        }
    }

    private void stubChatsList(long... chatIds) {
        stubChatsListWithTiming(null, chatIds);
    }

    private void stubChatsListWithTiming(List<Long> getChatTimes, long... chatIds) {
        when(client.send(any(TdApi.LoadChats.class))).thenReturn(CompletableFuture.completedFuture(new TdApi.Ok()));
        TdApi.Chats chats = new TdApi.Chats();
        chats.chatIds = chatIds;
        when(client.send(any(TdApi.GetChats.class))).thenReturn(CompletableFuture.completedFuture(chats));

        when(client.send(any(TdApi.GetChat.class))).thenAnswer(inv -> {
            if (getChatTimes != null) {
                getChatTimes.add(System.nanoTime());
            }
            TdApi.GetChat req = inv.getArgument(0);
            TdApi.Chat tdChat = new TdApi.Chat();
            tdChat.id = req.chatId;
            tdChat.title = "Chat " + req.chatId;
            tdChat.type = new TdApi.ChatTypePrivate(req.chatId);
            tdChat.photo = new TdApi.ChatPhotoInfo();
            tdChat.photo.small = new TdApi.File();
            tdChat.photo.small.id = (int) req.chatId;
            return CompletableFuture.completedFuture(tdChat);
        });
        when(client.send(any(TdApi.GetUser.class))).thenReturn(CompletableFuture.completedFuture(new TdApi.User()));
        when(mapper.mapUserStatus(any())).thenReturn(new TelegramMapper.PresenceInfo(null, null));
    }
}
