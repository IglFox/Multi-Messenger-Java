package ru.net.messenger.connector.model;

import java.time.Instant;
import java.util.List;

public record HistoryPageResult(
        Status status,
        List<ExternalMessageDto> messages,
        String nextCursor,
        boolean fullySynced,
        Instant rateLimitUntil
) {
    public enum Status {
        SUCCESS,
        RATE_LIMITED
    }

    public HistoryPageResult {
        messages = messages != null ? List.copyOf(messages) : List.of();
    }

    public static HistoryPageResult success(List<ExternalMessageDto> messages, String nextCursor, boolean fullySynced) {
        return new HistoryPageResult(Status.SUCCESS, messages, nextCursor, fullySynced, null);
    }

    public static HistoryPageResult rateLimited(Instant rateLimitUntil, String cursor) {
        return new HistoryPageResult(Status.RATE_LIMITED, List.of(), cursor, false, rateLimitUntil);
    }
}
