package ru.net.messenger.connector;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Общая защита от SSRF для коннекторов: валидация схемы URL, диапазона портов
 * и блокировка приватных, loopback, link-local, multicast, CGNAT и ULA-адресов.
 * В dev-профиле (app.security.allow-private-hosts=true) допускаются локальные/LAN-адреса.
 */
@Component
public class ConnectorNetworkGuard {

    private static volatile boolean allowPrivateHosts = false;

    public ConnectorNetworkGuard(
            @Value("${app.security.allow-private-hosts:false}") boolean allowPrivateHosts
    ) {
        ConnectorNetworkGuard.allowPrivateHosts = allowPrivateHosts;
    }

    public static URI validateHttpUrl(String rawUrl, String label) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, label + " URL must not be blank");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid " + label + " URL", e);
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, label + " URL must use http or https");
        }
        int port = uri.getPort();
        if (port == -1) {
            port = "https".equals(scheme) ? 443 : 80;
        }
        validateHostAndPort(uri.getHost(), port, label);
        return uri;
    }

    public static void validateHostAndPort(String host, int port, String protocolLabel) {
        if (port < 1 || port > 65535) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    protocolLabel + " port must be between 1 and 65535"
            );
        }
        if (host == null || host.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    protocolLabel + " host must not be blank"
            );
        }
        String trimmedHost = host.trim();
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(trimmedHost);
        } catch (UnknownHostException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unable to resolve " + protocolLabel + " host: " + trimmedHost,
                    e
            );
        }
        if (addresses.length == 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unable to resolve " + protocolLabel + " host: " + trimmedHost
            );
        }
        for (InetAddress address : addresses) {
            if (isDisallowedAddress(address)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        protocolLabel + " host resolves to a disallowed private or internal address"
                );
            }
        }
    }

    private static boolean isDisallowedAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLinkLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        if (allowPrivateHosts) {
            return false;
        }
        if (address.isLoopbackAddress() || address.isSiteLocalAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            if (first == 100 && (second >= 64 && second <= 127)) {
                return true;
            }
            if (first == 0) {
                return true;
            }
        } else if (bytes.length == 16) {
            if ((bytes[0] & 0xFE) == 0xFC) {
                return true;
            }
        }
        return false;
    }
}
