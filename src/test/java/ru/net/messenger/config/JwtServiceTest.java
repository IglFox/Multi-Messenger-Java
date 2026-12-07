package ru.net.messenger.config;

import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
public class JwtServiceTest {

    private JwtService jwtService;
    private String base64Key;

    @BeforeEach
    void setup() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        base64Key = Base64.getEncoder().encodeToString(key);
        jwtService = new JwtService(base64Key, 1000);
    }

    @Test
    void validData_returnValidToken() {
        Long userId = 123L;
        String username = "foo";

        String token = jwtService.generateToken(userId, username);
        Claims data = jwtService.parseValidClaims(token);
        assertNotNull(data);
        assertEquals(username, data.getSubject());
        assertEquals(userId, data.get("userId", Long.class));
        assertNotNull(data.getExpiration());
    }

    @Test
    void parseValidClaims_expirationToken_returnNull() {
        JwtService expiredService = new JwtService(base64Key, -1000L);
        String token = expiredService.generateToken(123L, "foo");

        assertNull(expiredService.parseValidClaims(token));
    }

    @Test
    void parseValidClaims_tokenSignedWithAnotherKey_returnsNull() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String otherBase64Secret = Base64.getEncoder().encodeToString(key);

        JwtService other = new JwtService(otherBase64Secret, 3_600_000L);
        String token = other.generateToken(123L, "foo");

        assertNull(jwtService.parseValidClaims(token));
    }

    @Test
    void garbageToken_returnsNull() {
        assertNull(jwtService.parseValidClaims("not.a.jwt"));
        assertNull(jwtService.parseValidClaims(""));
        assertNull(jwtService.parseValidClaims(null));
    }

    @Test
    void constructor_nonStandardBase64Secret_throwsDecodingException() {
        assertThrows(io.jsonwebtoken.io.DecodingException.class,
                () -> new JwtService("not-valid-base64-with-dashes", 1000L));
    }

}
