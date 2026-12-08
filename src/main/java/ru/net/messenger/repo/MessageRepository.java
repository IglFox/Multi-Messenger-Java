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

    List<Message> findAllByChatIdAndExternalMessageIdIn(Long chatId, List<String> externalMessageIds);

    @Query("""
            SELECT m FROM Message m
            JOIN FETCH m.chat c
            JOIN FETCH c.connectedAccount a
            LEFT JOIN FETCH m.senderMember
            WHERE m.id = :messageId AND a.user.id = :userId
            """)
    Optional<Message> findOwnedById(@Param("messageId") Long messageId, @Param("userId") Long userId);

    @Query("""
            SELECT COUNT(m) > 0 FROM Message m
            WHERE m.chat.id = :chatId AND m.threadRootExternalId = :externalMessageId
            """)
    boolean existsThreadReplies(@Param("chatId") Long chatId, @Param("externalMessageId") String externalMessageId);

    @Query(value = """
            SELECT DISTINCT ON (m.chat_id)
                   m.chat_id AS chatId,
                   CASE WHEN m.deleted_at IS NOT NULL THEN 'Сообщение удалено' ELSE m.body END AS body,
                   CASE WHEN m.deleted_at IS NOT NULL THEN NULL ELSE m.subject END AS subject,
                   m.direction AS direction,
                   CASE WHEN m.deleted_at IS NOT NULL THEN false ELSE EXISTS (SELECT 1 FROM attachments a WHERE a.message_id = m.id) END AS hasAttachment
            FROM messages m
            WHERE m.chat_id IN (:chatIds)
            ORDER BY m.chat_id, m.sent_at DESC, m.id DESC
            """, nativeQuery = true)
    List<LatestMessageProjection> findLatestPreviewsByChatIds(@Param("chatIds") List<Long> chatIds);

    interface LatestMessageProjection {
        Long getChatId();
        String getBody();
        String getSubject();
        String getDirection();
        boolean getHasAttachment();
    }
}
