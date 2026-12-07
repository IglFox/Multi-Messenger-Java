# messenger

## Overview
Root Spring Boot application package (`ru.net.messenger`) containing `[MessengerApplication.java:MessengerApplication]` (`main` entry point via `SpringApplication.run`, `@EnableAsync`, and the bounded `incomingEventExecutor` `ThreadPoolTaskExecutor` bean: core 4, max 16, queue 500, prefix `incoming-event-`) and grouping the configuration, connector, domain, DTO, repository, service, and web controller layers.

## Subdirectories & Boundaries
- `config`: `./config/EGM.md` - Stateless JWT authentication, Spring Security filter chain, password encoding, and STOMP WebSocket configuration
- `connector`: `./connector/EGM.md` - `MessengerConnector` SPI, `ConnectorRegistry`, and Telegram/Mattermost/Email provider implementations
- `domain`: `./domain/EGM.md` - JPA entity models (`User`, `ConnectedAccount`, `Chat`, `ChatMember`, `Message`, `Attachment`) and `./domain/enums/EGM.md`
- `dto`: `./dto/EGM.md` - Immutable Java record DTOs for REST API requests, responses, and entity projections
- `repo`: `./repo/EGM.md` - Spring Data JPA repositories for database persistence and tenant-scoped queries
- `service`: `./service/EGM.md` - Business logic, AES-256-GCM credential encryption, account/chat/message orchestration, file storage, and STOMP event broadcasting
- `web`: `./web/EGM.md` - REST API controllers for health, auth, users, accounts, chats, messages, and file attachments
