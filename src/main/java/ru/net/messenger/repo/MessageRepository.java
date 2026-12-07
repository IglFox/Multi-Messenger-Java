package ru.net.messenger.repo;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.net.messenger.domain.Message;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface MessageRepository extends JpaRepository<Message, Long> {

    @Query("""
            SELECT m FROM Message m
            LEFT JOIN FETCH m.senderMember
            WHERE m.chat.id = :chatId
            ORDER BY m.sentAt DESC, m.id DESC
            """)
    List<Message> findRecentByChatId(@Param("chatId") Long chatId, Pageable pageable);

    @Query("""
            SELECT m FROM Message m
            LEFT JOIN FETCH m.senderMember
            WHERE m.chat.id = :chatId
              AND m.sentAt < :before
            ORDER BY m.sentAt DESC, m.id DESC
            """)
    List<Message> findRecentByChatIdBefore(
            @Param("chatId") Long chatId,
            @Param("before") Instant before,
            Pageable pageable
    );

    @Query("""
            SELECT m FROM Message m
            JOIN FETCH m.chat c
            JOIN FETCH c.connectedAccount a
            LEFT JOIN FETCH m.senderMember
            WHERE a.user.id = :userId
              AND (LOWER(COALESCE(m.body, '')) LIKE LOWER(CONCAT('%', :query, '%'))
                   OR LOWER(COALESCE(m.subject, '')) LIKE LOWER(CONCAT('%', :query, '%')))
            ORDER BY m.sentAt DESC
            """)
    List<Message> searchByUserId(@Param("userId") Long userId, @Param("query") String query, Pageable pageable);

    Optional<Message> findByChatIdAndExternalMessageId(Long chatId, String externalMessageId);
}
