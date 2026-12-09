# Multi-Messenger-Java Blueprint

## System Overview
Client-server multi-messenger aggregator unifying Telegram (TDLib), Mattermost (REST + WebSocket), and Email (IMAPS + SMTP) into a single inbox. The backend is a Java 21 + Spring Boot 3 monolith using Virtual Threads, stateless JWT + STOMP WebSocket authentication, Flyway-managed PostgreSQL 16 storage, AES-256-GCM credential encryption, and local `./uploads` attachment storage. The frontend is a React 19 + Vite + Tailwind CSS + shadcn/ui SPA communicating over `/api/*` and `/ws`.

## Subdirectories & System Boundaries
- `src`: [./src/EGM.md](./src/EGM.md) - Java 21 Spring Boot backend (`config`, `connector` with `model`/`event`/`capability`, `domain`, `dto`, `repo`, `service` including `IngestionService`, `HistorySyncService` & `SelfPresenceService`, `web`), `resources` (`application*.yml`, Flyway `V1`–`V8` SQL migrations), and `test` (`ArchitectureRulesTest` & unit/integration tests).
- `frontend`: [./frontend/EGM.md](./frontend/EGM.md) - React 19 + Vite + Tailwind CSS + shadcn/ui SPA (`App.jsx`, `api.js`, `stomp.js`, `hooks`, `components`, `lib`).

## Global Invariants
- **Schema Integrity**: Hibernate runs with `ddl-auto: validate`; Flyway migrations (`V1`–`V8`) in `src/main/resources/db/migration` must match JPA entities in `src/main/java/ru/net/messenger/domain`.
- **Transaction & I/O Isolation**: External messenger network calls (`AccountService`, `ChatService`, `MessageService`, `HistorySyncService`) execute outside database transactions via `TransactionTemplate` so HikariCP connections are not held during remote I/O; `connector/` is isolated from `repo/`, `web/`, and `jakarta.persistence` (verified by `ArchitectureRulesTest`).
- **Idempotency & Ownership**: Incoming and outgoing messages deduplicate on `(chat_id, external_message_id)` (`uq_messages_chat_external_id`); all REST endpoints scope data access by authenticated `userId` (`@AuthenticationPrincipal`).
- **Credential & File Security**: Provider credentials (`TELEGRAM`, `MATTERMOST`, `EMAIL`) are encrypted with AES-256-GCM using Additional Authenticated Data (`AAD`) `user:<userId>:<PROVIDER>`; file uploads are capped at 10 MB, validated against `app.storage.uploads-dir` traversal, and served with `Content-Disposition: attachment` and `X-Content-Type-Options: nosniff`.
- **Unified Threading**: Frontend `MessageList` and `ThreadPanel` group and filter replies using backend message fields `threadRootExternalId` (conversation root) and `replyToExternalId` (direct parent), aligned with `MessengerConnector.useThreadRootForReply()` (Mattermost replies target root; Telegram/Email target the specific message).

## Global Side Effects
- **PostgreSQL**: Flyway executes DDL at startup; JPA repositories mutate `users`, `connected_accounts`, `chats`, `chat_members`, `messages`, and `attachments`.
- **External Network & Stateful Sessions**: `TelegramConnector` initializes single-node TDLib native sessions (`${tdlight.classifier}` in `pom.xml`, defaulting to `windows_amd64` and `linux_amd64_gnu_ssl3` in `Dockerfile`) under `./tdlib-sessions`; `MattermostConnector` maintains live in-memory WebSocket connections and 15s presence polling; `EmailConnector` is pull-on-demand (`UC-7`) via outbound IMAPS/SMTP connections (with SSRF private-IP blocking).
- **Local Disk, Single-Origin SPA & Browser Storage**: `FileService` reads/writes/deletes attachment and avatar files under `./uploads` (single-node); `Dockerfile` bundles `frontend/dist` into `src/main/resources/static` for single-origin serving on `:8080`; the frontend persists `mm_jwt` (bearer token), `mm_user` (profile JSON), and `mm_theme` (`light`/`dark`) in `localStorage`.

## System Verification
- Backend: `mvn test` (unit/service tests using `maven-dependency-plugin` + Surefire `-javaagent` for Mockito on Java 21; full runtime requires PostgreSQL 16 and TDLib natives)
- Frontend: `npm run build`, `npm run test`, and `npm run lint` (in `frontend/`)
