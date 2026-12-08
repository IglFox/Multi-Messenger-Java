ALTER TABLE connected_accounts
    ADD COLUMN rate_limit_until TIMESTAMPTZ NULL,
    ADD COLUMN rate_limit_reason VARCHAR(255) NULL;

ALTER TABLE chats
    ADD COLUMN history_sync_cursor VARCHAR(255) NULL,
    ADD COLUMN history_fully_synced BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN last_synced_at TIMESTAMPTZ NULL;

CREATE INDEX idx_chats_account_sync_state
    ON chats (connected_account_id, history_fully_synced, last_synced_at);
