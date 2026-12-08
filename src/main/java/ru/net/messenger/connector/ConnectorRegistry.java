package ru.net.messenger.connector;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.capability.AttachmentLoader;
import ru.net.messenger.connector.capability.AvatarSupport;
import ru.net.messenger.connector.capability.ConnectorCapability;
import ru.net.messenger.connector.capability.HistoryLoader;
import ru.net.messenger.connector.capability.MessageDeleter;
import ru.net.messenger.connector.capability.MessageEditor;
import ru.net.messenger.connector.capability.MessageSender;
import ru.net.messenger.connector.capability.PresenceSupport;
import ru.net.messenger.connector.capability.ReadStateUpdater;
import ru.net.messenger.connector.capability.SelfPresenceUpdater;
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

    public Optional<MessageEditor> findMessageEditor(ProviderType provider) {
        return find(provider)
                .filter(MessageEditor.class::isInstance)
                .map(MessageEditor.class::cast);
    }

    public MessageEditor getRequiredMessageEditor(ProviderType provider) {
        return findMessageEditor(provider)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_IMPLEMENTED,
                        "Message editing is not supported for " + provider
                ));
    }

    public Optional<MessageDeleter> findMessageDeleter(ProviderType provider) {
        return find(provider)
                .filter(MessageDeleter.class::isInstance)
                .map(MessageDeleter.class::cast);
    }

    public MessageDeleter getRequiredMessageDeleter(ProviderType provider) {
        return findMessageDeleter(provider)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_IMPLEMENTED,
                        "Message deletion is not supported for " + provider
                ));
    }

    public Optional<ReadStateUpdater> findReadStateUpdater(ProviderType provider) {
        return find(provider)
                .filter(ReadStateUpdater.class::isInstance)
                .map(ReadStateUpdater.class::cast);
    }

    public boolean supportsEdit(ProviderType provider) {
        return findMessageEditor(provider).isPresent();
    }

    public boolean supportsDelete(ProviderType provider) {
        return findMessageDeleter(provider).isPresent();
    }

    public boolean supportsRevokeForEveryone(ProviderType provider) {
        return findMessageDeleter(provider)
                .map(MessageDeleter::supportsRevokeForEveryone)
                .orElse(false);
    }

    public boolean supportsOutgoingReadReceipts(ProviderType provider) {
        return findReadStateUpdater(provider)
                .map(ReadStateUpdater::supportsOutgoingReadReceipts)
                .orElse(false);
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
        if (connector instanceof SelfPresenceUpdater) {
            caps.add(ConnectorCapability.SELF_PRESENCE_UPDATER);
        }
        if (connector instanceof MessageEditor) {
            caps.add(ConnectorCapability.MESSAGE_EDITOR);
        }
        if (connector instanceof MessageDeleter) {
            caps.add(ConnectorCapability.MESSAGE_DELETER);
        }
        if (connector instanceof ReadStateUpdater) {
            caps.add(ConnectorCapability.READ_STATE_UPDATER);
        }
        return Set.copyOf(caps);
    }
}
