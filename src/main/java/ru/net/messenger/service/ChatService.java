package ru.net.messenger.service;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.MessengerConnector;
import ru.net.messenger.connector.MessengerConnector.ExternalChat;
import ru.net.messenger.connector.MessengerConnector.ExternalMessage;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ChatMember;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.Message;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.ChatDto;
import ru.net.messenger.repo.ChatMemberRepository;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.repo.MessageRepository;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ChatService {

    private final ChatRepository chatRepository;
    private final ChatMemberRepository chatMemberRepository;
    private final ConnectedAccountRepository accountRepository;
    private final MessageRepository messageRepository;
    private final ConnectorRegistry connectorRegistry;
    private final TransactionTemplate transactionTemplate;

    public ChatService(
            ChatRepository chatRepository,
            ChatMemberRepository chatMemberRepository,
            ConnectedAccountRepository accountRepository,
            MessageRepository messageRepository,
            ConnectorRegistry connectorRegistry,
            TransactionTemplate transactionTemplate
    ) {
        this.chatRepository = chatRepository;
        this.chatMemberRepository = chatMemberRepository;
        this.accountRepository = accountRepository;
        this.messageRepository = messageRepository;
        this.connectorRegistry = connectorRegistry;
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional(readOnly = true)
    public List<ChatDto> listChats(Long userId, ProviderType provider, Long accountId) {
        return chatRepository.findAllByUserIdWithAccount(userId)
                .stream()
                .filter(chat -> provider == null || chat.getConnectedAccount().getProvider() == provider)
                .filter(chat -> accountId == null || chat.getConnectedAccount().getId().equals(accountId))
                .map(ChatDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public ChatDto getChat(Long userId, Long chatId) {
        Chat chat = getOwnedChat(userId, chatId);
        return ChatDto.from(chat);
    }

    /**
     * Сетевой опрос внешнего провайдера выполняется вне транзакции БД,
     * чтобы не удерживать соединение из пула HikariCP на время I/O.
     */
    public void syncAccountChats(Long userId, Long accountId) {
        ConnectedAccount account = transactionTemplate.execute(status -> {
            ConnectedAccount acc = accountRepository.findByIdAndUserId(accountId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
            acc.getUser().getId();
            return acc;
        });

        MessengerConnector connector = connectorRegistry.getRequired(account.getProvider());
        List<ExternalChat> externalChats = connector.syncChats(account);
        Map<String, List<ExternalMessage>> messagesByChat = new LinkedHashMap<>();
        for (ExternalChat ext : externalChats) {
            messagesByChat.put(ext.externalChatId(), connector.fetchMessages(account, ext.externalChatId(), 20));
        }

        for (ExternalChat ext : externalChats) {
            Chat savedChat = upsertChat(account, ext);
            if (savedChat == null) {
                continue;
            }

            List<ExternalMessage> sortedMessages = messagesByChat
                    .getOrDefault(ext.externalChatId(), List.of())
                    .stream()
                    .sorted(Comparator.comparing(ExternalMessage::sentAt, Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList();

            for (ExternalMessage extMsg : sortedMessages) {
                ChatMember senderMember = resolveOrCreateMember(savedChat.getId(), extMsg);
                try {
                    transactionTemplate.executeWithoutResult(status -> {
                        if (extMsg.externalMessageId() != null
                                && messageRepository.findByChatIdAndExternalMessageId(savedChat.getId(), extMsg.externalMessageId()).isPresent()) {
                            return;
                        }
                        Message msg = new Message(
                                savedChat,
                                senderMember,
                                extMsg.externalMessageId(),
                                extMsg.subject(),
                                extMsg.body(),
                                extMsg.direction(),
                                extMsg.sentAt()
                        );
                        String preview = extMsg.replyPreview();
                        if (preview == null && extMsg.replyToExternalId() != null) {
                            preview = messageRepository.findByChatIdAndExternalMessageId(savedChat.getId(), extMsg.replyToExternalId())
                                    .map(m -> IncomingMessageService.truncatePreview(m.getBody()))
                                    .orElse("Исходное сообщение недоступно");
                        }
                        msg.setReplyToExternalId(extMsg.replyToExternalId());
                        msg.setThreadRootExternalId(extMsg.threadRootExternalId());
                        msg.setReplyPreview(preview);
                        messageRepository.save(msg);
                    });
                } catch (DataIntegrityViolationException ignored) {
                    // Сообщение уже записано параллельным WebSocket-потоком
                }
            }
        }
    }

    private Chat upsertChat(ConnectedAccount account, ExternalChat ext) {
        try {
            return transactionTemplate.execute(status -> saveOrUpdateChat(account, ext));
        } catch (DataIntegrityViolationException e) {
            return transactionTemplate.execute(status -> saveOrUpdateChat(account, ext));
        }
    }

    private Chat saveOrUpdateChat(ConnectedAccount account, ExternalChat ext) {
        Chat chat = chatRepository
                .findByConnectedAccountIdAndExternalChatId(account.getId(), ext.externalChatId())
                .orElseGet(() -> new Chat(account, ext.externalChatId(), ext.type(), ext.title()));
        chat.setType(ext.type());
        chat.setTitle(ext.title());
        if (ext.lastMessageAt() != null) {
            chat.setLastMessageAt(ext.lastMessageAt());
        }
        return chatRepository.save(chat);
    }

    private ChatMember resolveOrCreateMember(Long chatId, ExternalMessage extMsg) {
        if (extMsg.senderExternalId() == null && extMsg.senderName() == null) {
            return null;
        }
        String extUserId = extMsg.senderExternalId() != null ? extMsg.senderExternalId() : extMsg.senderName();
        String rawName = (extMsg.senderName() != null && !extMsg.senderName().isBlank())
                ? extMsg.senderName()
                : extUserId;
        String safeName = rawName.length() > 150 ? rawName.substring(0, 150) : rawName;
        try {
            return transactionTemplate.execute(status ->
                    chatMemberRepository.findByChatIdAndExternalUserId(chatId, extUserId)
                            .orElseGet(() -> {
                                Chat chat = chatRepository.getReferenceById(chatId);
                                return chatMemberRepository.save(new ChatMember(chat, extUserId, safeName, null));
                            })
            );
        } catch (DataIntegrityViolationException e) {
            return transactionTemplate.execute(status ->
                    chatMemberRepository.findByChatIdAndExternalUserId(chatId, extUserId).orElse(null)
            );
        }
    }

    public Chat getOwnedChat(Long userId, Long chatId) {
        return chatRepository.findByIdAndConnectedAccountUserId(chatId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat not found"));
    }
}
