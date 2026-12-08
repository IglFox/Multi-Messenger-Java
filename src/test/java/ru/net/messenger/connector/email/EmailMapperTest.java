package ru.net.messenger.connector.email;

import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.domain.enums.ChatType;

import java.time.Instant;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class EmailMapperTest {

    private final EmailMapper mapper = new EmailMapper();

    @Test
    void sanitizeAndCleanPlainTextRemoveScriptsAndExtraWhitespace() {
        assertEquals("<p>Hello</p>", mapper.sanitizeEmailHtml("<script>alert(1)</script><p>Hello</p>"));
        assertEquals("Line 1\n\nLine 2", mapper.cleanPlainText("  Line 1  \r\n\r\n\r\n\tLine 2\u00A0"));
    }

    @Test
    void toExternalChatFormatsPersonalNameAndLowercasesEmail() throws Exception {
        InternetAddress addr = new InternetAddress("Alice@Example.COM", "Alice Smith", "UTF-8");
        Instant now = Instant.parse("2026-01-01T12:00:00Z");

        ExternalChatDto chat = mapper.toExternalChat(addr, now);

        assertEquals("alice@example.com", chat.externalChatId());
        assertEquals(ChatType.EMAIL_THREAD, chat.type());
        assertEquals("Alice Smith <alice@example.com>", chat.title());
        assertEquals(now, chat.lastMessageAt());
    }

    @Test
    void findMatchedRecipientsMatchesCaseInsensitivelyWithoutDuplicates() throws Exception {
        Session session = Session.getInstance(new Properties());
        MimeMessage msg = new MimeMessage(session);
        msg.setRecipients(Message.RecipientType.TO, InternetAddress.parse("Alice@Example.com, bob@example.com, alice@example.com"));

        var matched = mapper.findMatchedRecipients(msg, Set.of("alice@example.com", "charlie@example.com"));

        assertEquals(1, matched.size());
        assertEquals("alice@example.com", matched.get(0));
    }
}
