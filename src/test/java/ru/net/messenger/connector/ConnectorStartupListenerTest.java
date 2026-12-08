package ru.net.messenger.connector;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.domain.enums.ProviderType;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConnectorStartupListenerTest {

    @Mock ActiveAccountProvider activeAccountProvider;
    @Mock ConnectorRegistry connectorRegistry;
    @Mock MessengerConnector telegramConnector;
    @Mock MessengerConnector mattermostConnector;

    @InjectMocks ConnectorStartupListener listener;

    @Test
    void onApplicationReady_restoresActiveAccountsAndIsolatesFailures() throws Exception {
        ConnectorAccountContext tg = new ConnectorAccountContext(1L, 10L, ProviderType.TELEGRAM, "+7999", null, "./tdlib-sessions/u10/acc1", null);
        ConnectorAccountContext mm = new ConnectorAccountContext(2L, 10L, ProviderType.MATTERMOST, "mm", "enc", null, null);

        when(activeAccountProvider.findActiveAccounts()).thenReturn(List.of(tg, mm));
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
