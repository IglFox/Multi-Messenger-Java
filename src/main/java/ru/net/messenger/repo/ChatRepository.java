package ru.net.messenger.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.net.messenger.domain.Chat;

import java.time.Instant;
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

    List<Chat> findAllByConnectedAccountId(Long connectedAccountId);

    Optional<Chat> findByIdAndConnectedAccountUserId(Long chatId, Long userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Chat c SET c.unreadCount = c.unreadCount + 1 WHERE c.id = :chatId")
    int incrementUnreadCount(@Param("chatId") Long chatId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE Chat c
            SET c.historySyncCursor = :historySyncCursor,
                c.historyFullySynced = :historyFullySynced,
                c.lastSyncedAt = :lastSyncedAt
            WHERE c.id = :chatId
            """)
    int updateSyncState(
            @Param("chatId") Long chatId,
            @Param("historySyncCursor") String historySyncCursor,
            @Param("historyFullySynced") boolean historyFullySynced,
            @Param("lastSyncedAt") Instant lastSyncedAt
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            INSERT INTO chats (
                connected_account_id,
                external_chat_id,
                type,
                title,
                avatar_path,
                presence_status,
                last_seen_at,
                last_message_at
            ) VALUES (
                :accountId,
                :externalChatId,
                :type,
                :title,
                :avatarPath,
                :presenceStatus,
                :lastSeenAt,
                :lastMessageAt
            )
            ON CONFLICT (connected_account_id, external_chat_id) DO UPDATE SET
                type = COALESCE(EXCLUDED.type, chats.type),
                title = COALESCE(NULLIF(EXCLUDED.title, ''), chats.title),
                avatar_path = COALESCE(NULLIF(EXCLUDED.avatar_path, ''), chats.avatar_path),
                presence_status = COALESCE(EXCLUDED.presence_status, chats.presence_status),
                last_seen_at = COALESCE(EXCLUDED.last_seen_at, chats.last_seen_at),
                last_message_at = CASE
                    WHEN EXCLUDED.last_message_at IS NULL THEN chats.last_message_at
                    WHEN chats.last_message_at IS NULL OR EXCLUDED.last_message_at > chats.last_message_at THEN EXCLUDED.last_message_at
                    ELSE chats.last_message_at
                END
            """, nativeQuery = true)
    int upsertChat(
            @Param("accountId") Long accountId,
            @Param("externalChatId") String externalChatId,
            @Param("type") String type,
            @Param("title") String title,
            @Param("avatarPath") String avatarPath,
            @Param("presenceStatus") String presenceStatus,
            @Param("lastSeenAt") Instant lastSeenAt,
            @Param("lastMessageAt") Instant lastMessageAt
    );
}
