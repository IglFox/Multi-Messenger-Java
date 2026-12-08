package ru.net.messenger.connector.capability;

import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.HistoryPageResult;
import ru.net.messenger.connector.model.LoadHistoryCommand;

public interface HistoryLoader {

    HistoryPageResult loadHistoryBefore(ConnectorAccountContext account, LoadHistoryCommand command);
}
