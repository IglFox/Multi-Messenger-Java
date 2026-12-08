package ru.net.messenger.connector.email;

import com.fasterxml.jackson.databind.ObjectMapper;
import ru.net.messenger.connector.AbstractMessengerConnector;
import ru.net.messenger.connector.ConnectorNetworkGuard;
import ru.net.messenger.connector.capability.HistoryLoader;
import ru.net.messenger.connector.capability.MessageSender;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.HistoryPageResult;
import ru.net.messenger.connector.model.LoadHistoryCommand;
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
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.internet.MimeUtility;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.service.CryptoService;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Коннектор личных почтовых ящиков на базе Jakarta Mail (IMAP для чтения, SMTP для отправки).
 * Письма группируются по email-адресу собеседника в диалоги типа EMAIL_THREAD.
 */
@Component
public class EmailConnector extends AbstractMessengerConnector implements MessageSender, HistoryLoader {

    private static final Logger log = LoggerFactory.getLogger(EmailConnector.class);
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final List<String> SENT_FOLDER_CANDIDATES = List.of(
            "Sent",
            "Sent Items",
            "Sent Messages",
            "[Gmail]/Sent Mail",
            "INBOX.Sent",
            "Отправленные"
    );
    private static final Pattern SCRIPT_TAG_PATTERN = Pattern.compile(
            "<script[^>]*>.*?</script>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern MULTI_NEWLINE_PATTERN = Pattern.compile("\\n{3,}");

    public EmailConnector(CryptoService cryptoService, ObjectMapper objectMapper) {
        super(cryptoService, objectMapper);
    }

    @Override
    public ProviderType providerType() {
        return ProviderType.EMAIL;
    }

    @Override
    public void verifyConnection(ConnectorAccountContext account) {
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        ConnectorNetworkGuard.validateHostAndPort(creds.imapHost(), creds.imapPort(), "IMAP");
        ConnectorNetworkGuard.validateHostAndPort(creds.smtpHost(), creds.smtpPort(), "SMTP");
        try (Store store = connectImap(creds)) {
            if (!store.isConnected()) {
                throw providerError("IMAP connection failed");
            }
        } catch (MessagingException e) {
            throw providerError("Failed to connect to IMAP server: " + e.getMessage(), e);
        }
    }

    @Override
    public List<ExternalChatDto> syncChats(ConnectorAccountContext account) {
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

            Map<String, ExternalChatDto> threads = new LinkedHashMap<>();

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

                threads.putIfAbsent(email, new ExternalChatDto(email, ChatType.EMAIL_THREAD, title, sentAt));
            }
            return new ArrayList<>(threads.values());
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw providerError("Failed to sync email threads", e);
        }
    }

    @Override
    public List<ExternalMessageDto> fetchMessages(ConnectorAccountContext account, String externalChatId, int limit) {
        if (limit <= 0 || externalChatId == null || externalChatId.isBlank()) {
            return List.of();
        }
        return fetchMessagesForChats(account, List.of(externalChatId), limit)
                .getOrDefault(externalChatId, List.of());
    }

    @Override
    public HistoryPageResult loadHistoryBefore(ConnectorAccountContext account, LoadHistoryCommand command) {
        if (command == null || command.limit() <= 0 || command.externalChatId() == null || command.externalChatId().isBlank()) {
            return HistoryPageResult.success(List.of(), command != null ? command.cursor() : null, true);
        }
        String targetLower = command.externalChatId().toLowerCase(Locale.ROOT);
        int batchSize = Math.clamp(command.limit(), 1, 50);
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        ConnectorNetworkGuard.validateHostAndPort(creds.imapHost(), creds.imapPort(), "IMAP");

        Long cursorUid = null;
        if (command.cursor() != null && !command.cursor().isBlank()) {
            try {
                cursorUid = Long.parseLong(command.cursor().trim());
            } catch (NumberFormatException ignored) {
            }
        }
        if (cursorUid != null && cursorUid <= 1L) {
            return HistoryPageResult.success(List.of(), command.cursor(), true);
        }

        try (Store store = connectImap(creds);
             Folder inbox = store.getFolder("INBOX")) {
            inbox.open(Folder.READ_ONLY);
            int total = inbox.getMessageCount();
            if (total == 0) {
                return HistoryPageResult.success(List.of(), command.cursor(), true);
            }

            Message[] messages;
            long nextMinUid = -1L;
            boolean reachedStart;

            if (inbox instanceof UIDFolder uidFolder) {
                long upperUid;
                if (cursorUid != null) {
                    upperUid = cursorUid - 1L;
                } else {
                    Message lastMsg = inbox.getMessage(total);
                    upperUid = uidFolder.getUID(lastMsg);
                }
                if (upperUid < 1L) {
                    return HistoryPageResult.success(List.of(), command.cursor(), true);
                }
                long lowerUid = Math.max(1L, upperUid - batchSize + 1L);
                messages = uidFolder.getMessagesByUID(lowerUid, upperUid);
                nextMinUid = lowerUid;
                reachedStart = lowerUid <= 1L;
            } else {
                return HistoryPageResult.success(List.of(), command.cursor(), true);
            }

            FetchProfile fp = new FetchProfile();
            fp.add(FetchProfile.Item.ENVELOPE);
            fp.add(FetchProfile.Item.CONTENT_INFO);
            fp.add("Message-ID");
            fp.add("In-Reply-To");
            if (inbox instanceof UIDFolder) {
                fp.add(UIDFolder.FetchProfileItem.UID);
            }
            inbox.fetch(messages, fp);

            List<ExternalMessageDto> result = new ArrayList<>();
            for (int i = messages.length - 1; i >= 0; i--) {
                Message msg = messages[i];
                long uid = uidFolder.getUID(msg);
                if (nextMinUid < 0 || uid < nextMinUid) {
                    nextMinUid = uid;
                }
                InternetAddress sender = extractFirstAddress(msg.getFrom());
                if (sender == null || sender.getAddress() == null) {
                    continue;
                }
                String senderLower = sender.getAddress().toLowerCase(Locale.ROOT);
                if (!targetLower.equals(senderLower)) {
                    continue;
                }
                String extId = resolveExternalMessageId(inbox, msg);
                String[] inReplyTo = msg.getHeader("In-Reply-To");
                String replyToExtId = (inReplyTo != null && inReplyTo.length > 0 && !inReplyTo[0].isBlank())
                        ? inReplyTo[0].trim()
                        : null;
                Instant sentAt = msg.getSentDate() != null ? msg.getSentDate().toInstant() : Instant.now();
                result.add(new ExternalMessageDto(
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
            String nextCursor = nextMinUid > 0 ? String.valueOf(nextMinUid) : command.cursor();
            return HistoryPageResult.success(result, nextCursor, reachedStart);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw providerError("Failed to load email history", e);
        }
    }

    @Override
    public Map<String, List<ExternalMessageDto>> fetchMessagesForChats(
            ConnectorAccountContext account,
            List<String> externalChatIds,
            int limitPerChat
    ) {
        Map<String, List<ExternalMessageDto>> result = new LinkedHashMap<>();
        if (limitPerChat <= 0 || externalChatIds == null || externalChatIds.isEmpty()) {
            return result;
        }

        Map<String, String> lowerToOriginal = new LinkedHashMap<>();
        Map<String, Map<String, ExternalMessageDto>> collectedByChat = new LinkedHashMap<>();
        for (String chatId : externalChatIds) {
            if (chatId != null && !chatId.isBlank()) {
                String lower = chatId.toLowerCase(Locale.ROOT);
                lowerToOriginal.putIfAbsent(lower, chatId);
                collectedByChat.putIfAbsent(lower, new LinkedHashMap<>());
            }
        }
        if (lowerToOriginal.isEmpty()) {
            return result;
        }

        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        log.info("Email fetchMessagesForChats started for {} ({} chats)", creds.email(), lowerToOriginal.size());
        try (Store store = connectImap(creds)) {
            try (Folder inbox = store.getFolder("INBOX")) {
                collectFolderMessages(inbox, creds, lowerToOriginal.keySet(), false, collectedByChat);
            }

            collectSentMessagesSafe(store, creds, lowerToOriginal.keySet(), collectedByChat);
            log.info("Email fetchMessagesForChats finished for {}", creds.email());

            for (Map.Entry<String, String> entry : lowerToOriginal.entrySet()) {
                List<ExternalMessageDto> sorted = collectedByChat.get(entry.getKey()).values().stream()
                        .sorted(Comparator.comparing(ExternalMessageDto::sentAt).reversed())
                        .limit(limitPerChat)
                        .toList();
                result.put(entry.getValue(), sorted);
            }
            return result;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw providerError("Failed to fetch email messages", e);
        }
    }

    private void collectSentMessagesSafe(
            Store store,
            EmailCredentials creds,
            Set<String> targetChatsLower,
            Map<String, Map<String, ExternalMessageDto>> collectedByChat
    ) {
        try (Folder sent = findSentFolder(store)) {
            if (sent != null) {
                collectFolderMessages(sent, creds, targetChatsLower, true, collectedByChat);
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
            Set<String> targetChatsLower,
            boolean outgoingFolder,
            Map<String, Map<String, ExternalMessageDto>> collectedByChat
    ) throws MessagingException {
        folder.open(Folder.READ_ONLY);
        int total = folder.getMessageCount();
        if (total == 0) {
            return;
        }

        int window = outgoingFolder ? 15 : 25;
        int start = Math.max(1, total - (window - 1));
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
            List<String> matchedChats;
            if (outgoingFolder) {
                matchedChats = findMatchedRecipients(msg, targetChatsLower);
                if (matchedChats.isEmpty()) {
                    continue;
                }
            } else {
                if (sender == null || sender.getAddress() == null) {
                    continue;
                }
                String senderLower = sender.getAddress().toLowerCase(Locale.ROOT);
                if (!targetChatsLower.contains(senderLower)) {
                    continue;
                }
                matchedChats = List.of(senderLower);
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
            String body = extractText(msg);
            String subject = msg.getSubject();

            ExternalMessageDto extMsg = new ExternalMessageDto(
                    extId,
                    senderId,
                    senderName,
                    subject,
                    body,
                    outgoingFolder ? MessageDirection.OUTGOING : MessageDirection.INCOMING,
                    sentAt,
                    replyToExtId,
                    null,
                    null
            );

            for (String chatLower : matchedChats) {
                Map<String, ExternalMessageDto> chatMap = collectedByChat.get(chatLower);
                if (chatMap != null) {
                    chatMap.putIfAbsent(extId, extMsg);
                }
            }
        }
    }

    private List<String> findMatchedRecipients(Message msg, Set<String> targetChatsLower) throws MessagingException {
        Address[] recipients = msg.getAllRecipients();
        if (recipients == null) {
            return List.of();
        }
        List<String> matched = new ArrayList<>();
        for (Address addr : recipients) {
            if (addr instanceof InternetAddress ia && ia.getAddress() != null) {
                String lower = ia.getAddress().toLowerCase(Locale.ROOT);
                if (targetChatsLower.contains(lower) && !matched.contains(lower)) {
                    matched.add(lower);
                }
            }
        }
        return matched;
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
            ConnectorAccountContext account,
            String externalChatId,
            String subject,
            String body,
            String replyToExternalId
    ) {
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        Session session = createSmtpSession(creds);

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

    @Override
    public String sendAttachment(
            ConnectorAccountContext account,
            String externalChatId,
            Path filePath,
            String fileName,
            String caption
    ) {
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        Session session = createSmtpSession(creds);

        try {
            MimeMessage mime = new MimeMessage(session);
            mime.setFrom(new InternetAddress(creds.email()));
            mime.setRecipients(Message.RecipientType.TO, InternetAddress.parse(externalChatId));
            mime.setSubject("Вложение из Multi-Messenger", "UTF-8");

            MimeBodyPart textPart = new MimeBodyPart();
            textPart.setText(caption != null ? caption : "", "UTF-8");

            MimeBodyPart filePart = new MimeBodyPart();
            filePart.attachFile(filePath.toFile());
            String resolvedName = (fileName != null && !fileName.isBlank())
                    ? fileName
                    : filePath.getFileName().toString();
            filePart.setFileName(MimeUtility.encodeText(resolvedName, "UTF-8", null));

            Multipart multipart = new MimeMultipart();
            multipart.addBodyPart(textPart);
            multipart.addBodyPart(filePart);

            mime.setContent(multipart);
            mime.saveChanges();
            Transport.send(mime);
            return mime.getMessageID();
        } catch (MessagingException | IOException e) {
            throw providerError("Failed to send email attachment via SMTP: " + e.getMessage(), e);
        }
    }

    private Session createSmtpSession(EmailCredentials creds) {
        ConnectorNetworkGuard.validateHostAndPort(creds.smtpHost(), creds.smtpPort(), "SMTP");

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

        return Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(creds.email(), creds.appPassword());
            }
        });
    }

    private Store connectImap(EmailCredentials creds) throws MessagingException {
        ConnectorNetworkGuard.validateHostAndPort(creds.imapHost(), creds.imapPort(), "IMAP");
        String host = creds.imapHost().trim();

        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        props.put("mail.imaps.host", host);
        props.put("mail.imaps.port", String.valueOf(creds.imapPort()));
        props.put("mail.imaps.connectiontimeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.imaps.timeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.imaps.writetimeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.imaps.fetchsize", "1048576");
        props.put("mail.imaps.ssl.checkserveridentity", "true");

        Session session = Session.getInstance(props);
        Store store = session.getStore("imaps");
        store.connect(host, creds.imapPort(), creds.email(), creds.appPassword());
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
            ExtractedBody acc = new ExtractedBody();
            extractContent(msg, acc);
            if (acc.htmlText != null && !acc.htmlText.isBlank()) {
                return sanitizeEmailHtml(acc.htmlText);
            }
            if (acc.plainText != null && !acc.plainText.isBlank()) {
                return cleanPlainText(acc.plainText);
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
                if (acc.htmlText != null && !acc.htmlText.isBlank()
                        && acc.plainText != null && !acc.plainText.isBlank()) {
                    return;
                }
            }
        }
    }

    private String sanitizeEmailHtml(String html) {
        return SCRIPT_TAG_PATTERN.matcher(html).replaceAll("").trim();
    }

    private String cleanPlainText(String raw) {
        String text = raw.replace("\r\n", "\n")
                .replace('\r', '\n')
                .replaceAll("[\\u200B-\\u200D\\uFEFF\\u00AD]", "")
                .replace('\u00A0', ' ')
                .replaceAll("(?m)^[ \\t]+|[ \\t]+$", "");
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
