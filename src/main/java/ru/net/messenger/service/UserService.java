package ru.net.messenger.service;

import org.springframework.http.HttpStatus;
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

    // Constructor Injection: Spring сам передаёт прокси-реализацию UserRepository
    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<UserDto> findAll() {
        return userRepository.findAll()
                .stream()
                .map(user -> UserDto.from(user))
                .toList();
    }

    @Transactional
    public UserDto create(CreateUserRequest request) {
        if (userRepository.existsByUsernameOrEmail(request.username(), request.email())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username or email already exists");
        }

        // На следующем шаге (Spring Security) заменим это на BCryptPasswordEncoder
        String placeholderHash = "TEMP_HASH_" + request.password().hashCode();
        User saved = userRepository.save(new User(request.username(), request.email(), placeholderHash));
        return UserDto.from(saved);
    }
}
