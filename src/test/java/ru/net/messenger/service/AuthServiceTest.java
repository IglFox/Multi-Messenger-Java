package ru.net.messenger.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.config.JwtService;
import ru.net.messenger.domain.User;
import ru.net.messenger.dto.AuthResponse;
import ru.net.messenger.dto.CreateUserRequest;
import ru.net.messenger.dto.LoginRequest;
import ru.net.messenger.dto.UserDto;
import ru.net.messenger.repo.UserRepository;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock UserRepository userRepository;
    @Mock UserService userService;
    @Mock PasswordEncoder passwordEncoder;
    @Mock JwtService jwtService;

    @InjectMocks AuthService authService;

    @Test
    void register_delegatesToUserService() {
        CreateUserRequest req = new CreateUserRequest("alice", "alice@example.com", "secret123");
        UserDto expected = new UserDto(1L, "alice", "alice@example.com", null);
        when(userService.create(req)).thenReturn(expected);

        assertEquals(expected, authService.register(req));
    }

    @Test
    void login_validCredentials_returnsJwtAuthResponse() {
        User user = new User("alice", "alice@example.com", "hashed");
        ReflectionTestUtils.setField(user, "id", 7L);
        when(userRepository.findByUsernameOrEmail("alice", "alice")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("secret123", "hashed")).thenReturn(true);
        when(jwtService.generateToken(7L, "alice")).thenReturn("jwt-token");

        AuthResponse response = authService.login(new LoginRequest("alice", "secret123"));

        assertEquals("jwt-token", response.accessToken());
        assertEquals(7L, response.userId());
        assertEquals("alice", response.username());
    }

    @Test
    void login_unknownUserOrWrongPassword_throwsUnauthorized() {
        when(userRepository.findByUsernameOrEmail("nobody", "nobody")).thenReturn(Optional.empty());
        ResponseStatusException missing = assertThrows(ResponseStatusException.class,
                () -> authService.login(new LoginRequest("nobody", "pass")));
        assertEquals(HttpStatus.UNAUTHORIZED, missing.getStatusCode());

        User user = new User("alice", "alice@example.com", "hashed");
        when(userRepository.findByUsernameOrEmail("alice", "alice")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrong", "hashed")).thenReturn(false);
        ResponseStatusException badPass = assertThrows(ResponseStatusException.class,
                () -> authService.login(new LoginRequest("alice", "wrong")));
        assertEquals(HttpStatus.UNAUTHORIZED, badPass.getStatusCode());
    }
}
