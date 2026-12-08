package ru.net.messenger.connector;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.enums.ProviderType;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ConnectorRegistryTest {

    @Test
    void findAndGetRequired_registeredProvider_returnsConnector() {
        MessengerConnector telegram = mock(MessengerConnector.class);
        when(telegram.providerType()).thenReturn(ProviderType.TELEGRAM);

        ConnectorRegistry registry = new ConnectorRegistry(List.of(telegram));

        assertTrue(registry.find(ProviderType.TELEGRAM).isPresent());
        assertSame(telegram, registry.getRequired(ProviderType.TELEGRAM));
    }

    @Test
    void getRequired_missingProvider_throwsNotImplemented() {
        ConnectorRegistry registry = new ConnectorRegistry(List.of());

        assertTrue(registry.find(ProviderType.EMAIL).isEmpty());
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> registry.getRequired(ProviderType.EMAIL));
        assertEquals(HttpStatus.NOT_IMPLEMENTED, ex.getStatusCode());
    }
}
