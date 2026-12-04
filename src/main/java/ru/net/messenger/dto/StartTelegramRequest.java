package ru.net.messenger.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record StartTelegramRequest(
        @NotBlank
        @Pattern(regexp = "^\\+?[1-9]\\d{6,14}$", message = "Phone must be in international format, e.g. +79991234567")
        String phone
) {
}
