package ru.net.messenger.connector.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.tdlight.client.SimpleTelegramClient;
import it.tdlight.jni.TdApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.event.ConnectorEventSink;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.ExternalAttachmentDto;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.HistoryPageResult;
import ru.net.messenger.connector.model.LoadHistoryCommand;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.service.CryptoService;
import ru.net.messenger.service.FileService;

import org.springframework.web.server.ResponseStatusException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
    @Mock ConnectorEventSink eventSink;
    @Mock SimpleTelegramClient client;

    private TelegramRateLimitGuard rateLimitGuard;
    private TelegramConnector connector;
    private ConnectorAccountContext account;

    @BeforeEach
    void setup() {
        rateLimitGuard = new TelegramRateLimitGuard(0L, 100L, eventSink);
        connector = new TelegramConnector(
                cryptoService,
                new ObjectMapper(),
                sessionManager,
                mapper,
                rateLimitGuard,
                fileService,
                eventSink,
                "./tdlib-sessions"
        );
        account = new ConnectorAccountContext(10L, 1L, ProviderType.TELEGRAM, "+79990000000", null, null, null);

        lenient().when(sessionManager.getOrRestoreClient(eq(account), any())).thenReturn(client);
        lenient().when(sessionManager.getActiveClient(10L)).thenReturn(client);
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

        List<ExternalChatDto> chats = connector.syncChats(account);

        assertEquals(3, chats.size());
        assertTrue(chats.stream().allMatch(c -> c.avatarPath() == null));
        assertTrue(firstAttempt.await(3, TimeUnit.SECONDS));
        Thread.sleep(500);

        assertEquals(1, downloadCalls.get());
    }

    @Test
    void syncChats_uncachedAvatar_publishesChatUpsertedEventWhenDownloaded() throws Exception {
        stubChatsList(201L);
        when(mapper.copyCachedAvatar(any(), anyString(), eq(fileService))).thenReturn(null);

        CountDownLatch publishedLatch = new CountDownLatch(1);
        when(mapper.downloadAvatar(eq(client), any(), eq("tg-chat-10-201"), eq(fileService)))
                .thenReturn("avatars/tg-chat-10-201.jpg");
        doAnswer(inv -> {
            if (inv.getArgument(0) instanceof ConnectorEvent.ChatUpsertedEvent ev
                    && "avatars/tg-chat-10-201.jpg".equals(ev.chat().avatarPath())) {
                publishedLatch.countDown();
            }
            return null;
        }).when(eventSink).publish(any());

        List<ExternalChatDto> chats = connector.syncChats(account);

        assertEquals(1, chats.size());
        assertNull(chats.get(0).avatarPath());
        assertTrue(publishedLatch.await(3, TimeUnit.SECONDS));
    }

    @Test
    void syncChats_cachedAvatar_returnsSynchronouslyWithoutBackgroundDownload() {
        stubChatsList(301L);
        when(mapper.copyCachedAvatar(any(), eq("tg-chat-10-301"), eq(fileService)))
                .thenReturn("avatars/tg-chat-10-301.jpg");

        List<ExternalChatDto> chats = connector.syncChats(account);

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
    void syncChats_ratePacing_enforcesDelayBetweenBackgroundAvatars() throws Exception {
        stubChatsListWithTiming(null, 101L, 102L, 103L);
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

        assertEquals(3, avatarTimes.size());
        for (int i = 1; i < avatarTimes.size(); i++) {
            long gapMs = TimeUnit.NANOSECONDS.toMillis(avatarTimes.get(i) - avatarTimes.get(i - 1));
            assertTrue(gapMs >= 80, "Expected >=80ms between background avatar downloads, got " + gapMs + "ms");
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
    void fetchMessagesForChats_usesOnlyLocalAndClampsLimit() {
        TdApi.Messages emptyMessages = new TdApi.Messages();
        emptyMessages.messages = new TdApi.Message[0];

        when(client.send(any(TdApi.GetChatHistory.class))).thenAnswer(inv -> {
            TdApi.GetChatHistory req = inv.getArgument(0);
            assertEquals(100, req.limit);
            assertTrue(req.onlyLocal);
            return CompletableFuture.completedFuture(emptyMessages);
        });

        connector.fetchMessagesForChats(account, List.of("101", "102", "103"), 500);
        verify(client, times(3)).send(any(TdApi.GetChatHistory.class));
    }

    @Test
    void loadHistoryPage_onlyLocalHit_doesNotCallRemote() {
        TdApi.Message m1 = new TdApi.Message();
        m1.id = 500L;
        m1.date = 1_700_000_000;
        TdApi.Messages local = new TdApi.Messages();
        local.messages = new TdApi.Message[]{m1};

        when(client.send(any(TdApi.GetChatHistory.class))).thenReturn(CompletableFuture.completedFuture(local));
        when(mapper.extractTdContent(m1)).thenReturn(new TelegramMapper.ExtractedTdContent("hi", null, null, null));
        when(mapper.toExternalMessage(eq(client), eq(m1), any())).thenReturn(
                new ExternalMessageDto("500", "u1", "User", null, "hi", MessageDirection.INCOMING,
                        java.time.Instant.ofEpochSecond(1_700_000_000L))
        );

        HistoryPageResult page = connector.loadHistoryBefore(account, new LoadHistoryCommand("101", null, 50));

        assertEquals(1, page.messages().size());
        assertEquals("500", page.nextCursor());
        assertFalse(page.fullySynced());
        assertEquals(HistoryPageResult.Status.SUCCESS, page.status());
        verify(client, times(1)).send(argThat((TdApi.GetChatHistory r) -> r.onlyLocal));
        verify(client, never()).send(argThat((TdApi.GetChatHistory r) -> !r.onlyLocal));
    }

    @Test
    void loadHistoryPage_onlyLocalMiss_callsRemoteOnceWithoutLoop() {
        TdApi.Messages empty = new TdApi.Messages();
        empty.messages = new TdApi.Message[0];

        TdApi.Message remoteMsg = new TdApi.Message();
        remoteMsg.id = 400L;
        remoteMsg.date = 1_700_000_000;
        TdApi.Messages remote = new TdApi.Messages();
        remote.messages = new TdApi.Message[]{remoteMsg};

        when(client.send(any(TdApi.GetChatHistory.class))).thenAnswer(inv -> {
            TdApi.GetChatHistory req = inv.getArgument(0);
            return CompletableFuture.completedFuture(req.onlyLocal ? empty : remote);
        });
        when(mapper.extractTdContent(remoteMsg)).thenReturn(new TelegramMapper.ExtractedTdContent("old", null, null, null));
        when(mapper.toExternalMessage(eq(client), eq(remoteMsg), any())).thenReturn(
                new ExternalMessageDto("400", "u1", "User", null, "old", MessageDirection.INCOMING,
                        java.time.Instant.ofEpochSecond(1_700_000_000L))
        );

        HistoryPageResult page = connector.loadHistoryBefore(account, new LoadHistoryCommand("101", "500", 50));

        assertEquals(1, page.messages().size());
        assertEquals("400", page.nextCursor());
        assertFalse(page.fullySynced());
        verify(client, times(1)).send(argThat((TdApi.GetChatHistory r) -> r.onlyLocal && r.fromMessageId == 500L));
        verify(client, times(1)).send(argThat((TdApi.GetChatHistory r) -> !r.onlyLocal && r.limit == 100));
    }

    @Test
    void loadHistoryPage_remoteEmpty_setsFullySyncedTrue() {
        TdApi.Messages empty = new TdApi.Messages();
        empty.messages = new TdApi.Message[0];
        when(client.send(any(TdApi.GetChatHistory.class))).thenReturn(CompletableFuture.completedFuture(empty));

        HistoryPageResult page = connector.loadHistoryBefore(account, new LoadHistoryCommand("101", "400", 50));

        assertTrue(page.messages().isEmpty());
        assertTrue(page.fullySynced());
        assertEquals(HistoryPageResult.Status.SUCCESS, page.status());
    }

    @Test
    void loadHistoryPage_remote429_recordsRateLimitAndBlocksNextCall() {
        TdApi.Messages empty = new TdApi.Messages();
        empty.messages = new TdApi.Message[0];

        when(client.send(any(TdApi.GetChatHistory.class))).thenAnswer(inv -> {
            TdApi.GetChatHistory req = inv.getArgument(0);
            if (req.onlyLocal) {
                return CompletableFuture.completedFuture(empty);
            }
            return CompletableFuture.failedFuture(new RuntimeException("429 Too Many Requests: retry after 120"));
        });

        HistoryPageResult first = connector.loadHistoryBefore(account, new LoadHistoryCommand("101", "400", 50));
        assertEquals(HistoryPageResult.Status.RATE_LIMITED, first.status());
        assertNotNull(first.rateLimitUntil());
        assertFalse(first.fullySynced());

        HistoryPageResult second = connector.loadHistoryBefore(account, new LoadHistoryCommand("101", "400", 50));
        assertEquals(HistoryPageResult.Status.RATE_LIMITED, second.status());
        verify(client, times(1)).send(argThat((TdApi.GetChatHistory r) -> !r.onlyLocal));
    }

    @Test
    void loadHistoryPage_uncachedVoiceAttachment_downloadsFileAndAttachesToDto() {
        TdApi.Message m1 = new TdApi.Message();
        m1.id = 600L;
        m1.date = 1_700_000_000;
        TdApi.Messages local = new TdApi.Messages();
        local.messages = new TdApi.Message[]{m1};

        TdApi.File remoteFile = new TdApi.File();
        remoteFile.id = 77;
        remoteFile.size = 12345;
        remoteFile.local = new TdApi.LocalFile();
        remoteFile.local.isDownloadingCompleted = false;

        TdApi.File downloadedFile = new TdApi.File();
        downloadedFile.id = 77;
        downloadedFile.local = new TdApi.LocalFile();
        downloadedFile.local.isDownloadingCompleted = true;
        downloadedFile.local.path = "C:/tdlib-cache/voice_600.ogg";

        when(client.send(any(TdApi.GetChatHistory.class))).thenReturn(CompletableFuture.completedFuture(local));
        when(client.send(any(TdApi.DownloadFile.class))).thenReturn(CompletableFuture.completedFuture(downloadedFile));
        when(mapper.extractTdContent(m1)).thenReturn(
                new TelegramMapper.ExtractedTdContent("", remoteFile, "voice_600.ogg", "audio/ogg"));
        when(mapper.toExternalMessage(eq(client), eq(m1), any(), anyList())).thenAnswer(inv -> {
            List<ExternalAttachmentDto> atts = inv.getArgument(3);
            return new ExternalMessageDto("600", "u1", "User", null, "", MessageDirection.INCOMING,
                    java.time.Instant.ofEpochSecond(1_700_000_000L), null, null, null, null, atts);
        });

        HistoryPageResult page = connector.loadHistoryBefore(account, new LoadHistoryCommand("101", null, 50));

        assertEquals(1, page.messages().size());
        assertEquals(1, page.messages().get(0).attachments().size());
        assertEquals(Path.of("C:/tdlib-cache/voice_600.ogg"), page.messages().get(0).attachments().get(0).tempFilePath());
        assertEquals("voice_600.ogg", page.messages().get(0).attachments().get(0).fileName());
        verify(client).send(argThat((TdApi.Function<?> f) ->
                f instanceof TdApi.DownloadFile r && r.fileId == 77 && r.synchronous));
    }

    @Test
    void loadHistoryPage_cachedPhotoAttachment_usesLocalPathWithoutDownloadCall() {
        TdApi.Message m1 = new TdApi.Message();
        m1.id = 601L;
        m1.date = 1_700_000_000;
        TdApi.Messages local = new TdApi.Messages();
        local.messages = new TdApi.Message[]{m1};

        TdApi.File cachedFile = new TdApi.File();
        cachedFile.id = 88;
        cachedFile.local = new TdApi.LocalFile();
        cachedFile.local.isDownloadingCompleted = true;
        cachedFile.local.path = "C:/tdlib-cache/photo_601.jpg";

        when(client.send(any(TdApi.GetChatHistory.class))).thenReturn(CompletableFuture.completedFuture(local));
        when(mapper.extractTdContent(m1)).thenReturn(
                new TelegramMapper.ExtractedTdContent("", cachedFile, "photo_601.jpg", "image/jpeg"));
        when(mapper.toExternalMessage(eq(client), eq(m1), any(), anyList())).thenAnswer(inv -> {
            List<ExternalAttachmentDto> atts = inv.getArgument(3);
            return new ExternalMessageDto("601", "u1", "User", null, "", MessageDirection.INCOMING,
                    java.time.Instant.ofEpochSecond(1_700_000_000L), null, null, null, null, atts);
        });

        HistoryPageResult page = connector.loadHistoryBefore(account, new LoadHistoryCommand("101", null, 50));

        assertEquals(1, page.messages().size());
        assertEquals(1, page.messages().get(0).attachments().size());
        assertEquals(Path.of("C:/tdlib-cache/photo_601.jpg"), page.messages().get(0).attachments().get(0).tempFilePath());
        verify(client, never()).send(any(TdApi.DownloadFile.class));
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
