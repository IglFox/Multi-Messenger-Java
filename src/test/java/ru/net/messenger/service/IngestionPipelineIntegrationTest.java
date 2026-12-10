package ru.net.messenger.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.capability.HistoryLoader;
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.event.ConnectorEventSink;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.connector.model.HistoryPageResult;
import ru.net.messenger.connector.model.IngestionSource;
import ru.net.messenger.domain.Chat;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.User;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.HistoryLoadResponse;
import ru.net.messenger.repo.ChatRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.repo.MessageRepository;
import ru.net.messenger.repo.UserRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "app.connectors.auto-start=false",
        "app.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "app.encryption.key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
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

    @Autowired
    private HistorySyncService historySyncService;

    @Autowired
    private IngestionService ingestionService;

    @MockitoBean
    private ConnectorRegistry connectorRegistry;

    @MockitoBean
    private RealtimeEventService realtimeEventService;

    @Test
    void shouldProcessChatUpsertAndMessageInOrderAgainstPostgres() {
        String suffix = String.valueOf(System.nanoTime());
        User user = userRepository.save(new User("tc-user-" + suffix, "tc-user-" + suffix + "@example.com", "hash"));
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

    @Test
    void shouldPersistHistoryBatchAndSyncStateInPostgres() {
        String suffix = String.valueOf(System.nanoTime());
        User user = userRepository.save(new User("tc-hist-" + suffix, "tc-hist-" + suffix + "@example.com", "hash"));
        ConnectedAccount account = new ConnectedAccount(user, ProviderType.MATTERMOST, "MM History");
        account.setStatus(AccountStatus.ACTIVE);
        account = accountRepository.save(account);

        Chat chat = chatRepository.save(new Chat(account, "hist-chat-1", ChatType.GROUP, "History Chat"));

        HistoryLoader loader = mock(HistoryLoader.class);
        when(connectorRegistry.findHistoryLoader(ProviderType.MATTERMOST)).thenReturn(Optional.of(loader));
        when(loader.loadHistoryBefore(any(), any())).thenReturn(HistoryPageResult.success(
                List.of(new ExternalMessageDto(
                        "hist-msg-1",
                        "sender-1",
                        "Bob",
                        null,
                        "Older message",
                        MessageDirection.INCOMING,
                        Instant.parse("2026-01-01T09:00:00Z"),
                        null,
                        null,
                        null,
                        null
                )),
                "cursor-1",
                false
        ));

        HistoryLoadResponse response = historySyncService.loadOlderHistory(user.getId(), chat.getId(), 20);

        assertThat(response.status()).isEqualTo(HistoryLoadResponse.Status.OK);
        assertThat(response.loadedCount()).isEqualTo(1);
        assertThat(response.hasMore()).isTrue();

        Chat updated = chatRepository.findById(chat.getId()).orElseThrow();
        assertThat(updated.getHistorySyncCursor()).isEqualTo("cursor-1");
        assertThat(updated.isHistoryFullySynced()).isFalse();
        assertThat(updated.getLastSyncedAt()).isNotNull();
        assertThat(messageRepository.findByChatIdAndExternalMessageId(chat.getId(), "hist-msg-1")).isPresent();
    }

    @Test
    void shouldPersistRealtimeIncomingMessageAndIncrementUnreadCountWithoutLazyInitFailure() {
        String suffix = String.valueOf(System.nanoTime());
        User user = userRepository.save(new User("tc-rt-" + suffix, "tc-rt-" + suffix + "@example.com", "hash"));
        ConnectedAccount account = new ConnectedAccount(user, ProviderType.TELEGRAM, "TG Test");
        account.setStatus(AccountStatus.ACTIVE);
        account = accountRepository.save(account);

        Chat chat = chatRepository.save(new Chat(account, "-1001691156186", ChatType.GROUP, "TG Group"));
        assertThat(chat.getUnreadCount()).isZero();

        Instant t1 = Instant.parse("2026-02-01T12:00:00Z");
        ingestionService.ingestMessage(new ConnectorEvent.MessageUpsertedEvent(
                account.getId(),
                "-1001691156186",
                "TG Group",
                ChatType.GROUP,
                new ExternalMessageDto(
                        "tg-msg-1",
                        "tg-user-1",
                        "Alice",
                        null,
                        "Realtime incoming 1",
                        MessageDirection.INCOMING,
                        t1,
                        null,
                        null,
                        null,
                        null,
                        null
                ),
                IngestionSource.REALTIME
        ));

        Chat afterFirst = chatRepository.findById(chat.getId()).orElseThrow();
        assertThat(afterFirst.getUnreadCount()).isEqualTo(1);
        assertThat(afterFirst.getLastMessageAt()).isEqualTo(t1);
        assertThat(messageRepository.findByChatIdAndExternalMessageId(chat.getId(), "tg-msg-1")).isPresent();

        verify(realtimeEventService).notifyNewMessage(eq(user.getId()), any());
        verify(realtimeEventService).notifyChatReadState(user.getId(), chat.getId(), null, null, 1);

        Instant t2 = Instant.parse("2026-02-01T12:01:00Z");
        ingestionService.ingestMessage(new ConnectorEvent.MessageUpsertedEvent(
                account.getId(),
                "-1001691156186",
                "TG Group",
                ChatType.GROUP,
                new ExternalMessageDto(
                        "tg-msg-2",
                        "tg-user-2",
                        "Bob",
                        null,
                        "Realtime incoming 2",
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

        Chat afterSecond = chatRepository.findById(chat.getId()).orElseThrow();
        assertThat(afterSecond.getUnreadCount()).isEqualTo(2);
        assertThat(afterSecond.getLastMessageAt()).isEqualTo(t2);
        assertThat(messageRepository.findByChatIdAndExternalMessageId(chat.getId(), "tg-msg-2")).isPresent();
        verify(realtimeEventService).notifyChatReadState(user.getId(), chat.getId(), null, null, 2);
    }
}
