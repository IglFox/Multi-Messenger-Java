package ru.net.messenger.connector;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.service.AccountService;
import ru.net.messenger.service.CryptoService;

/**
 * Базовый класс для всех коннекторов мессенджеров.
 * Инкапсулирует расшифровку учётных данных из БД, парсинг JSON и унифицированную обработку ошибок провайдера.
 *
 * Чтобы добавить новый мессенджер:
 * 1. Добавьте значение в {@code ProviderType}.
 * 2. Создайте класс с {@code @Component}, унаследованный от {@code AbstractMessengerConnector}.
 * 3. Реализуйте {@code provider()}, {@code syncChats()} и {@code sendMessage()} — {@code ConnectorRegistry} подхватит его автоматически.
 */
public abstract class AbstractMessengerConnector implements MessengerConnector {

    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;

    protected AbstractMessengerConnector(CryptoService cryptoService, ObjectMapper objectMapper) {
        this.cryptoService = cryptoService;
        this.objectMapper = objectMapper;
    }

    /**
     * Расшифровывает {@code encryptedCredentials} аккаунта с привязкой к AAD-контексту
     * и десериализует их в нужный DTO/record конкретного коннектора.
     */
    protected <T> T readCredentials(ConnectedAccount account, Class<T> credentialsType) {
        String encrypted = account.getEncryptedCredentials();
        if (encrypted == null || encrypted.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Account credentials are missing");
        }
        String aad = AccountService.aadContext(account.getUser().getId(), account.getProvider());
        String json = cryptoService.decrypt(encrypted, aad);
        try {
            return objectMapper.readValue(json, credentialsType);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to parse credentials for " + provider(), e);
        }
    }

    protected ObjectMapper objectMapper() {
        return objectMapper;
    }

    protected ResponseStatusException providerError(String message, Throwable cause) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, provider() + ": " + message, cause);
    }

    protected ResponseStatusException providerError(String message) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, provider() + ": " + message);
    }
}
