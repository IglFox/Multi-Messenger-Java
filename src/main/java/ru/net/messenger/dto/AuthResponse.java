package ru.net.messenger.dto;

/**
 * Ответ при успешной аутентификации (JWT-токен + данные пользователя).
 */
public record AuthResponse(
        String accessToken,
        Long userId,
        String username
) {
}
