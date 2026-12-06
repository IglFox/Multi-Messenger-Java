package ru.net.messenger.connector;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Address;
import jakarta.mail.Authenticator;
import jakarta.mail.BodyPart;
import jakarta.mail.FetchProfile;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.Transport;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.service.CryptoService;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * Коннектор личных почтовых ящиков на базе Jakarta Mail (IMAP для чтения, SMTP для отправки).
 * Письма группируются по email-адресу собеседника в диалоги типа EMAIL_THREAD.
 */
@Component
public class EmailConnector extends AbstractMessengerConnector {

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final List<String> SENT_FOLDER_CANDIDATES = List.of(
            "Sent",
            "Sent Items",
            "Sent Messages",
            "[Gmail]/Sent Mail",
            "INBOX.Sent",
            "Отправленные"
    );
    private static final Pattern STYLE_SCRIPT_PATTERN = Pattern.compile(
            "<(style|script)[^>]*>.*?</\\1>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern BLOCK_BREAK_PATTERN = Pattern.compile(
            "<(?:br\\s*/?|/p|/div|/tr|/li|/h[1-6])>",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern MULTI_NEWLINE_PATTERN = Pattern.compile("\\n{3,}");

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
        validateHostAndPort(creds.imapHost(), creds.imapPort(), "IMAP");
        validateHostAndPort(creds.smtpHost(), creds.smtpPort(), "SMTP");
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
            FetchProfile fp = new FetchProfile();
            fp.add(FetchProfile.Item.ENVELOPE);
            inbox.fetch(messages, fp);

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
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw providerError("Failed to sync email threads", e);
        }
    }

    @Override
    public List<ExternalMessage> fetchMessages(ConnectedAccount account, String externalChatId, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        try (Store store = connectImap(creds)) {
            Map<String, ExternalMessage> collected = new LinkedHashMap<>();

            try (Folder inbox = store.getFolder("INBOX")) {
                collectFolderMessages(inbox, creds, externalChatId, false, collected);
            }

            collectSentMessagesSafe(store, creds, externalChatId, collected);

            return collected.values().stream()
                    .sorted(Comparator.comparing(ExternalMessage::sentAt).reversed())
                    .limit(limit)
                    .toList();
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw providerError("Failed to fetch email messages", e);
        }
    }

    private void collectSentMessagesSafe(
            Store store,
            EmailCredentials creds,
            String externalChatId,
            Map<String, ExternalMessage> collected
    ) {
        try (Folder sent = findSentFolder(store)) {
            if (sent != null) {
                collectFolderMessages(sent, creds, externalChatId, true, collected);
            }
        } catch (Exception ignored) {
            // Sent folder is optional and may not exist or be readable on all IMAP providers
        }
    }

    private Folder findSentFolder(Store store) throws MessagingException {
        for (String candidate : SENT_FOLDER_CANDIDATES) {
            Folder folder = store.getFolder(candidate);
            if (folder != null && folder.exists()) {
                return folder;
            }
        }
        return null;
    }

    private void collectFolderMessages(
            Folder folder,
            EmailCredentials creds,
            String externalChatId,
            boolean outgoingFolder,
            Map<String, ExternalMessage> collected
    ) throws MessagingException {
        folder.open(Folder.READ_ONLY);
        int total = folder.getMessageCount();
        if (total == 0) {
            return;
        }

        int start = Math.max(1, total - 49);
        Message[] messages = folder.getMessages(start, total);
        FetchProfile fp = new FetchProfile();
        fp.add(FetchProfile.Item.ENVELOPE);
        fp.add(FetchProfile.Item.CONTENT_INFO);
        fp.add("Message-ID");
        fp.add("In-Reply-To");
        if (folder instanceof UIDFolder) {
            fp.add(UIDFolder.FetchProfileItem.UID);
        }
        folder.fetch(messages, fp);

        for (int i = messages.length - 1; i >= 0; i--) {
            Message msg = messages[i];
            InternetAddress sender = extractFirstAddress(msg.getFrom());
            if (outgoingFolder) {
                if (!hasRecipient(msg, externalChatId)) {
                    continue;
                }
            } else {
                if (sender == null || !externalChatId.equalsIgnoreCase(sender.getAddress())) {
                    continue;
                }
            }

            String extId = resolveExternalMessageId(folder, msg);
            String[] inReplyTo = msg.getHeader("In-Reply-To");
            String replyToExtId = (inReplyTo != null && inReplyTo.length > 0 && !inReplyTo[0].isBlank())
                    ? inReplyTo[0].trim()
                    : null;
            Instant sentAt = msg.getSentDate() != null ? msg.getSentDate().toInstant() : Instant.now();

            String senderId = outgoingFolder
                    ? creds.email()
                    : sender.getAddress();
            String senderName = sender != null ? sender.getPersonal() : null;

            collected.putIfAbsent(extId, new ExternalMessage(
                    extId,
                    senderId,
                    senderName,
                    msg.getSubject(),
                    extractText(msg),
                    outgoingFolder ? MessageDirection.OUTGOING : MessageDirection.INCOMING,
                    sentAt,
                    replyToExtId,
                    null,
                    null
            ));
        }
    }

    private boolean hasRecipient(Message msg, String externalChatId) throws MessagingException {
        Address[] recipients = msg.getAllRecipients();
        if (recipients == null) {
            return false;
        }
        for (Address addr : recipients) {
            if (addr instanceof InternetAddress ia && externalChatId.equalsIgnoreCase(ia.getAddress())) {
                return true;
            }
        }
        return false;
    }

    private String resolveExternalMessageId(Folder folder, Message msg) throws MessagingException {
        String[] msgIds = msg.getHeader("Message-ID");
        if (msgIds != null && msgIds.length > 0 && msgIds[0] != null && !msgIds[0].isBlank()) {
            return msgIds[0].trim();
        }
        String folderKey = folder.getFullName().toLowerCase().replaceAll("[^a-z0-9._-]", "_");
        if (folder instanceof UIDFolder uidFolder) {
            return "imap-" + folderKey + "-uid-" + uidFolder.getUID(msg);
        }
        return "imap-" + folderKey + "-" + msg.getMessageNumber();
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
        validateHostAndPort(creds.smtpHost(), creds.smtpPort(), "SMTP");

        Properties props = new Properties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.host", creds.smtpHost().trim());
        props.put("mail.smtp.port", String.valueOf(creds.smtpPort()));
        props.put("mail.smtp.connectiontimeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.smtp.timeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.smtp.ssl.checkserveridentity", "true");

        if (creds.smtpPort() == 465) {
            props.put("mail.smtp.ssl.enable", "true");
        } else {
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.starttls.required", "true");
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
        validateHostAndPort(creds.imapHost(), creds.imapPort(), "IMAP");
        String host = creds.imapHost().trim();

        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        props.put("mail.imaps.host", host);
        props.put("mail.imaps.port", String.valueOf(creds.imapPort()));
        props.put("mail.imaps.connectiontimeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.imaps.timeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.imaps.ssl.checkserveridentity", "true");

        Session session = Session.getInstance(props);
        Store store = session.getStore("imaps");
        store.connect(host, creds.imapPort(), creds.email(), creds.appPassword());
        return store;
    }

    /**
     * Защита от SSRF: проверяет диапазон порта и блокирует приватные, loopback,
     * link-local (включая cloud metadata 169.254.169.254) и multicast-адреса.
     */
    private void validateHostAndPort(String host, int port, String protocolLabel) {
        if (port < 1 || port > 65535) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    protocolLabel + " port must be between 1 and 65535"
            );
        }
        if (host == null || host.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    protocolLabel + " host must not be blank"
            );
        }
        String trimmedHost = host.trim();
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(trimmedHost);
        } catch (UnknownHostException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unable to resolve " + protocolLabel + " host: " + trimmedHost,
                    e
            );
        }
        if (addresses.length == 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unable to resolve " + protocolLabel + " host: " + trimmedHost
            );
        }
        for (InetAddress address : addresses) {
            if (isDisallowedAddress(address)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        protocolLabel + " host resolves to a disallowed private or internal address"
                );
            }
        }
    }

    private boolean isDisallowedAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            // 100.64.0.0/10 (Carrier-grade NAT)
            if (first == 100 && (second >= 64 && second <= 127)) {
                return true;
            }
            // 0.0.0.0/8 ("this" network)
            if (first == 0) {
                return true;
            }
        } else if (bytes.length == 16) {
            // fc00::/7 (IPv6 Unique Local Addresses)
            if ((bytes[0] & 0xFE) == 0xFC) {
                return true;
            }
        }
        return false;
    }

    private InternetAddress extractFirstAddress(Address[] addresses) {
        if (addresses != null && addresses.length > 0 && addresses[0] instanceof InternetAddress ia) {
            return ia;
        }
        return null;
    }

    private String extractText(Message msg) {
        try {
            ExtractedBody acc = new ExtractedBody();
            extractContent(msg, acc);
            if (acc.plainText != null && !acc.plainText.isBlank()) {
                return acc.plainText.trim();
            }
            if (acc.htmlText != null && !acc.htmlText.isBlank()) {
                return stripHtml(acc.htmlText);
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private void extractContent(Part part, ExtractedBody acc) throws Exception {
        if (Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition())) {
            return;
        }
        if (part.isMimeType("text/plain")) {
            if (acc.plainText == null && part.getContent() instanceof String s && !s.isBlank()) {
                acc.plainText = s;
            }
            return;
        }
        if (part.isMimeType("text/html")) {
            if (acc.htmlText == null && part.getContent() instanceof String s && !s.isBlank()) {
                acc.htmlText = s;
            }
            return;
        }
        Object content = part.getContent();
        if (content instanceof Multipart mp) {
            for (int i = 0; i < mp.getCount(); i++) {
                BodyPart bodyPart = mp.getBodyPart(i);
                extractContent(bodyPart, acc);
                if (acc.plainText != null && !acc.plainText.isBlank()) {
                    return;
                }
            }
        }
    }

    private String stripHtml(String html) {
        String text = STYLE_SCRIPT_PATTERN.matcher(html).replaceAll("");
        text = BLOCK_BREAK_PATTERN.matcher(text).replaceAll("\n");
        text = HTML_TAG_PATTERN.matcher(text).replaceAll("");
        text = text.replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'");
        return MULTI_NEWLINE_PATTERN.matcher(text).replaceAll("\n\n").trim();
    }

    private static final class ExtractedBody {
        String plainText;
        String htmlText;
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
