package ru.net.messenger.connector;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Address;
import jakarta.mail.Authenticator;
import jakarta.mail.BodyPart;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.springframework.stereotype.Component;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.service.CryptoService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Коннектор личных почтовых ящиков на базе Jakarta Mail (IMAP для чтения, SMTP для отправки).
 * Письма группируются по email-адресу собеседника в диалоги типа EMAIL_THREAD.
 */
@Component
public class EmailConnector extends AbstractMessengerConnector {

    public EmailConnector(CryptoService cryptoService, ObjectMapper objectMapper) {
        super(cryptoService, objectMapper);
    }

    @Override
    public ProviderType provider() {
        return ProviderType.EMAIL;
    }

    @Override
    public void verifyConnection(ConnectedAccount account) {
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        try (Store store = connectImap(creds)) {
            if (!store.isConnected()) {
                throw providerError("IMAP connection failed");
            }
        } catch (MessagingException e) {
            throw providerError("Failed to connect to IMAP server: " + e.getMessage(), e);
        }
    }

    @Override
    public List<ExternalChat> syncChats(ConnectedAccount account) {
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        try (Store store = connectImap(creds);
             Folder inbox = store.getFolder("INBOX")) {

            inbox.open(Folder.READ_ONLY);
            int total = inbox.getMessageCount();
            if (total == 0) {
                return List.of();
            }

            int start = Math.max(1, total - 29);
            Message[] messages = inbox.getMessages(start, total);
            Map<String, ExternalChat> threads = new LinkedHashMap<>();

            for (int i = messages.length - 1; i >= 0; i--) {
                Message msg = messages[i];
                InternetAddress sender = extractFirstAddress(msg.getFrom());
                if (sender == null || sender.getAddress() == null) {
                    continue;
                }
                String email = sender.getAddress().toLowerCase();
                if (email.equalsIgnoreCase(creds.email())) {
                    continue;
                }
                String title = sender.getPersonal() != null && !sender.getPersonal().isBlank()
                        ? sender.getPersonal() + " <" + email + ">"
                        : email;
                Instant sentAt = msg.getSentDate() != null ? msg.getSentDate().toInstant() : Instant.now();

                threads.putIfAbsent(email, new ExternalChat(email, ChatType.EMAIL_THREAD, title, sentAt));
            }
            return new ArrayList<>(threads.values());
        } catch (Exception e) {
            throw providerError("Failed to sync email threads", e);
        }
    }

    @Override
    public List<ExternalMessage> fetchMessages(ConnectedAccount account, String externalChatId, int limit) {
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        try (Store store = connectImap(creds);
             Folder inbox = store.getFolder("INBOX")) {

            inbox.open(Folder.READ_ONLY);
            int total = inbox.getMessageCount();
            if (total == 0) {
                return List.of();
            }

            int start = Math.max(1, total - 49);
            Message[] messages = inbox.getMessages(start, total);
            List<ExternalMessage> result = new ArrayList<>();

            for (int i = messages.length - 1; i >= 0 && result.size() < limit; i--) {
                Message msg = messages[i];
                InternetAddress sender = extractFirstAddress(msg.getFrom());
                if (sender == null || !externalChatId.equalsIgnoreCase(sender.getAddress())) {
                    continue;
                }
                String[] msgIds = msg.getHeader("Message-ID");
                String extId = (msgIds != null && msgIds.length > 0) ? msgIds[0] : "imap-" + msg.getMessageNumber();
                String[] inReplyTo = msg.getHeader("In-Reply-To");
                String replyToExtId = (inReplyTo != null && inReplyTo.length > 0) ? inReplyTo[0] : null;
                Instant sentAt = msg.getSentDate() != null ? msg.getSentDate().toInstant() : Instant.now();
                result.add(new ExternalMessage(
                        extId,
                        sender.getAddress(),
                        sender.getPersonal(),
                        msg.getSubject(),
                        extractText(msg),
                        MessageDirection.INCOMING,
                        sentAt,
                        replyToExtId,
                        null,
                        null
                ));
            }
            return result;
        } catch (Exception e) {
            throw providerError("Failed to fetch email messages", e);
        }
    }

    @Override
    public String sendMessage(
            ConnectedAccount account,
            String externalChatId,
            String subject,
            String body,
            String replyToExternalId
    ) {
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        Properties props = new Properties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.host", creds.smtpHost());
        props.put("mail.smtp.port", String.valueOf(creds.smtpPort()));
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "10000");

        if (creds.smtpPort() == 465) {
            props.put("mail.smtp.ssl.enable", "true");
        } else {
            props.put("mail.smtp.starttls.enable", "true");
        }

        Session session = Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(creds.email(), creds.appPassword());
            }
        });

        try {
            MimeMessage mime = new MimeMessage(session);
            mime.setFrom(new InternetAddress(creds.email()));
            mime.setRecipients(Message.RecipientType.TO, InternetAddress.parse(externalChatId));

            String finalSubject = (subject != null && !subject.isBlank()) ? subject : "Сообщение из Multi-Messenger";
            if (replyToExternalId != null && !replyToExternalId.isBlank()) {
                mime.setHeader("In-Reply-To", replyToExternalId);
                mime.setHeader("References", replyToExternalId);
                if (!finalSubject.toLowerCase().startsWith("re:")) {
                    finalSubject = "Re: " + finalSubject;
                }
            }
            mime.setSubject(finalSubject, "UTF-8");
            mime.setText(body != null ? body : "", "UTF-8");
            mime.saveChanges();

            Transport.send(mime);
            return mime.getMessageID();
        } catch (MessagingException e) {
            throw providerError("Failed to send email via SMTP: " + e.getMessage(), e);
        }
    }

    private Store connectImap(EmailCredentials creds) throws MessagingException {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        props.put("mail.imaps.host", creds.imapHost());
        props.put("mail.imaps.port", String.valueOf(creds.imapPort()));
        props.put("mail.imaps.connectiontimeout", "10000");
        props.put("mail.imaps.timeout", "10000");

        Session session = Session.getInstance(props);
        Store store = session.getStore("imaps");
        store.connect(creds.imapHost(), creds.imapPort(), creds.email(), creds.appPassword());
        return store;
    }

    private InternetAddress extractFirstAddress(Address[] addresses) {
        if (addresses != null && addresses.length > 0 && addresses[0] instanceof InternetAddress ia) {
            return ia;
        }
        return null;
    }

    private String extractText(Message msg) {
        try {
            Object content = msg.getContent();
            if (content instanceof String s) {
                return s;
            }
            if (content instanceof Multipart mp) {
                for (int i = 0; i < mp.getCount(); i++) {
                    BodyPart part = mp.getBodyPart(i);
                    if (part.isMimeType("text/plain") && part.getContent() instanceof String s) {
                        return s;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    public record EmailCredentials(
            String email,
            String imapHost,
            int imapPort,
            String smtpHost,
            int smtpPort,
            String appPassword
    ) {
    }
}
