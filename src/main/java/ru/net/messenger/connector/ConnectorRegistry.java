package ru.net.messenger.connector;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.capability.AttachmentLoader;
import ru.net.messenger.connector.capability.AvatarSupport;
import ru.net.messenger.connector.capability.ConnectorCapability;
import ru.net.messenger.connector.capability.HistoryLoader;
import ru.net.messenger.connector.capability.MessageSender;
import ru.net.messenger.connector.capability.PresenceSupport;
import ru.net.messenger.domain.enums.ProviderType;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Реестр коннекторов и их capability-интерфейсов.
 */
@Component
public class ConnectorRegistry {

    private final Map<ProviderType, MessengerConnector> connectors = new EnumMap<>(ProviderType.class);

    public ConnectorRegistry(List<MessengerConnector> connectorList) {
        for (MessengerConnector connector : connectorList) {
            connectors.put(connector.providerType(), connector);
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

    public Optional<MessageSender> findMessageSender(ProviderType provider) {
        return find(provider)
                .filter(MessageSender.class::isInstance)
                .map(MessageSender.class::cast);
    }

    public MessageSender getRequiredMessageSender(ProviderType provider) {
        return findMessageSender(provider)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_IMPLEMENTED,
                        "MessageSender capability is not supported for " + provider
                ));
    }

    public Optional<HistoryLoader> findHistoryLoader(ProviderType provider) {
        return find(provider)
                .filter(HistoryLoader.class::isInstance)
                .map(HistoryLoader.class::cast);
    }

    public Set<ConnectorCapability> getCapabilities(ProviderType provider) {
        MessengerConnector connector = connectors.get(provider);
        if (connector == null) {
            return Set.of();
        }
        EnumSet<ConnectorCapability> caps = EnumSet.noneOf(ConnectorCapability.class);
        if (connector instanceof MessageSender) {
            caps.add(ConnectorCapability.MESSAGE_SENDER);
        }
        if (connector instanceof HistoryLoader) {
            caps.add(ConnectorCapability.HISTORY_LOADER);
        }
        if (connector instanceof PresenceSupport) {
            caps.add(ConnectorCapability.PRESENCE_SUPPORT);
        }
        if (connector instanceof AvatarSupport) {
            caps.add(ConnectorCapability.AVATAR_SUPPORT);
        }
        if (connector instanceof AttachmentLoader) {
            caps.add(ConnectorCapability.ATTACHMENT_LOADER);
        }
        return Set.copyOf(caps);
    }
}
