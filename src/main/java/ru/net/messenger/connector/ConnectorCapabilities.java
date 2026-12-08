package ru.net.messenger.connector;

/**
 * Декларативные возможности коннектора, определяющие поведение оркестрации в сервисах
 * без привязки к конкретным провайдерам.
 */
public record ConnectorCapabilities(
        boolean requiresSessionDir,
        boolean supportsInitialBatchFetch,
        boolean supportsBackgroundBackfill,
        boolean supportsLiveUpdates
) {
    public static ConnectorCapabilities pollingDefault() {
        return new ConnectorCapabilities(false, true, true, false);
    }
}
