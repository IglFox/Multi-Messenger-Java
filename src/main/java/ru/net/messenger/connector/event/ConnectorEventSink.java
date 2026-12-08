package ru.net.messenger.connector.event;

import jakarta.annotation.PreDestroy;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Неблокирующий диспетчер событий коннекторов поверх ApplicationEventPublisher и виртуальных потоков.
 * Гарантирует, что callback-потоки TDLib и WebSocket-потоки Mattermost никогда не блокируются на БД.
 */
@Component
public class ConnectorEventSink {

    private final ApplicationEventPublisher eventPublisher;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ConnectorEventSink(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    public void publish(ConnectorEvent event) {
        if (event == null) {
            return;
        }
        executor.execute(() -> eventPublisher.publishEvent(event));
    }

    @PreDestroy
    void shutdown() {
        executor.close();
    }
}
