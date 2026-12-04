package ru.net.messenger.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record ConnectMattermostRequest(
        @NotBlank
        @Pattern(regexp = "^https?://.+", message = "serverUrl must start with http:// or https://")
        String serverUrl,

        @NotBlank
        String accessToken
) {
}
