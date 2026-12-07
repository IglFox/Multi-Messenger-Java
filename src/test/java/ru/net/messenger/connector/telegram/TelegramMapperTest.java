package ru.net.messenger.connector.telegram;

import it.tdlight.client.SimpleTelegramClient;
import it.tdlight.jni.TdApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.net.messenger.connector.MessengerConnector.ExternalMessage;
import ru.net.messenger.connector.telegram.TelegramMapper.ExtractedTdContent;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.service.FileService;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TelegramMapperTest {

    @Mock SimpleTelegramClient client;
    @Mock FileService fileService;

    private TelegramMapper mapper;

    @BeforeEach
    void setup() {
        mapper = new TelegramMapper();
    }

    @Test
    void copyCachedAvatar_completedLocalFile_copiesWithoutNetworkCall() {
        TdApi.File file = localFile(10, true, "/tmp/tg/avatar.jpg");
        when(fileService.copyAvatarFile("tg-1", Path.of("/tmp/tg/avatar.jpg"))).thenReturn("avatars/tg-1.jpg");

        String result = mapper.copyCachedAvatar(file, "tg-1", fileService);

        assertEquals("avatars/tg-1.jpg", result);
        verify(fileService).copyAvatarFile("tg-1", Path.of("/tmp/tg/avatar.jpg"));
    }

    @Test
    void copyCachedAvatar_notDownloadedOrNull_returnsNull() {
        assertNull(mapper.copyCachedAvatar(null, "tg-1", fileService));
        assertNull(mapper.copyCachedAvatar(localFile(10, false, "/tmp/tg/avatar.jpg"), "tg-1", fileService));
        assertNull(mapper.copyCachedAvatar(localFile(10, true, "  "), "tg-1", fileService));
        verifyNoInteractions(fileService);
    }

    @Test
    void downloadAvatar_alreadyCached_skipsTdLibDownload() {
        TdApi.File cached = localFile(10, true, "/tmp/tg/cached.jpg");
        when(fileService.copyAvatarFile("tg-1", Path.of("/tmp/tg/cached.jpg"))).thenReturn("avatars/tg-1.jpg");

        String result = mapper.downloadAvatar(client, cached, "tg-1", fileService);

        assertEquals("avatars/tg-1.jpg", result);
        verifyNoInteractions(client);
    }

    @Test
    void downloadAvatar_uncached_downloadsAndCopies() {
        TdApi.File uncached = localFile(10, false, "");
        TdApi.File downloaded = localFile(10, true, "/tmp/tg/dl.jpg");
        when(client.send(any(TdApi.DownloadFile.class))).thenReturn(CompletableFuture.completedFuture(downloaded));
        when(fileService.copyAvatarFile("tg-1", Path.of("/tmp/tg/dl.jpg"))).thenReturn("avatars/tg-1.jpg");

        String result = mapper.downloadAvatar(client, uncached, "tg-1", fileService);

        assertEquals("avatars/tg-1.jpg", result);
        verify(client).send(any(TdApi.DownloadFile.class));
    }

    @Test
    void downloadAvatar_floodWait_throwsIllegalStateException() {
        TdApi.File uncached = localFile(10, false, "");
        CompletableFuture<TdApi.File> failed = CompletableFuture.failedFuture(
                new RuntimeException("Error : 420 : FLOOD_WAIT_60")
        );
        when(client.send(any(TdApi.DownloadFile.class))).thenReturn(failed);

        assertThrows(IllegalStateException.class,
                () -> mapper.downloadAvatar(client, uncached, "tg-1", fileService));
    }

    @Test
    void downloadAvatar_timeout_throwsIllegalStateException() {
        TdApi.File uncached = localFile(10, false, "");
        CompletableFuture<TdApi.File> failed = CompletableFuture.failedFuture(new TimeoutException("5s elapsed"));
        when(client.send(any(TdApi.DownloadFile.class))).thenReturn(failed);

        assertThrows(IllegalStateException.class,
                () -> mapper.downloadAvatar(client, uncached, "tg-1", fileService));
    }

    @Test
    void extractTdContent_parsesTextPhotoDocumentVoiceAndUnsupported() {
        TdApi.Message textMsg = new TdApi.Message();
        textMsg.id = 1L;
        TdApi.MessageText text = new TdApi.MessageText();
        text.text = new TdApi.FormattedText("hello", null);
        textMsg.content = text;
        ExtractedTdContent extractedText = mapper.extractTdContent(textMsg);
        assertNotNull(extractedText);
        assertEquals("hello", extractedText.text());
        assertNull(extractedText.file());

        TdApi.Message photoMsg = new TdApi.Message();
        photoMsg.id = 2L;
        TdApi.MessagePhoto photo = new TdApi.MessagePhoto();
        photo.caption = new TdApi.FormattedText("pic", null);
        TdApi.PhotoSize size = new TdApi.PhotoSize();
        size.photo = localFile(20, false, "");
        photo.photo = new TdApi.Photo();
        photo.photo.sizes = new TdApi.PhotoSize[]{size};
        photoMsg.content = photo;
        ExtractedTdContent extractedPhoto = mapper.extractTdContent(photoMsg);
        assertNotNull(extractedPhoto);
        assertEquals("pic", extractedPhoto.text());
        assertEquals("photo_2.jpg", extractedPhoto.fileName());
        assertEquals("image/jpeg", extractedPhoto.mimeType());

        TdApi.Message docMsg = new TdApi.Message();
        docMsg.id = 3L;
        TdApi.MessageDocument doc = new TdApi.MessageDocument();
        doc.document = new TdApi.Document();
        doc.document.fileName = "report.pdf";
        doc.document.mimeType = "application/pdf";
        doc.document.document = localFile(30, false, "");
        docMsg.content = doc;
        ExtractedTdContent extractedDoc = mapper.extractTdContent(docMsg);
        assertNotNull(extractedDoc);
        assertEquals("report.pdf", extractedDoc.fileName());
        assertEquals("application/pdf", extractedDoc.mimeType());

        TdApi.Message unsupported = new TdApi.Message();
        unsupported.id = 4L;
        unsupported.content = new TdApi.MessageChatDeleteMember();
        assertNull(mapper.extractTdContent(unsupported));
    }

    @Test
    void toExternalMessage_mapsDirectionSenderAndReply() {
        TdApi.Message msg = new TdApi.Message();
        msg.id = 99L;
        msg.date = 1_700_000_000;
        msg.isOutgoing = true;
        TdApi.MessageSenderUser sender = new TdApi.MessageSenderUser();
        sender.userId = 42L;
        msg.senderId = sender;
        TdApi.MessageReplyToMessage reply = new TdApi.MessageReplyToMessage();
        reply.messageId = 88L;
        msg.replyTo = reply;

        TdApi.User user = new TdApi.User();
        user.id = 42L;
        user.firstName = "Ivan";
        user.lastName = "Petrov";
        when(client.send(any(TdApi.GetUser.class))).thenReturn(CompletableFuture.completedFuture(user));

        ExternalMessage ext = mapper.toExternalMessage(client, msg, new ExtractedTdContent("hi", null, null, null));

        assertEquals("99", ext.externalMessageId());
        assertEquals("42", ext.senderExternalId());
        assertEquals("Ivan Petrov", ext.senderName());
        assertEquals("hi", ext.body());
        assertEquals(MessageDirection.OUTGOING, ext.direction());
        assertEquals("88", ext.replyToExternalId());
    }

    private static TdApi.File localFile(int id, boolean completed, String path) {
        TdApi.File file = new TdApi.File();
        file.id = id;
        file.local = new TdApi.LocalFile();
        file.local.isDownloadingCompleted = completed;
        file.local.path = path;
        return file;
    }
}
