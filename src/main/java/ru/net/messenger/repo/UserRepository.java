package ru.net.messenger.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.net.messenger.domain.User;

import java.util.Optional;

/**
 * Репозиторий доступа к таблице {@code users}.
 * Spring Data JPA сгенерирует реализацию этого интерфейса в рантайме через JDK Dynamic Proxy.
 */
public interface UserRepository extends JpaRepository<User, Long> {

    boolean existsByUsernameOrEmail(String username, String email);

    Optional<User> findByUsername(String username);

    Optional<User> findByUsernameOrEmail(String username, String email);
}
