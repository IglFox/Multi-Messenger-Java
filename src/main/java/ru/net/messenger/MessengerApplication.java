package ru.net.messenger;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@SpringBootApplication
@EnableAsync
public class MessengerApplication {

    public static void main(String[] args) {
        SpringApplication.run(MessengerApplication.class, args);
    }

    /**
     * Выделенный ограниченный пул для асинхронной обработки {@code IncomingMessageEvent},
     * чтобы транзакции БД не блокировали потоки TDLib/WebSocket.
     */
    @Bean(name = "incomingEventExecutor")
    public Executor incomingEventExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("incoming-event-");
        executor.initialize();
        return executor;
    }
}
