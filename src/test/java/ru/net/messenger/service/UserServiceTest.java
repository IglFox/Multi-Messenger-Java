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
import ru.net.messenger.domain.User;
import ru.net.messenger.dto.CreateUserRequest;
import ru.net.messenger.dto.UserDto;
import ru.net.messenger.repo.UserRepository;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock UserRepository userRepository;
    @Mock PasswordEncoder passwordEncoder;

    @InjectMocks UserService userService;

    @Test
    void create_newUser_hashesPasswordAndSaves() {
        CreateUserRequest req = new CreateUserRequest("bob", "bob@example.com", "rawPass");
        when(userRepository.existsByUsernameOrEmail("bob", "bob@example.com")).thenReturn(false);
        when(passwordEncoder.encode("rawPass")).thenReturn("bcryptHash");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", 11L);
            return u;
        });

        UserDto dto = userService.create(req);

        assertEquals(11L, dto.id());
        assertEquals("bob", dto.username());
        assertEquals("bob@example.com", dto.email());
        verify(passwordEncoder).encode("rawPass");
    }

    @Test
    void create_duplicateUsernameOrEmail_throwsConflict() {
        when(userRepository.existsByUsernameOrEmail("bob", "bob@example.com")).thenReturn(true);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> userService.create(new CreateUserRequest("bob", "bob@example.com", "rawPass")));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(userRepository, never()).save(any());
    }
}
