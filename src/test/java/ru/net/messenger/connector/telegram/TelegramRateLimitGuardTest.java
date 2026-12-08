package ru.net.messenger.connector.telegram;

import it.tdlight.client.TelegramError;
import it.tdlight.jni.TdApi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.event.ConnectorEventSink;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TelegramRateLimitGuardTest {

    @Mock ConnectorEventSink eventSink;

    @Test
    void parseRetryAfterSeconds_parsesRetryAfterOrFallsBackTo60() {
        var guard = new TelegramRateLimitGuard(0L, 0L, eventSink);

        assertEquals(123, guard.parseRetryAfterSeconds(new RuntimeException("Too Many Requests: retry after 123")));
        assertEquals(45, guard.parseRetryAfterSeconds(new RuntimeException("FLOOD_WAIT (RETRY AFTER  45)")));
        assertEquals(60, guard.parseRetryAfterSeconds(new RuntimeException("Too Many Requests without number")));
    }

    @Test
    void recordRateLimit_blocksUntilRetryAfterPlusBufferAndPublishesEvent() {
        var guard = new TelegramRateLimitGuard(0L, 0L, eventSink);
        Instant before = Instant.now();
        Instant until = guard.recordRateLimit(10L, new RuntimeException("429 Too Many Requests: retry after 30"));

        assertTrue(until.isAfter(before.plusSeconds(33)));
        assertTrue(guard.isBlocked(10L));
        assertThrows(TelegramRateLimitGuard.TelegramRateLimitedException.class, () -> guard.acquireHistoryPermit(10L));
        assertThrows(TelegramRateLimitGuard.TelegramRateLimitedException.class, () -> guard.acquireDownloadPermit(10L));

        verify(eventSink).publish(any(ConnectorEvent.AccountRateLimitedEvent.class));
    }

    @Test
    void initializeFromAccount_restoresActiveRateLimitFromContext() {
        ConnectorAccountContext acc = new ConnectorAccountContext(
                22L, 1L, ProviderType.TELEGRAM, "+7000", null, null, Instant.now().plusSeconds(120));

        var guard = new TelegramRateLimitGuard(0L, 0L, eventSink);
        guard.initializeFromAccount(acc);

        assertTrue(guard.isBlocked(22L));
        assertNotNull(guard.getBlockedUntil(22L));
    }

    @Test
    void acquireHistoryPermit_enforcesMinInterval() throws Exception {
        var guard = new TelegramRateLimitGuard(150L, 50L, eventSink);
        long t0 = System.nanoTime();
        try (var ignored = guard.acquireHistoryPermit(1L)) {
            // immediate
        }
        try (var ignored = guard.acquireHistoryPermit(1L)) {
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
            assertTrue(elapsedMs >= 130, "Expected >=130ms between history permits, got " + elapsedMs);
        }
    }

    @Test
    void isRateLimitError_detectsTelegramError429() {
        var guard = new TelegramRateLimitGuard(0L, 0L, eventSink);
        TdApi.Error err = new TdApi.Error(429, "Too Many Requests: retry after 90");
        assertTrue(guard.isRateLimitError(new TelegramError(err)));
        assertEquals(90, guard.parseRetryAfterSeconds(new TelegramError(err)));
    }
}
