package ru.net.messenger.connector;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.*;

class ConnectorNetworkGuardTest {

    @Test
    void validateHttpUrl_loopbackBlockedWhenPrivateHostsDisabled() {
        new ConnectorNetworkGuard(false);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> ConnectorNetworkGuard.validateHttpUrl("http://127.0.0.1:8065", "Mattermost"));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void validateHttpUrl_loopbackAllowedWhenPrivateHostsEnabled() {
        new ConnectorNetworkGuard(true);

        URI uri = ConnectorNetworkGuard.validateHttpUrl("http://127.0.0.1:8065", "Mattermost");
        assertEquals("127.0.0.1", uri.getHost());
        assertEquals(8065, uri.getPort());
    }

    @Test
    void validateHttpUrl_rejectsNonHttpSchemesAndBlankUrls() {
        new ConnectorNetworkGuard(false);

        assertThrows(ResponseStatusException.class,
                () -> ConnectorNetworkGuard.validateHttpUrl("file:///etc/passwd", "Mattermost"));
        assertThrows(ResponseStatusException.class,
                () -> ConnectorNetworkGuard.validateHttpUrl("ftp://example.com", "Mattermost"));
        assertThrows(ResponseStatusException.class,
                () -> ConnectorNetworkGuard.validateHttpUrl("   ", "Mattermost"));
    }

    @Test
    void validateHostAndPort_rejectsInvalidPortsAndLinkLocal() {
        new ConnectorNetworkGuard(true);

        assertThrows(ResponseStatusException.class,
                () -> ConnectorNetworkGuard.validateHostAndPort("127.0.0.1", 0, "IMAP"));
        assertThrows(ResponseStatusException.class,
                () -> ConnectorNetworkGuard.validateHostAndPort("127.0.0.1", 70000, "IMAP"));
        assertThrows(ResponseStatusException.class,
                () -> ConnectorNetworkGuard.validateHostAndPort("169.254.169.254", 80, "HTTP"));
    }
}
