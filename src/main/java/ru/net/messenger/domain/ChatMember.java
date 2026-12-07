package ru.net.messenger.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "chat_members")
public class ChatMember {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "chat_id", nullable = false)
    private Chat chat;

    @Column(name = "external_user_id", nullable = false)
    private String externalUserId;

    @Column(name = "display_name", nullable = false, length = 150)
    private String displayName;

    @Column(name = "contact_handle", length = 150)
    private String contactHandle;

    @Column(name = "avatar_path", length = 500)
    private String avatarPath;

    protected ChatMember() {
    }

    public ChatMember(Chat chat, String externalUserId, String displayName, String contactHandle) {
        this.chat = chat;
        this.externalUserId = externalUserId;
        this.displayName = displayName;
        this.contactHandle = contactHandle;
    }

    public Long getId() {
        return id;
    }

    public Chat getChat() {
        return chat;
    }

    public String getExternalUserId() {
        return externalUserId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getContactHandle() {
        return contactHandle;
    }

    public String getAvatarPath() {
        return avatarPath;
    }

    public void setAvatarPath(String avatarPath) {
        this.avatarPath = avatarPath;
    }
}
