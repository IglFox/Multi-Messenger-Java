package ru.net.messenger.dto;

import jakarta.validation.constraints.NotBlank;

public record EditMessageRequest(
        @NotBlank String body
) {
}
