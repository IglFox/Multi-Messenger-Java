package ru.net.messenger.connector;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.service.CryptoService;

/**
 * Базовый класс для всех коннекторов мессенджеров.
 * Инкапсулирует расшифровку учётных данных с AAD и унифицированную обработку ошибок провайдера.
 */
public abstract class AbstractMessengerConnector implements MessengerConnector {

    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;

    protected AbstractMessengerConnector(CryptoService cryptoService, ObjectMapper objectMapper) {
        this.cryptoService = cryptoService;
        this.objectMapper = objectMapper;
    }

    protected <T> T readCredentials(ConnectorAccountContext account, Class<T> credentialsType) {
        String encrypted = account.encryptedCredentials();
        if (encrypted == null || encrypted.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Account credentials are missing");
        }
        String aad = "user:" + account.userId() + ":" + account.provider().name();
        String json = cryptoService.decrypt(encrypted, aad);
        try {
            return objectMapper.readValue(json, credentialsType);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to parse credentials for " + providerType(), e);
        }
    }

    protected ObjectMapper objectMapper() {
        return objectMapper;
    }

    protected ResponseStatusException providerError(String message, Throwable cause) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, providerType() + ": " + message, cause);
    }

    protected ResponseStatusException providerError(String message) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, providerType() + ": " + message);
    }
}
