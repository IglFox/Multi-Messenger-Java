ALTER TABLE chats
    ADD COLUMN avatar_path     VARCHAR(500),
    ADD COLUMN presence_status VARCHAR(20),
    ADD COLUMN last_seen_at    TIMESTAMPTZ;

ALTER TABLE chat_members
    ADD COLUMN avatar_path     VARCHAR(500);
