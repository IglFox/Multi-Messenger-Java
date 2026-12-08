package ru.net.messenger.connector.email;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.service.CryptoService;

import java.util.Date;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EmailConnectorTest {

    @Mock CryptoService cryptoService;
    @Mock EmailTransport transport;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private EmailConnector connector;
    private ConnectorAccountContext account;

    @BeforeEach
    void setUp() {
        connector = new EmailConnector(cryptoService, objectMapper, transport, new EmailMapper());
        account = new ConnectorAccountContext(
                20L, 2L, ProviderType.EMAIL, "Mail", "enc", null, null);
        when(cryptoService.decrypt(eq("enc"), eq("user:2:EMAIL")))
                .thenReturn("{\"email\":\"me@example.com\",\"imapHost\":\"imap.example.com\",\"imapPort\":993,\"smtpHost\":\"smtp.example.com\",\"smtpPort\":465,\"appPassword\":\"secret\"}");
    }

    @Test
    void syncChatsGroupsBySenderAndSkipsSelf() throws Exception {
        Session session = Session.getInstance(new Properties());
        MimeMessage fromSelf = new MimeMessage(session);
        fromSelf.setFrom(new InternetAddress("me@example.com"));
        fromSelf.setSentDate(new Date());

        MimeMessage fromAlice = new MimeMessage(session);
        fromAlice.setFrom(new InternetAddress("alice@example.com", "Alice"));
        fromAlice.setSentDate(new Date(1700000000000L));

        Store store = mock(Store.class);
        Folder inbox = mock(Folder.class);
        when(transport.connectImap(any())).thenReturn(store);
        when(store.getFolder("INBOX")).thenReturn(inbox);
        when(inbox.getMessageCount()).thenReturn(2);
        when(inbox.getMessages(1, 2)).thenReturn(new Message[]{fromSelf, fromAlice});

        List<ExternalChatDto> chats = connector.syncChats(account);

        assertEquals(1, chats.size());
        assertEquals("alice@example.com", chats.get(0).externalChatId());
        assertEquals("Alice <alice@example.com>", chats.get(0).title());
    }

    @Test
    void sendMessageBuildsReplyHeadersAndSendsViaTransport() throws Exception {
        Session session = Session.getInstance(new Properties());
        when(transport.createSmtpSession(any())).thenReturn(session);

        String messageId = connector.sendMessage(account, "alice@example.com", "Topic", "Body text", "<orig-1@example.com>");

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(transport).send(captor.capture());
        MimeMessage sent = captor.getValue();
        assertEquals("Re: Topic", sent.getSubject());
        assertEquals("<orig-1@example.com>", sent.getHeader("In-Reply-To")[0]);
        assertEquals("<orig-1@example.com>", sent.getHeader("References")[0]);
        assertNotNull(messageId);
    }
}
