package ru.net.messenger.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record ConnectEmailRequest(
        @NotBlank @Email String email,
        @NotBlank String imapHost,
        @Min(1) @Max(65535) int imapPort,
        @NotBlank String smtpHost,
        @Min(1) @Max(65535) int smtpPort,
        @NotBlank String appPassword
) {
}
