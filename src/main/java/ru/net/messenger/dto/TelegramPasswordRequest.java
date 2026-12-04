package ru.net.messenger.dto;

import jakarta.validation.constraints.NotBlank;

public record TelegramPasswordRequest(
        @NotBlank String password
) {
}
