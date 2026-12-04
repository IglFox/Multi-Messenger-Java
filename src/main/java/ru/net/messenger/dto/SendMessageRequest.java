package ru.net.messenger.dto;

import jakarta.validation.constraints.NotBlank;

public record SendMessageRequest(
        @NotBlank String body,
        String subject,
        Long replyToMessageId
) {
    public SendMessageRequest(String body, String subject) {
        this(body, subject, null);
    }
}
