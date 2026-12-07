# db

## Overview
Database resource root grouping schema migration scripts for the PostgreSQL persistence layer.

## Subdirectories & Boundaries
- `migration`: [./migration/EGM.md](./migration/EGM.md) - Versioned Flyway SQL migrations (`V1`–`V5`) defining tables (`users`, `connected_accounts`, `chats`, `chat_members`, `messages`, `attachments`), foreign-key cascades, uniqueness constraints, and indexes.
