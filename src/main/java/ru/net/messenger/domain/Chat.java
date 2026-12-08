package ru.net.messenger.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.PresenceStatus;

import java.time.Instant;

@Entity
@Table(name = "chats")
public class Chat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "connected_account_id", nullable = false)
    private ConnectedAccount connectedAccount;

    @Column(name = "external_chat_id", nullable = false)
    private String externalChatId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ChatType type;

    @Column(nullable = false)
    private String title;

    @Column(name = "last_message_at")
    private Instant lastMessageAt;

    @Column(name = "avatar_path", length = 500)
    private String avatarPath;

    @Enumerated(EnumType.STRING)
    @Column(name = "presence_status", length = 20)
    private PresenceStatus presenceStatus;

    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    @Column(name = "history_sync_cursor", length = 255)
    private String historySyncCursor;

    @Column(name = "history_fully_synced", nullable = false)
    private boolean historyFullySynced = false;

    @Column(name = "last_synced_at")
    private Instant lastSyncedAt;

    @Column(name = "last_read_outbox_external_id", length = 255)
    private String lastReadOutboxExternalId;

    @Column(name = "last_read_inbox_external_id", length = 255)
    private String lastReadInboxExternalId;

    @Column(name = "unread_count", nullable = false)
    private int unreadCount = 0;

    protected Chat() {
    }

    public Chat(ConnectedAccount connectedAccount, String externalChatId, ChatType type, String title) {
        this.connectedAccount = connectedAccount;
        this.externalChatId = externalChatId;
        this.type = type;
        this.title = title;
    }

    public Long getId() {
        return id;
    }

    public ConnectedAccount getConnectedAccount() {
        return connectedAccount;
    }

    public String getExternalChatId() {
        return externalChatId;
    }

    public ChatType getType() {
        return type;
    }

    public void setType(ChatType type) {
        this.type = type;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Instant getLastMessageAt() {
        return lastMessageAt;
    }

    public void setLastMessageAt(Instant lastMessageAt) {
        this.lastMessageAt = lastMessageAt;
    }

    public String getAvatarPath() {
        return avatarPath;
    }

    public void setAvatarPath(String avatarPath) {
        this.avatarPath = avatarPath;
    }

    public PresenceStatus getPresenceStatus() {
        return presenceStatus;
    }

    public void setPresenceStatus(PresenceStatus presenceStatus) {
        this.presenceStatus = presenceStatus;
    }

    public Instant getLastSeenAt() {
        return lastSeenAt;
    }

    public void setLastSeenAt(Instant lastSeenAt) {
        this.lastSeenAt = lastSeenAt;
    }

    public String getHistorySyncCursor() {
        return historySyncCursor;
    }

    public void setHistorySyncCursor(String historySyncCursor) {
        this.historySyncCursor = historySyncCursor;
    }

    public boolean isHistoryFullySynced() {
        return historyFullySynced;
    }

    public void setHistoryFullySynced(boolean historyFullySynced) {
        this.historyFullySynced = historyFullySynced;
    }

    public Instant getLastSyncedAt() {
        return lastSyncedAt;
    }

    public void setLastSyncedAt(Instant lastSyncedAt) {
        this.lastSyncedAt = lastSyncedAt;
    }

    public String getLastReadOutboxExternalId() {
        return lastReadOutboxExternalId;
    }

    public void setLastReadOutboxExternalId(String lastReadOutboxExternalId) {
        this.lastReadOutboxExternalId = lastReadOutboxExternalId;
    }

    public String getLastReadInboxExternalId() {
        return lastReadInboxExternalId;
    }

    public void setLastReadInboxExternalId(String lastReadInboxExternalId) {
        this.lastReadInboxExternalId = lastReadInboxExternalId;
    }

    public int getUnreadCount() {
        return unreadCount;
    }

    public void setUnreadCount(int unreadCount) {
        this.unreadCount = Math.max(0, unreadCount);
    }
}
