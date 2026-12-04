package ru.net.messenger.dto;

import jakarta.validation.constraints.NotNull;

public record ForwardMessageRequest(
        @NotNull Long targetChatId
) {
}
