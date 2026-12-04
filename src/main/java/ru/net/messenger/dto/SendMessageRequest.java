package ru.net.messenger.dto;

import jakarta.validation.constraints.NotBlank;

public record SendMessageRequest(
        @NotBlank String body,
        String subject
) {
}
