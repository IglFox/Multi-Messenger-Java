package ru.net.messenger.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.MessengerConnector.ExternalChat;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.ChatDto;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;

import java.util.List;

@Service
public class ChatService {

    private final ChatRepository chatRepository;
    private final ConnectedAccountRepository accountRepository;
    private final ConnectorRegistry connectorRegistry;

    public ChatService(
            ChatRepository chatRepository,
            ConnectedAccountRepository accountRepository,
            ConnectorRegistry connectorRegistry
    ) {
        this.chatRepository = chatRepository;
        this.accountRepository = accountRepository;
        this.connectorRegistry = connectorRegistry;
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

    @Transactional
    public void syncAccountChats(Long userId, Long accountId) {
        ConnectedAccount account = accountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));

        List<ExternalChat> externalChats = connectorRegistry
                .getRequired(account.getProvider())
                .syncChats(account);

        for (ExternalChat ext : externalChats) {
            Chat chat = chatRepository
                    .findByConnectedAccountIdAndExternalChatId(account.getId(), ext.externalChatId())
                    .orElseGet(() -> new Chat(account, ext.externalChatId(), ext.type(), ext.title()));

            chat.setType(ext.type());
            chat.setTitle(ext.title());
            if (ext.lastMessageAt() != null) {
                chat.setLastMessageAt(ext.lastMessageAt());
            }
            chatRepository.save(chat);
        }
    }

    public Chat getOwnedChat(Long userId, Long chatId) {
        return chatRepository.findByIdAndConnectedAccountUserId(chatId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat not found"));
    }
}
