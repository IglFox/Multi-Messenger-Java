package ru.net.messenger.connector;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.enums.ProviderType;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Реестр коннекторов.
 * Spring автоматически собирает все бины, реализующие MessengerConnector, и передаёт их списком в конструктор.
 */
@Component
public class ConnectorRegistry {

    private final Map<ProviderType, MessengerConnector> connectors = new EnumMap<>(ProviderType.class);

    public ConnectorRegistry(List<MessengerConnector> connectorList) {
        for (MessengerConnector connector : connectorList) {
            connectors.put(connector.provider(), connector);
        }
    }

    public Optional<MessengerConnector> find(ProviderType provider) {
        return Optional.ofNullable(connectors.get(provider));
    }

    public MessengerConnector getRequired(ProviderType provider) {
        MessengerConnector connector = connectors.get(provider);
        if (connector == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_IMPLEMENTED,
                    "Connector for provider " + provider + " is not configured yet"
            );
        }
        return connector;
    }
}
