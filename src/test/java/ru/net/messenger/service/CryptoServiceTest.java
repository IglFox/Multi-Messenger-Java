package ru.net.messenger.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class CryptoServiceTest {

    private CryptoService cryptoService;

    @BeforeEach
    void setUp() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String base64Key = Base64.getEncoder().encodeToString(key);
        cryptoService = new CryptoService(base64Key);
    }

    @Test
    void constructor_invalidKeyLength_throwsIllegalArgumentException() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> new CryptoService(shortKey)
        );

        assertTrue(ex.getMessage().contains("32 bytes"));
    }

    @Test
    void constructor_invalidBase64Key_throwsIllegalArgumentException() {
        String key = "not-valid-base64!!!";

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> new CryptoService(key)
        );

        assertTrue(ex.getMessage().contains("Illegal base64"));
    }

    @Test
    void decrypt_invalidKeyVersion_throwsIllegalArgumentException() {
        String payload = "v-1:somePayload";
        String aad = "user:email";

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> cryptoService.decrypt(payload, aad)
        );

        assertTrue(ex.getMessage().contains("Unsupported encryption key version"));

    }

    @Test
    void decrypt_invalidCipherTextLength_throwsIllegalStateException() {
        String aad = "user:email";
        String payload = "v1:AQIDBA==";

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> cryptoService.decrypt(payload, aad)
        );
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
        assertTrue(ex.getCause().getMessage().contains("Ciphertext is too short"));
    }

    @Test
    void decrypt_invalidAADinfo_throwsIllegalStateException() {
        String aad1 = "user1:email1";
        String aad2 = "user2:email2";
        String secret = "my-super-secret-password";

        String payload = cryptoService.encrypt(secret, aad1);

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> cryptoService.decrypt(payload, aad2)
        );

        assertInstanceOf(GeneralSecurityException.class, ex.getCause());
        assertTrue(ex.getCause().getMessage().contains("Tag mismatch"));

    }

    @Test
    void decrypt_invalidKey_throwsIllegalStateException() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String base64Key = Base64.getEncoder().encodeToString(key);
        CryptoService service = new CryptoService(base64Key);

        String aad = "user:email";
        String secret = "my-super-secret-password";
        String payload = cryptoService.encrypt(secret, aad);

        assertThrows(
                IllegalStateException.class,
                () -> service.decrypt(payload, aad)
        );
    }

    @Test
    void decrypt_tamperedCiphertext_throwsIllegalStateException() {
        String aad = "user:email";
        String encrypted = cryptoService.encrypt("my-super-secret-password", aad);

        byte[] combined = Base64.getDecoder().decode(encrypted.substring(3));
        combined[combined.length - 1] ^= 0x01;
        String tampered = "v1:" + Base64.getEncoder().encodeToString(combined);

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> cryptoService.decrypt(tampered, aad)
        );

        assertInstanceOf(GeneralSecurityException.class, ex.getCause());
    }

    @Test
    void decrypt_nullInPayload_returnNull() {
        String payload = null;
        String aad = "user:email";
        String decrypted = cryptoService.decrypt(payload, aad);

        assertNull(decrypted);
    }

    @Test
    void decrypt_invalidBase64_throwsIllegalStateException() {
        String payload = "v1:not-valid-base64!!!";
        String aad = "user:email";

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> cryptoService.decrypt(payload, aad)
        );

        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    }

    @Test
    void encryptDecrypt_emptyString_returnsEmptyString() {
        String secret = "";
        String aad = "user:email";

        String encrypted = cryptoService.encrypt(secret, aad);
        String decrypted = cryptoService.decrypt(encrypted, aad);

        assertTrue(encrypted.startsWith("v1:"));
        assertEquals(secret, decrypted);
    }

    @Test
    void encryptDecrypt_utf8AndEmoji_returnsPlaintext() {
        String secret = "пароль🔐с-кириллицей";
        String aad = "пользователь:почта";

        String encrypted = cryptoService.encrypt(secret, aad);
        String decrypted = cryptoService.decrypt(encrypted, aad);

        assertTrue(encrypted.startsWith("v1:"));
        assertNotEquals(secret, encrypted);
        assertEquals(secret, decrypted);
    }

    @Test
    void encrypt_nullInPlainText_returnNull() {
        String secret = null;
        String aad = "user:email";
        String encrypted = cryptoService.encrypt(secret, aad);

        assertNull(encrypted);
    }

    @Test
    void encryptDecrypt_validData_returnsPlaintext() {
        String secret = "my-super-secret-password";
        String aad = "user:email";

        String encrypted = cryptoService.encrypt(secret, aad);
        String decrypted = cryptoService.decrypt(encrypted, aad);

        assertTrue(encrypted.startsWith("v1:"));
        assertNotEquals(secret, encrypted);
        assertEquals(secret, decrypted);
    }

    @Test
    void encrypt_checkUniqueIV() {
        String aad = "user:email";
        String secret = "my-super-secret-password";
        String payload1 = cryptoService.encrypt(secret, aad);
        String payload2 = cryptoService.encrypt(secret, aad);

        assertEquals(secret, cryptoService.decrypt(payload1, aad));
        assertEquals(secret, cryptoService.decrypt(payload2, aad));
        assertNotEquals(payload1, payload2);
    }

    @Test
    void encrypt_decrypt_nullInAAD_notThrowsNullPointerException() {
        String aad = null;
        String secret = "my-super-secret-password";
        String encrypted = cryptoService.encrypt(secret, aad);
        String decrypted = cryptoService.decrypt(encrypted, aad);

        assertTrue(encrypted.startsWith("v1:"));
        assertNotEquals(secret, encrypted);
        assertEquals(secret, decrypted);
    }
}