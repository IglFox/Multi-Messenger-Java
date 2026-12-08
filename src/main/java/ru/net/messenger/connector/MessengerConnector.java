package ru.net.messenger.connector;

import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ProviderType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Базовый SPI-контракт жизненного цикла и синхронизации списка чатов для коннекторов.
 * Дополнительные возможности (отправка сообщений, ленивая история, статусы присутствия)
 * подключаются через capability-интерфейсы в {@code ru.net.messenger.connector.capability}.
 */
public interface MessengerConnector {

    ProviderType providerType();

    default ProviderType provider() {
        return providerType();
    }

    default AccountStatus initialStatus() {
        return AccountStatus.ACTIVE;
    }

    default ConnectorCapabilities capabilities() {
        return ConnectorCapabilities.pollingDefault();
    }

    default String prepareSessionPath(Long userId, Long accountId) {
        return null;
    }

    default boolean isPlaceholderTitle(String title) {
        return false;
    }

    default boolean useThreadRootForReply() {
        return false;
    }

    default void verifyConnection(ConnectorAccountContext account) {
    }

    default void startSession(ConnectorAccountContext account, Map<String, Object> params) {
    }

    default void submitAuthStep(ConnectorAccountContext account, String step, String value) {
    }

    default void restoreActiveSession(ConnectorAccountContext account) {
    }

    default void disconnect(Long accountId) {
    }

    List<ExternalChatDto> syncChats(ConnectorAccountContext account);

    default List<ExternalMessageDto> fetchMessages(ConnectorAccountContext account, String externalChatId, int limit) {
        return List.of();
    }

    default String resolveChatTitle(ConnectorAccountContext account, String externalChatId) {
        return null;
    }

    default Map<String, List<ExternalMessageDto>> fetchMessagesForChats(
            ConnectorAccountContext account,
            List<String> externalChatIds,
            int limitPerChat
    ) {
        Map<String, List<ExternalMessageDto>> result = new LinkedHashMap<>();
        for (String chatId : externalChatIds) {
            result.put(chatId, fetchMessages(account, chatId, limitPerChat));
        }
        return result;
    }
}
