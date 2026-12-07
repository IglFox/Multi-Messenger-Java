package ru.net.messenger.connector;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.User;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.repo.ConnectedAccountRepository;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConnectorStartupListenerTest {

    @Mock ConnectedAccountRepository accountRepository;
    @Mock ConnectorRegistry connectorRegistry;
    @Mock MessengerConnector telegramConnector;
    @Mock MessengerConnector mattermostConnector;

    @InjectMocks ConnectorStartupListener listener;

    @Test
    void onApplicationReady_restoresActiveAccountsAndIsolatesFailures() throws Exception {
        User user = new User("alice", "alice@example.com", "hash");
        ConnectedAccount tg = new ConnectedAccount(user, ProviderType.TELEGRAM, "+7999");
        ConnectedAccount mm = new ConnectedAccount(user, ProviderType.MATTERMOST, "mm");

        when(accountRepository.findAllByStatus(AccountStatus.ACTIVE)).thenReturn(List.of(tg, mm));
        when(connectorRegistry.find(ProviderType.TELEGRAM)).thenReturn(Optional.of(telegramConnector));
        when(connectorRegistry.find(ProviderType.MATTERMOST)).thenReturn(Optional.of(mattermostConnector));

        CountDownLatch latch = new CountDownLatch(2);
        doAnswer(inv -> {
            latch.countDown();
            throw new RuntimeException("Decryption failed");
        }).when(mattermostConnector).restoreActiveSession(mm);

        doAnswer(inv -> {
            latch.countDown();
            return null;
        }).when(telegramConnector).restoreActiveSession(tg);

        listener.onApplicationReady();

        assertTrue(latch.await(3, TimeUnit.SECONDS));
        verify(telegramConnector).restoreActiveSession(tg);
        verify(mattermostConnector).restoreActiveSession(mm);
    }
}
