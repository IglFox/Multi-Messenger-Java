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
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.PresenceMode;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;

import java.time.Instant;

@Entity
@Table(name = "connected_accounts")
public class ConnectedAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProviderType provider;

    @Column(name = "account_identifier", nullable = false, length = 150)
    private String accountIdentifier;

    @Column(name = "encrypted_credentials", columnDefinition = "TEXT")
    private String encryptedCredentials;

    @Column(name = "session_path")
    private String sessionPath;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private AccountStatus status = AccountStatus.PENDING;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "rate_limit_until")
    private Instant rateLimitUntil;

    @Column(name = "rate_limit_reason", length = 255)
    private String rateLimitReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "presence_mode", nullable = false, length = 16)
    private PresenceMode presenceMode = PresenceMode.AUTO;

    @Enumerated(EnumType.STRING)
    @Column(name = "self_presence", nullable = false, length = 16)
    private PresenceStatus selfPresence = PresenceStatus.UNKNOWN;

    protected ConnectedAccount() {
    }

    public ConnectedAccount(User user, ProviderType provider, String accountIdentifier) {
        this.user = user;
        this.provider = provider;
        this.accountIdentifier = accountIdentifier;
    }

    public Long getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public ProviderType getProvider() {
        return provider;
    }

    public String getAccountIdentifier() {
        return accountIdentifier;
    }

    public String getEncryptedCredentials() {
        return encryptedCredentials;
    }

    public void setEncryptedCredentials(String encryptedCredentials) {
        this.encryptedCredentials = encryptedCredentials;
    }

    public String getSessionPath() {
        return sessionPath;
    }

    public void setSessionPath(String sessionPath) {
        this.sessionPath = sessionPath;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public void setStatus(AccountStatus status) {
        this.status = status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getRateLimitUntil() {
        return rateLimitUntil;
    }

    public void setRateLimitUntil(Instant rateLimitUntil) {
        this.rateLimitUntil = rateLimitUntil;
    }

    public String getRateLimitReason() {
        return rateLimitReason;
    }

    public void setRateLimitReason(String rateLimitReason) {
        this.rateLimitReason = rateLimitReason;
    }

    public PresenceMode getPresenceMode() {
        return presenceMode;
    }

    public void setPresenceMode(PresenceMode presenceMode) {
        this.presenceMode = presenceMode != null ? presenceMode : PresenceMode.AUTO;
    }

    public PresenceStatus getSelfPresence() {
        return selfPresence;
    }

    public void setSelfPresence(PresenceStatus selfPresence) {
        this.selfPresence = selfPresence != null ? selfPresence : PresenceStatus.UNKNOWN;
    }
}
