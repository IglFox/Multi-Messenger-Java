package ru.net.messenger.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.event.ConnectorEventSink;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.IngestionSource;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.User;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.repo.MessageRepository;
import ru.net.messenger.repo.UserRepository;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "app.connectors.auto-start=false"
})
@Testcontainers(disabledWithoutDocker = true)
class IngestionPipelineIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private ConnectorEventSink eventSink;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ConnectedAccountRepository accountRepository;

    @Autowired
    private ChatRepository chatRepository;

    @Autowired
    private MessageRepository messageRepository;

    @MockitoBean
    private RealtimeEventService realtimeEventService;

    @Test
    void shouldProcessChatUpsertAndMessageInOrderAgainstPostgres() {
        User user = userRepository.save(new User("tc-user-" + System.nanoTime(), "hash", "Test User"));
        ConnectedAccount account = new ConnectedAccount(user, ProviderType.MATTERMOST, "MM Test");
        account.setStatus(AccountStatus.ACTIVE);
        account = accountRepository.save(account);

        Instant t1 = Instant.parse("2026-01-01T10:00:00Z");
        Instant t2 = Instant.parse("2026-01-01T10:05:00Z");

        eventSink.publish(new ConnectorEvent.ChatUpsertedEvent(
                account.getId(),
                new ExternalChatDto("ext-chat-1", ChatType.GROUP, "Initial Title", t1, null, null, null)
        ));
        eventSink.publish(new ConnectorEvent.ChatUpsertedEvent(
                account.getId(),
                new ExternalChatDto("ext-chat-1", ChatType.GROUP, "Updated Title", t2, "/avatars/a.png", null, null)
        ));
        eventSink.publish(new ConnectorEvent.MessageUpsertedEvent(
                account.getId(),
                "ext-chat-1",
                "Updated Title",
                ChatType.GROUP,
                new ExternalMessageDto(
                        "ext-msg-1",
                        "sender-1",
                        "Alice",
                        null,
                        "Hello Postgres",
                        MessageDirection.INCOMING,
                        t2,
                        null,
                        null,
                        null,
                        null,
                        null
                ),
                IngestionSource.REALTIME
        ));

        Long accountId = account.getId();
        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            Chat chat = chatRepository.findByConnectedAccountIdAndExternalChatId(accountId, "ext-chat-1").orElse(null);
            assertThat(chat).isNotNull();
            assertThat(chat.getTitle()).isEqualTo("Updated Title");
            assertThat(chat.getAvatarPath()).isEqualTo("/avatars/a.png");
            assertThat(chat.getLastMessageAt()).isEqualTo(t2);
            assertThat(messageRepository.findByChatIdAndExternalMessageId(chat.getId(), "ext-msg-1")).isPresent();
        });

        verify(realtimeEventService).notifyNewMessage(eq(user.getId()), any());
    }
}
