package ru.net.messenger.connector.telegram;

import it.tdlight.client.TelegramError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.event.ConnectorEventSink;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Per-account защита от TDLib 429 (Too Many Requests / FLOOD_WAIT) и троттлинг сетевых вызовов
 * поверх Virtual Threads.
 */
@Component
public class TelegramRateLimitGuard {

    private static final Logger log = LoggerFactory.getLogger(TelegramRateLimitGuard.class);
    private static final Pattern RETRY_AFTER_PATTERN = Pattern.compile("(?i)(?:retry after|flood_wait[_:\\s]+)\\s*(\\d+)");
    private static final Pattern HTTP_429_PATTERN = Pattern.compile("(?i)(?:\\b429\\b|too many requests|flood_wait|retry after\\s+\\d+)");
    private static final int DEFAULT_RETRY_AFTER_SECONDS = 60;
    private static final int SAFETY_BUFFER_SECONDS = 5;
    private static final int MAX_REASON_LENGTH = 255;

    private final long historyMinIntervalMs;
    private final long downloadMinIntervalMs;
    private final ConnectorEventSink eventSink;

    private final ConcurrentHashMap<Long, AtomicReference<Instant>> blockedUntilByAccount = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Semaphore> historySemaphores = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, AtomicLong> lastHistoryCallNanos = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Semaphore> downloadSemaphores = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, AtomicLong> lastDownloadCallNanos = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ReentrantLock> downloadIntervalLocks = new ConcurrentHashMap<>();

    @Autowired
    public TelegramRateLimitGuard(
            @Value("${app.telegram.history-min-interval-ms:2000}") long historyMinIntervalMs,
            @Value("${app.telegram.download-min-interval-ms:500}") long downloadMinIntervalMs,
            ConnectorEventSink eventSink
    ) {
        this.historyMinIntervalMs = Math.max(0L, historyMinIntervalMs);
        this.downloadMinIntervalMs = Math.max(0L, downloadMinIntervalMs);
        this.eventSink = eventSink;
    }

    public void initializeFromAccount(ConnectorAccountContext account) {
        if (account == null) {
            return;
        }
        initializeFromContext(account.accountId(), account.rateLimitUntil());
    }

    public void initializeFromContext(Long accountId, Instant dbUntil) {
        if (accountId == null || dbUntil == null) {
            return;
        }
        if (Instant.now().isBefore(dbUntil)) {
            blockedUntilByAccount
                    .computeIfAbsent(accountId, id -> new AtomicReference<>())
                    .accumulateAndGet(dbUntil, (curr, next) -> (curr == null || next.isAfter(curr)) ? next : curr);
            log.info("Restored Telegram rate-limit pause for account {} until {}", accountId, dbUntil);
        }
    }

    public boolean isBlocked(Long accountId) {
        if (accountId == null) {
            return false;
        }
        AtomicReference<Instant> ref = blockedUntilByAccount.get(accountId);
        if (ref == null) {
            return false;
        }
        Instant until = ref.get();
        return until != null && Instant.now().isBefore(until);
    }

    public Instant getBlockedUntil(Long accountId) {
        if (accountId == null) {
            return null;
        }
        AtomicReference<Instant> ref = blockedUntilByAccount.get(accountId);
        if (ref == null) {
            return null;
        }
        Instant until = ref.get();
        return (until != null && Instant.now().isBefore(until)) ? until : null;
    }

    public boolean isRateLimitError(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof TelegramError tgErr && (tgErr.getErrorCode() == 429 || tgErr.getErrorCode() == 420)) {
                return true;
            }
            String msg = current.getMessage();
            if (msg != null && HTTP_429_PATTERN.matcher(msg).find()) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    public int parseRetryAfterSeconds(Throwable error) {
        Throwable current = error;
        while (current != null) {
            String msg = current.getMessage();
            if (msg != null) {
                Matcher matcher = RETRY_AFTER_PATTERN.matcher(msg);
                if (matcher.find()) {
                    try {
                        return Math.max(1, Integer.parseInt(matcher.group(1)));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            current = current.getCause();
        }
        return DEFAULT_RETRY_AFTER_SECONDS;
    }

    public Instant recordRateLimit(Long accountId, Throwable error) {
        int retryAfter = parseRetryAfterSeconds(error);
        Instant blockedUntil = Instant.now().plusSeconds((long) retryAfter + SAFETY_BUFFER_SECONDS);
        String reason = extractReason(error, retryAfter);

        if (accountId != null) {
            blockedUntilByAccount
                    .computeIfAbsent(accountId, id -> new AtomicReference<>())
                    .accumulateAndGet(blockedUntil, (curr, next) -> (curr == null || next.isAfter(curr)) ? next : curr);

            log.warn("TDLib 429 rate-limit for account {}: retryAfter={}s, blockedUntil={}, reason={}",
                    accountId, retryAfter, blockedUntil, reason);

            persistAndNotify(accountId, blockedUntil, reason);
        }
        return blockedUntil;
    }

    /**
     * Получает разрешение для сетевого вызова GetChatHistory(onlyLocal=false) или LoadChats.
     * Семафор Semaphore(1, true) + минимальный интервал historyMinIntervalMs.
     */
    public Permit acquireHistoryPermit(Long accountId) throws InterruptedException, TelegramRateLimitedException {
        ensureNotBlocked(accountId);
        Semaphore semaphore = historySemaphores.computeIfAbsent(accountId, id -> new Semaphore(1, true));
        long waitStartNanos = System.nanoTime();
        semaphore.acquire();
        boolean handedOff = false;
        try {
            ensureNotBlocked(accountId);
            long semWaitMs = (System.nanoTime() - waitStartNanos) / 1_000_000L;
            long intervalSleepMs = enforceMinInterval(
                    lastHistoryCallNanos.computeIfAbsent(accountId, id -> new AtomicLong(0L)),
                    historyMinIntervalMs
            );
            log.debug("Acquired TG history permit for account {}: semaphoreWaitMs={}, intervalSleepMs={}",
                    accountId, semWaitMs, intervalSleepMs);
            handedOff = true;
            return semaphore::release;
        } finally {
            if (!handedOff) {
                semaphore.release();
            }
        }
    }

    /**
     * Получает разрешение для сетевого вызова DownloadFile (priority = 1).
     * Семафор Semaphore(2, true) + минимальный интервал downloadMinIntervalMs (500 мс).
     */
    public Permit acquireDownloadPermit(Long accountId) throws InterruptedException, TelegramRateLimitedException {
        ensureNotBlocked(accountId);
        Semaphore semaphore = downloadSemaphores.computeIfAbsent(accountId, id -> new Semaphore(2, true));
        long waitStartNanos = System.nanoTime();
        semaphore.acquire();
        boolean handedOff = false;
        try {
            ensureNotBlocked(accountId);
            long semWaitMs = (System.nanoTime() - waitStartNanos) / 1_000_000L;
            AtomicLong lastNanos = lastDownloadCallNanos.computeIfAbsent(accountId, id -> new AtomicLong(0L));
            ReentrantLock intervalLock = downloadIntervalLocks.computeIfAbsent(accountId, id -> new ReentrantLock());
            long intervalSleepMs;
            intervalLock.lock();
            try {
                intervalSleepMs = enforceMinInterval(lastNanos, downloadMinIntervalMs);
            } finally {
                intervalLock.unlock();
            }
            log.debug("Acquired TG download permit for account {}: semaphoreWaitMs={}, intervalSleepMs={}",
                    accountId, semWaitMs, intervalSleepMs);
            handedOff = true;
            return semaphore::release;
        } finally {
            if (!handedOff) {
                semaphore.release();
            }
        }
    }

    private void ensureNotBlocked(Long accountId) throws TelegramRateLimitedException {
        Instant until = getBlockedUntil(accountId);
        if (until != null) {
            throw new TelegramRateLimitedException(accountId, until);
        }
    }

    private long enforceMinInterval(AtomicLong lastCallNanos, long minIntervalMs) throws InterruptedException {
        if (minIntervalMs <= 0L) {
            lastCallNanos.set(System.nanoTime());
            return 0L;
        }
        long last = lastCallNanos.get();
        long sleptMs = 0L;
        if (last > 0L) {
            long elapsedMs = (System.nanoTime() - last) / 1_000_000L;
            long remainingMs = minIntervalMs - elapsedMs;
            if (remainingMs > 0L) {
                Thread.sleep(remainingMs);
                sleptMs = remainingMs;
            }
        }
        lastCallNanos.set(System.nanoTime());
        return sleptMs;
    }

    private void persistAndNotify(Long accountId, Instant blockedUntil, String reason) {
        if (eventSink != null) {
            eventSink.publish(new ConnectorEvent.AccountRateLimitedEvent(
                    accountId, ProviderType.TELEGRAM, blockedUntil, reason));
        }
    }

    private String extractReason(Throwable error, int retryAfter) {
        Throwable current = error;
        while (current != null) {
            String msg = current.getMessage();
            if (msg != null && !msg.isBlank()) {
                return msg.length() > MAX_REASON_LENGTH ? msg.substring(0, MAX_REASON_LENGTH) : msg;
            }
            current = current.getCause();
        }
        return "Too Many Requests: retry after " + retryAfter;
    }

    @FunctionalInterface
    public interface Permit extends AutoCloseable {
        @Override
        void close();
    }

    public static final class TelegramRateLimitedException extends Exception {
        private final Long accountId;
        private final Instant blockedUntil;

        public TelegramRateLimitedException(Long accountId, Instant blockedUntil) {
            super("Telegram account " + accountId + " is rate-limited until " + blockedUntil);
            this.accountId = accountId;
            this.blockedUntil = blockedUntil;
        }

        public Long getAccountId() {
            return accountId;
        }

        public Instant getBlockedUntil() {
            return blockedUntil;
        }
    }
}
