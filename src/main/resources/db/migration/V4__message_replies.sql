ALTER TABLE messages
    ADD COLUMN reply_to_external_id    VARCHAR(255),
    ADD COLUMN thread_root_external_id VARCHAR(255),
    ADD COLUMN reply_preview           VARCHAR(255);
