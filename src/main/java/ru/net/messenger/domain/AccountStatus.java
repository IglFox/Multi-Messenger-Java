package ru.net.messenger.domain;

public enum AccountStatus {
    PENDING,
    WAIT_CODE,
    WAIT_PASSWORD,
    ACTIVE,
    ERROR,
    DISCONNECTED
}
