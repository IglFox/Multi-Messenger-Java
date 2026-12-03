package ru.net.messenger.dto;

import ru.net.messenger.domain.User;

import java.time.Instant;

/**
 * Выходной DTO пользователя: отдаём наружу только безопасные поля без passwordHash.
 */
public record UserDto(
        Long id,
        String username,
        String email,
        Instant createdAt
) {
    public static UserDto from(User user) {
        return new UserDto(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getCreatedAt()
        );
    }
}
