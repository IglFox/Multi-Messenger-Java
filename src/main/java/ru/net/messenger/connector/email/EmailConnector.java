package ru.net.messenger.connector.email;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.FetchProfile;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.internet.MimeUtility;
import jakarta.mail.search.AndTerm;
import jakarta.mail.search.FlagTerm;
import jakarta.mail.search.FromStringTerm;
import jakarta.mail.search.HeaderTerm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.AbstractMessengerConnector;
import ru.net.messenger.connector.ConnectorNetworkGuard;
import ru.net.messenger.connector.capability.HistoryLoader;
import ru.net.messenger.connector.capability.MessageDeleter;
import ru.net.messenger.connector.capability.MessageSender;
import ru.net.messenger.connector.capability.ReadStateUpdater;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.HistoryPageResult;
import ru.net.messenger.connector.model.LoadHistoryCommand;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.service.CryptoService;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Коннектор личных почтовых ящиков на базе Jakarta Mail (IMAP для чтения, SMTP для отправки).
 * Письма группируются по email-адресу собеседника в диалоги типа EMAIL_THREAD.
 */
@Component
public class EmailConnector extends AbstractMessengerConnector
        implements MessageSender, MessageDeleter, ReadStateUpdater, HistoryLoader {

    private static final Logger log = LoggerFactory.getLogger(EmailConnector.class);
    private static final List<String> SENT_FOLDER_CANDIDATES = List.of(
            "Sent",
            "Sent Items",
            "Sent Messages",
            "[Gmail]/Sent Mail",
            "INBOX.Sent",
            "Отправленные"
    );

    private final EmailTransport transport;
    private final EmailMapper mapper;

    public EmailConnector(
            CryptoService cryptoService,
            ObjectMapper objectMapper,
            EmailTransport transport,
            EmailMapper mapper
    ) {
        super(cryptoService, objectMapper);
        this.transport = transport;
        this.mapper = mapper;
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
        try (Store store = transport.connectImap(creds)) {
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
        try (Store store = transport.connectImap(creds);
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
                InternetAddress sender = mapper.extractFirstAddress(msg.getFrom());
                if (sender == null || sender.getAddress() == null) {
                    continue;
                }
                String email = sender.getAddress().toLowerCase(Locale.ROOT);
                if (email.equalsIgnoreCase(creds.email())) {
                    continue;
                }
                Instant sentAt = msg.getSentDate() != null ? msg.getSentDate().toInstant() : Instant.now();
                threads.putIfAbsent(email, mapper.toExternalChat(sender, sentAt));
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

        Long cursorUid = parseCursorUid(command.cursor());
        if (cursorUid != null && cursorUid <= 1L) {
            return HistoryPageResult.success(List.of(), command.cursor(), true);
        }

        try (Store store = transport.connectImap(creds);
             Folder inbox = store.getFolder("INBOX")) {
            inbox.open(Folder.READ_ONLY);
            int total = inbox.getMessageCount();
            if (total == 0 || !(inbox instanceof UIDFolder uidFolder)) {
                return HistoryPageResult.success(List.of(), command.cursor(), true);
            }

            long upperUid = cursorUid != null
                    ? cursorUid - 1L
                    : uidFolder.getUID(inbox.getMessage(total));
            if (upperUid < 1L) {
                return HistoryPageResult.success(List.of(), command.cursor(), true);
            }

            Message[] matched = inbox.search(new FromStringTerm(command.externalChatId()));
            if (matched == null || matched.length == 0) {
                return HistoryPageResult.success(List.of(), command.cursor(), true);
            }

            FetchProfile uidProfile = new FetchProfile();
            uidProfile.add(UIDFolder.FetchProfileItem.UID);
            inbox.fetch(matched, uidProfile);

            List<Message> eligible = new ArrayList<>();
            for (Message msg : matched) {
                long uid = uidFolder.getUID(msg);
                if (uid >= 1L && uid <= upperUid) {
                    eligible.add(msg);
                }
            }
            if (eligible.isEmpty()) {
                return HistoryPageResult.success(List.of(), command.cursor(), true);
            }

            int startIdx = Math.max(0, eligible.size() - batchSize);
            boolean reachedStart = startIdx == 0;
            List<Message> page = eligible.subList(startIdx, eligible.size());
            Message[] pageArray = page.toArray(Message[]::new);
            fetchMessageMetadata(inbox, pageArray);

            long nextMinUid = -1L;
            List<ExternalMessageDto> result = new ArrayList<>();
            for (int i = pageArray.length - 1; i >= 0; i--) {
                Message msg = pageArray[i];
                long uid = uidFolder.getUID(msg);
                if (nextMinUid < 0 || uid < nextMinUid) {
                    nextMinUid = uid;
                }
                InternetAddress sender = mapper.extractFirstAddress(msg.getFrom());
                if (sender == null || sender.getAddress() == null) {
                    continue;
                }
                if (!targetLower.equals(sender.getAddress().toLowerCase(Locale.ROOT))) {
                    continue;
                }
                result.add(mapper.toExternalMessage(
                        inbox,
                        msg,
                        sender.getAddress(),
                        sender.getPersonal(),
                        MessageDirection.INCOMING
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
        try (Store store = transport.connectImap(creds)) {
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

    @Override
    public String sendMessage(
            ConnectorAccountContext account,
            String externalChatId,
            String subject,
            String body,
            String replyToExternalId
    ) {
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        Session session = transport.createSmtpSession(creds);

        try {
            MimeMessage mime = new MimeMessage(session);
            mime.setFrom(new InternetAddress(creds.email()));
            mime.setRecipients(Message.RecipientType.TO, InternetAddress.parse(externalChatId));

            String finalSubject = (subject != null && !subject.isBlank()) ? subject : "Сообщение из Multi-Messenger";
            if (replyToExternalId != null && !replyToExternalId.isBlank()) {
                mime.setHeader("In-Reply-To", replyToExternalId);
                mime.setHeader("References", replyToExternalId);
                if (!finalSubject.toLowerCase(Locale.ROOT).startsWith("re:")) {
                    finalSubject = "Re: " + finalSubject;
                }
            }
            mime.setSubject(finalSubject, "UTF-8");
            mime.setText(body != null ? body : "", "UTF-8");
            mime.saveChanges();

            transport.send(mime);
            return mime.getMessageID();
        } catch (MessagingException e) {
            throw providerError("Failed to send email via SMTP: " + e.getMessage(), e);
        }
    }

    @Override
    public void deleteMessage(
            ConnectorAccountContext account,
            String externalChatId,
            String externalMessageId,
            boolean forEveryone
    ) {
        if (externalMessageId == null || externalMessageId.isBlank()) {
            return;
        }
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        ConnectorNetworkGuard.validateHostAndPort(creds.imapHost(), creds.imapPort(), "IMAP");

        try (Store store = transport.connectImap(creds)) {
            if (deleteInFolder(store.getFolder("INBOX"), externalMessageId)) {
                return;
            }
            for (String candidate : SENT_FOLDER_CANDIDATES) {
                Folder sent = store.getFolder(candidate);
                if (sent != null && sent.exists() && deleteInFolder(sent, externalMessageId)) {
                    return;
                }
            }
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw providerError("Failed to delete email via IMAP: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean supportsRevokeForEveryone() {
        return false;
    }

    @Override
    public void markAsRead(
            ConnectorAccountContext account,
            String externalChatId,
            String lastReadExternalMessageId
    ) {
        if (externalChatId == null || externalChatId.isBlank()) {
            return;
        }
        EmailCredentials creds = readCredentials(account, EmailCredentials.class);
        ConnectorNetworkGuard.validateHostAndPort(creds.imapHost(), creds.imapPort(), "IMAP");

        try (Store store = transport.connectImap(creds);
             Folder inbox = store.getFolder("INBOX")) {
            inbox.open(Folder.READ_WRITE);
            var term = new AndTerm(
                    new FromStringTerm(externalChatId),
                    new FlagTerm(new Flags(Flags.Flag.SEEN), false)
            );
            Message[] unseen = inbox.search(term);
            if (unseen != null && unseen.length > 0) {
                inbox.setFlags(unseen, new Flags(Flags.Flag.SEEN), true);
            }
        } catch (Exception e) {
            log.debug("Failed to mark emails from {} as seen: {}", externalChatId, e.getMessage());
        }
    }

    @Override
    public boolean supportsOutgoingReadReceipts() {
        return false;
    }

    private boolean deleteInFolder(Folder folder, String externalMessageId) throws MessagingException {
        if (folder == null || !folder.exists()) {
            return false;
        }
        boolean deleted = false;
        try {
            folder.open(Folder.READ_WRITE);
            Message[] matched = folder.search(new HeaderTerm("Message-ID", externalMessageId));
            if ((matched == null || matched.length == 0)
                    && externalMessageId.startsWith("imap-")
                    && externalMessageId.contains("-uid-")
                    && folder instanceof UIDFolder uidFolder) {
                String uidPart = externalMessageId.substring(externalMessageId.lastIndexOf("-uid-") + 5);
                try {
                    long uid = Long.parseLong(uidPart);
                    Message byUid = uidFolder.getMessageByUID(uid);
                    if (byUid != null) {
                        matched = new Message[]{byUid};
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            if (matched != null && matched.length > 0) {
                folder.setFlags(matched, new Flags(Flags.Flag.DELETED), true);
                deleted = true;
            }
        } finally {
            if (folder.isOpen()) {
                folder.close(deleted);
            }
        }
        return deleted;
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
        Session session = transport.createSmtpSession(creds);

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
            transport.send(mime);
            return mime.getMessageID();
        } catch (MessagingException | IOException e) {
            throw providerError("Failed to send email attachment via SMTP: " + e.getMessage(), e);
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
        fetchMessageMetadata(folder, messages);

        for (int i = messages.length - 1; i >= 0; i--) {
            Message msg = messages[i];
            InternetAddress sender = mapper.extractFirstAddress(msg.getFrom());
            List<String> matchedChats;
            if (outgoingFolder) {
                matchedChats = mapper.findMatchedRecipients(msg, targetChatsLower);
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

            String senderId = outgoingFolder ? creds.email() : sender.getAddress();
            String senderName = sender != null ? sender.getPersonal() : null;
            ExternalMessageDto extMsg = mapper.toExternalMessage(
                    folder,
                    msg,
                    senderId,
                    senderName,
                    outgoingFolder ? MessageDirection.OUTGOING : MessageDirection.INCOMING
            );

            for (String chatLower : matchedChats) {
                Map<String, ExternalMessageDto> chatMap = collectedByChat.get(chatLower);
                if (chatMap != null) {
                    chatMap.putIfAbsent(extMsg.externalMessageId(), extMsg);
                }
            }
        }
    }

    private void fetchMessageMetadata(Folder folder, Message[] messages) throws MessagingException {
        FetchProfile fp = new FetchProfile();
        fp.add(FetchProfile.Item.ENVELOPE);
        fp.add(FetchProfile.Item.CONTENT_INFO);
        fp.add("Message-ID");
        fp.add("In-Reply-To");
        if (folder instanceof UIDFolder) {
            fp.add(UIDFolder.FetchProfileItem.UID);
        }
        folder.fetch(messages, fp);
    }

    private Long parseCursorUid(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(cursor.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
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
