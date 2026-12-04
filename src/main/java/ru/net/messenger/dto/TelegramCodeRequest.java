package ru.net.messenger.dto;

import jakarta.validation.constraints.NotBlank;

public record TelegramCodeRequest(
        @NotBlank String code
) {
}
