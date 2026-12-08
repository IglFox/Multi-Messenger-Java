package ru.net.messenger.connector.email;

import jakarta.mail.Address;
import jakarta.mail.BodyPart;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import org.springframework.stereotype.Component;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Маппер Jakarta Mail сообщений и адресов в унифицированные DTO коннектора.
 */
@Component
public class EmailMapper {

    private static final Pattern SCRIPT_TAG_PATTERN = Pattern.compile(
            "<script[^>]*>.*?</script>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern MULTI_NEWLINE_PATTERN = Pattern.compile("\\n{3,}");

    public InternetAddress extractFirstAddress(Address[] addresses) {
        if (addresses != null && addresses.length > 0 && addresses[0] instanceof InternetAddress ia) {
            return ia;
        }
        return null;
    }

    public ExternalChatDto toExternalChat(InternetAddress sender, Instant sentAt) {
        String email = sender.getAddress().toLowerCase(Locale.ROOT);
        String title = sender.getPersonal() != null && !sender.getPersonal().isBlank()
                ? sender.getPersonal() + " <" + email + ">"
                : email;
        return new ExternalChatDto(email, ChatType.EMAIL_THREAD, title, sentAt);
    }

    public ExternalMessageDto toExternalMessage(
            Folder folder,
            Message msg,
            String senderId,
            String senderName,
            MessageDirection direction
    ) throws MessagingException {
        String extId = resolveExternalMessageId(folder, msg);
        String[] inReplyTo = msg.getHeader("In-Reply-To");
        String replyToExtId = (inReplyTo != null && inReplyTo.length > 0 && !inReplyTo[0].isBlank())
                ? inReplyTo[0].trim()
                : null;
        Instant sentAt = msg.getSentDate() != null ? msg.getSentDate().toInstant() : Instant.now();
        return new ExternalMessageDto(
                extId,
                senderId,
                senderName,
                msg.getSubject(),
                extractText(msg),
                direction,
                sentAt,
                replyToExtId,
                null,
                null
        );
    }

    public List<String> findMatchedRecipients(Message msg, Set<String> targetChatsLower) throws MessagingException {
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

    public String resolveExternalMessageId(Folder folder, Message msg) throws MessagingException {
        String[] msgIds = msg.getHeader("Message-ID");
        if (msgIds != null && msgIds.length > 0 && msgIds[0] != null && !msgIds[0].isBlank()) {
            return msgIds[0].trim();
        }
        String folderKey = folder.getFullName().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
        if (folder instanceof UIDFolder uidFolder) {
            return "imap-" + folderKey + "-uid-" + uidFolder.getUID(msg);
        }
        return "imap-" + folderKey + "-" + msg.getMessageNumber();
    }

    public String extractText(Message msg) {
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

    public String sanitizeEmailHtml(String html) {
        return SCRIPT_TAG_PATTERN.matcher(html).replaceAll("").trim();
    }

    public String cleanPlainText(String raw) {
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
}
