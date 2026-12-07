package ru.net.messenger.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.net.messenger.domain.Chat;

import java.util.List;
import java.util.Optional;

public interface ChatRepository extends JpaRepository<Chat, Long> {

    /**
     * JOIN FETCH сразу загружает connectedAccount одним SQL-запросом (защита от проблемы N+1).
     */
    @Query("""
            SELECT c FROM Chat c
            JOIN FETCH c.connectedAccount a
            WHERE a.user.id = :userId
            ORDER BY c.lastMessageAt DESC NULLS LAST, c.id DESC
            """)
    List<Chat> findAllByUserIdWithAccount(@Param("userId") Long userId);

    Optional<Chat> findByConnectedAccountIdAndExternalChatId(Long connectedAccountId, String externalChatId);

    List<Chat> findAllByConnectedAccountIdAndTitleStartingWith(Long connectedAccountId, String prefix);

    Optional<Chat> findByIdAndConnectedAccountUserId(Long chatId, Long userId);
}
