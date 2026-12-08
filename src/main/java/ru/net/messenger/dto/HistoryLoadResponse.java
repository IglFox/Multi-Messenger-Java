package ru.net.messenger.dto;

import java.time.Instant;
import java.util.List;

public record HistoryLoadResponse(
        Status status,
        int loadedCount,
        boolean hasMore,
        Instant rateLimitUntil,
        List<MessageDto> messages
) {
    public enum Status {
        OK,
        ALREADY_SYNCED,
        IN_PROGRESS,
        RATE_LIMITED
    }

    public HistoryLoadResponse {
        messages = messages != null ? List.copyOf(messages) : List.of();
    }
}
