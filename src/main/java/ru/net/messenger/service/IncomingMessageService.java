package ru.net.messenger.service;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ChatMember;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.repo.ChatMemberRepository;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.repo.MessageRepository;

import java.time.Instant;

/**
 * Сохраняет входящие сообщения из фоновых коннекторов (TDLib, Mattermost WS)
 * в коротких программных транзакциях и отправляет их пользователю через STOMP.
 */
@Service
public class IncomingMessageService {

    private final ConnectedAccountRepository accountRepository;
    private final ChatRepository chatRepository;
    private final ChatMemberRepository chatMemberRepository;
    private final MessageRepository messageRepository;
    private final RealtimeEventService realtimeEventService;
    private final TransactionTemplate transactionTemplate;

    public IncomingMessageService(
            ConnectedAccountRepository accountRepository,
            ChatRepository chatRepository,
            ChatMemberRepository chatMemberRepository,
            MessageRepository messageRepository,
            RealtimeEventService realtimeEventService,
            TransactionTemplate transactionTemplate
    ) {
        this.accountRepository = accountRepository;
        this.chatRepository = chatRepository;
        this.chatMemberRepository = chatMemberRepository;
        this.messageRepository = messageRepository;
        this.realtimeEventService = realtimeEventService;
        this.transactionTemplate = transactionTemplate;
    }

    public void recordMessage(
            Long accountId,
            String externalChatId,
            String fallbackChatTitle,
            ChatType fallbackChatType,
            String externalMessageId,
            String subject,
            String body,
            MessageDirection direction,
            Instant sentAt
    ) {
        recordMessage(
                accountId, externalChatId, fallbackChatTitle, fallbackChatType,
                externalMessageId, subject, body, direction, sentAt,
                null, null, null
        );
    }

    public void recordMessage(
            Long accountId,
            String externalChatId,
            String fallbackChatTitle,
            ChatType fallbackChatType,
            String externalMessageId,
            String subject,
            String body,
            MessageDirection direction,
            Instant sentAt,
            String replyToExternalId,
            String threadRootExternalId,
            String replyPreview
    ) {
        ChatInfo chatInfo = ensureChat(accountId, externalChatId, fallbackChatTitle, fallbackChatType);
        if (chatInfo == null) {
            return;
        }

        ChatMember senderMember = ensureMember(chatInfo.chatId(), externalChatId, fallbackChatTitle);

        SavedNotification result;
        try {
            result = transactionTemplate.execute(status -> {
                Chat chat = chatRepository.findById(chatInfo.chatId()).orElse(null);
                if (chat == null) {
                    return null;
                }
                if (externalMessageId != null
                        && messageRepository.findByChatIdAndExternalMessageId(chat.getId(), externalMessageId).isPresent()) {
                    return null;
                }

                String resolvedPreview = replyPreview;
                if (resolvedPreview == null && replyToExternalId != null) {
                    resolvedPreview = messageRepository.findByChatIdAndExternalMessageId(chat.getId(), replyToExternalId)
                            .map(m -> truncatePreview(m.getBody()))
                            .orElse("Исходное сообщение недоступно");
                }

                Instant timestamp = sentAt != null ? sentAt : Instant.now();
                Message msg = new Message(chat, senderMember, externalMessageId, subject, body, direction, timestamp);
                msg.setReplyToExternalId(replyToExternalId);
                msg.setThreadRootExternalId(threadRootExternalId);
                msg.setReplyPreview(resolvedPreview);

                Message saved = messageRepository.save(msg);

                if (chat.getLastMessageAt() == null || timestamp.isAfter(chat.getLastMessageAt())) {
                    chat.setLastMessageAt(timestamp);
                }

                return new SavedNotification(chatInfo.userId(), MessageDto.from(saved));
            });
        } catch (DataIntegrityViolationException e) {
            // Сообщение уже сохранено параллельным потоком (uq_messages_chat_external_id)
            return;
        }

        if (result != null) {
            realtimeEventService.notifyNewMessage(result.userId(), result.dto());
        }
    }

    private ChatInfo ensureChat(Long accountId, String externalChatId, String fallbackTitle, ChatType fallbackType) {
        try {
            return transactionTemplate.execute(status -> {
                ConnectedAccount account = accountRepository.findById(accountId).orElse(null);
                if (account == null) {
                    return null;
                }
                Chat chat = chatRepository.findByConnectedAccountIdAndExternalChatId(accountId, externalChatId)
                        .orElseGet(() -> chatRepository.save(new Chat(account, externalChatId, fallbackType, fallbackTitle)));
                return new ChatInfo(chat.getId(), account.getUser().getId());
            });
        } catch (DataIntegrityViolationException e) {
            return transactionTemplate.execute(status -> {
                ConnectedAccount account = accountRepository.findById(accountId).orElse(null);
                if (account == null) {
                    return null;
                }
                return chatRepository.findByConnectedAccountIdAndExternalChatId(accountId, externalChatId)
                        .map(c -> new ChatInfo(c.getId(), account.getUser().getId()))
                        .orElse(null);
            });
        }
    }

    private ChatMember ensureMember(Long chatId, String externalUserId, String displayName) {
        String raw = (displayName != null && !displayName.isBlank()) ? displayName : externalUserId;
        String safeName = raw.length() > 150 ? raw.substring(0, 150) : raw;
        try {
            return transactionTemplate.execute(status ->
                    chatMemberRepository.findByChatIdAndExternalUserId(chatId, externalUserId)
                            .orElseGet(() -> {
                                Chat chat = chatRepository.getReferenceById(chatId);
                                return chatMemberRepository.save(new ChatMember(chat, externalUserId, safeName, null));
                            })
            );
        } catch (DataIntegrityViolationException e) {
            return transactionTemplate.execute(status ->
                    chatMemberRepository.findByChatIdAndExternalUserId(chatId, externalUserId).orElse(null)
            );
        }
    }

    public static String truncatePreview(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String stripped = text
                .replaceAll("(?is)<(style|script)[^>]*>.*?</\\1>", " ")
                .replaceAll("<[^>]+>", " ");
        String singleLine = stripped.replaceAll("\\s+", " ").trim();
        if (singleLine.isEmpty()) {
            return null;
        }
        return singleLine.length() > 120 ? singleLine.substring(0, 117) + "..." : singleLine;
    }

    private record ChatInfo(Long chatId, Long userId) {
    }

    private record SavedNotification(Long userId, MessageDto dto) {
    }
}
