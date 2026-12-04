package ru.net.messenger.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.repo.MessageRepository;

import java.time.Instant;

/**
 * Сохраняет входящие сообщения из фоновых коннекторов (TDLib, Mattermost WS, IMAP)
 * в отдельной транзакции и пушит их пользователю через STOMP.
 */
@Service
public class IncomingMessageService {

    private final ConnectedAccountRepository accountRepository;
    private final ChatRepository chatRepository;
    private final MessageRepository messageRepository;
    private final RealtimeEventService realtimeEventService;

    public IncomingMessageService(
            ConnectedAccountRepository accountRepository,
            ChatRepository chatRepository,
            MessageRepository messageRepository,
            RealtimeEventService realtimeEventService
    ) {
        this.accountRepository = accountRepository;
        this.chatRepository = chatRepository;
        this.messageRepository = messageRepository;
        this.realtimeEventService = realtimeEventService;
    }

    @Transactional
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
        ConnectedAccount account = accountRepository.findById(accountId).orElse(null);
        if (account == null) {
            return;
        }

        Chat chat = chatRepository.findByConnectedAccountIdAndExternalChatId(accountId, externalChatId)
                .orElseGet(() -> chatRepository.save(new Chat(account, externalChatId, fallbackChatType, fallbackChatTitle)));

        if (externalMessageId != null
                && messageRepository.findByChatIdAndExternalMessageId(chat.getId(), externalMessageId).isPresent()) {
            return;
        }

        Instant timestamp = sentAt != null ? sentAt : Instant.now();
        Message saved = messageRepository.save(new Message(
                chat,
                null,
                externalMessageId,
                subject,
                body,
                direction,
                timestamp
        ));

        if (chat.getLastMessageAt() == null || timestamp.isAfter(chat.getLastMessageAt())) {
            chat.setLastMessageAt(timestamp);
        }

        realtimeEventService.notifyNewMessage(account.getUser().getId(), MessageDto.from(saved));
    }
}
