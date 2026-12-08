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
import ru.net.messenger.domain.enums.MessageDirection;

import java.time.Instant;

@Entity
@Table(name = "messages")
public class Message {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "chat_id", nullable = false)
    private Chat chat;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sender_member_id")
    private ChatMember senderMember;

    @Column(name = "external_message_id")
    private String externalMessageId;

    @Column(name = "reply_to_external_id")
    private String replyToExternalId;

    @Column(name = "thread_root_external_id")
    private String threadRootExternalId;

    @Column(name = "reply_preview")
    private String replyPreview;

    @Column
    private String subject;

    @Column(columnDefinition = "TEXT")
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MessageDirection direction;

    @Column(name = "sent_at", nullable = false)
    private Instant sentAt = Instant.now();

    @Column(name = "edited_at")
    private Instant editedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected Message() {
    }

    public Message(
            Chat chat,
            ChatMember senderMember,
            String externalMessageId,
            String subject,
            String body,
            MessageDirection direction,
            Instant sentAt
    ) {
        this.chat = chat;
        this.senderMember = senderMember;
        this.externalMessageId = externalMessageId;
        this.subject = subject;
        this.body = body;
        this.direction = direction;
        this.sentAt = sentAt != null ? sentAt : Instant.now();
    }

    public Long getId() {
        return id;
    }

    public Chat getChat() {
        return chat;
    }

    public ChatMember getSenderMember() {
        return senderMember;
    }

    public String getExternalMessageId() {
        return externalMessageId;
    }

    public String getReplyToExternalId() {
        return replyToExternalId;
    }

    public void setReplyToExternalId(String replyToExternalId) {
        this.replyToExternalId = replyToExternalId;
    }

    public String getThreadRootExternalId() {
        return threadRootExternalId;
    }

    public void setThreadRootExternalId(String threadRootExternalId) {
        this.threadRootExternalId = threadRootExternalId;
    }

    public String getReplyPreview() {
        return replyPreview;
    }

    public void setReplyPreview(String replyPreview) {
        this.replyPreview = replyPreview;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getBody() {
        return body;
    }

    public void setBody(String body) {
        this.body = body;
    }

    public MessageDirection getDirection() {
        return direction;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public Instant getEditedAt() {
        return editedAt;
    }

    public void setEditedAt(Instant editedAt) {
        this.editedAt = editedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(Instant deletedAt) {
        this.deletedAt = deletedAt;
    }
}
