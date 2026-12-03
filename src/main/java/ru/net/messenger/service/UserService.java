package ru.net.messenger.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.User;
import ru.net.messenger.dto.CreateUserRequest;
import ru.net.messenger.dto.UserDto;
import ru.net.messenger.repo.UserRepository;

import java.util.List;

/**
 * Слой бизнес-логики для работы с пользователями.
 */
@Service
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    // Constructor Injection: Spring сам передаёт прокси-реализацию UserRepository и бин PasswordEncoder
    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public List<UserDto> findAll() {
        return userRepository.findAll()
                .stream()
                .map(UserDto::from)
                .toList();
    }

    @Transactional
    public UserDto create(CreateUserRequest request) {
        if (userRepository.existsByUsernameOrEmail(request.username(), request.email())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username or email already exists");
        }

        String hash = passwordEncoder.encode(request.password());
        User saved = userRepository.save(new User(request.username(), request.email(), hash));
        return UserDto.from(saved);
    }
}
