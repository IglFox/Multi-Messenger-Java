package ru.net.messenger.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Запрос на вход по username или email.
 */
public record LoginRequest(
        @NotBlank String login,
        @NotBlank String password
) {
}
