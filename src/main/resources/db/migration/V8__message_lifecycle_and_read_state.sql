ALTER TABLE messages
    ADD COLUMN edited_at TIMESTAMPTZ NULL,
    ADD COLUMN deleted_at TIMESTAMPTZ NULL;

ALTER TABLE chats
    ADD COLUMN last_read_outbox_external_id VARCHAR(255) NULL,
    ADD COLUMN last_read_inbox_external_id VARCHAR(255) NULL,
    ADD COLUMN unread_count INT NOT NULL DEFAULT 0;
