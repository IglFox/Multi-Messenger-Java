package ru.net.messenger.connector.event;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Неблокирующий диспетчер событий коннекторов поверх ApplicationEventPublisher и виртуальных потоков.
 * Гарантирует, что callback-потоки TDLib и WebSocket-потоки Mattermost никогда не блокируются на БД,
 * а все события одного аккаунта обрабатываются строго последовательно в порядке FIFO.
 */
@Component
public class ConnectorEventSink {

    private static final Logger log = LoggerFactory.getLogger(ConnectorEventSink.class);
    private static final Long FALLBACK_KEY = -1L;

    private final ApplicationEventPublisher eventPublisher;
    private final ConcurrentHashMap<Long, AccountDispatcher> dispatchers = new ConcurrentHashMap<>();
    private volatile boolean running = true;

    public ConnectorEventSink(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    public void publish(ConnectorEvent event) {
        if (event == null || !running) {
            return;
        }
        Long key = event.accountId() != null ? event.accountId() : FALLBACK_KEY;
        AccountDispatcher dispatcher = dispatchers.computeIfAbsent(key, AccountDispatcher::new);
        dispatcher.enqueue(event);
    }

    @PreDestroy
    void shutdown() {
        running = false;
        dispatchers.values().forEach(AccountDispatcher::stop);
    }

    private final class AccountDispatcher {
        private final Long accountId;
        private final BlockingQueue<ConnectorEvent> queue = new LinkedBlockingQueue<>();
        private final Thread worker;

        private AccountDispatcher(Long accountId) {
            this.accountId = accountId;
            this.worker = Thread.ofVirtual()
                    .name("connector-event-" + accountId)
                    .start(this::runLoop);
        }

        private void enqueue(ConnectorEvent event) {
            if (!queue.offer(event)) {
                log.warn("Dropped connector event {} for account {}", event.getClass().getSimpleName(), accountId);
            }
        }

        private void runLoop() {
            while (running || !queue.isEmpty()) {
                try {
                    ConnectorEvent event = queue.poll(200, TimeUnit.MILLISECONDS);
                    if (event == null) {
                        continue;
                    }
                    try {
                        eventPublisher.publishEvent(event);
                    } catch (Exception e) {
                        log.error("Failed to process connector event {} for account {}",
                                event.getClass().getSimpleName(), accountId, e);
                    }
                } catch (InterruptedException e) {
                    if (!running && queue.isEmpty()) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }

        private void stop() {
            worker.interrupt();
        }
    }
}
