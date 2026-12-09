# AGENTS.md — Multi-Messenger-Java

Guide for AI coding assistants and developers working in this repository.

## 1. Repository Map

```text
Multi-Messenger-Java/
├── AGENTS.md                  # This file — quick orientation & rules
├── EGM.md                     # Top-level EGM architectural blueprint
├── README.md                  # Project overview, setup, and course requirements
├── pom.xml                    # Java 21 + Spring Boot 3.4 Maven build
├── Dockerfile                 # Multi-stage Docker build (frontend SPA + Java 21 backend)
├── docker-compose.yml         # PostgreSQL 16 (5433:5432), Mattermost, and app services
├── src/                       # Backend (Java 21, Spring Boot, Flyway, TDLib, JPA)
│   └── main/java/ru/net/messenger/
│       ├── config/            # SecurityConfig, JwtService, JwtAuthFilter, WebSocketConfig
│       ├── connector/         # MessengerConnector SPI, ConnectorRegistry, ConnectorNetworkGuard,
│       │                      # ConnectorStartupListener, capability/, event/, model/
│       │   ├── email/         # EmailConnector (IMAPS + SMTP)
│       │   ├── mattermost/    # MattermostConnector (REST v4 + WebSocket)
│       │   └── telegram/      # TelegramConnector, TelegramSessionManager, TelegramMapper
│       ├── domain/            # JPA entities + enums (ProviderType, AccountStatus, ChatType, ...)
│       ├── dto/               # Immutable Java record DTOs
│       ├── repo/              # Spring Data JPA repositories (JOIN FETCH & tenant-scoped)
│       ├── service/           # AccountService, ChatService, MessageService, FileService, CryptoService
│       └── web/               # REST controllers (/api/auth, /api/users, /api/accounts, /api/chats, /api/messages, /api/files, /api/health)
├── frontend/                  # React 19 + Vite + Tailwind CSS v4 + shadcn/ui SPA
│   └── src/
│       ├── App.jsx            # Root shell (auth, theme, STOMP, chat/thread state)
│       ├── api.js             # REST client (/api/*) with JWT Bearer & FormData support
│       ├── stomp.js           # STOMP over WebSocket client (/ws)
│       ├── hooks/             # Custom hooks (useAuth, useChats, useStomp, useTheme)
│       ├── lib/               # cn() utility & LRU mediaCache
│       └── components/        # ChatSidebar, MessageList, MessageComposer, ThreadPanel, Modals
└── docs/                      # Architecture, ER/Use-Case/BPMN diagrams, ADRs
    ├── README.md              # Documentation index
    ├── architecture.md        # System architecture & Spring/Java Core mapping
    ├── database.md            # PostgreSQL schema & Flyway V1–V8 notes
    ├── use-cases.md           # UC-1..UC-12 specifications
    ├── bpmn/                  # PlantUML BPMN 2.0 diagrams
    ├── decisions/             # ADR-001..ADR-017
    ├── assets/                # курсовая.PDF, uml_diagram.png, ви.png
    └── reports/               # Local EGM drift/review reports (gitignored)
```

For package-level contracts (`Interface`, `Invariants`, `Side Effects`), start at [EGM.md](./EGM.md) and follow links into `src/**/EGM.md` and `frontend/**/EGM.md`.

## 2. Build, Run & Verification

- **Database**: `docker compose up -d postgres mattermost` (PostgreSQL 16 on `localhost:5433` via `5433:5432`; use `docker compose up -d` for full-stack Docker with `.env`)
- **Backend tests**: `mvn test`
- **Backend run**: `mvn spring-boot:run` (listens on `:8080`, uses `application.yml` / `application-dev.yml`)
- **Frontend dev**: `cd frontend && npm install && npm run dev` (proxies `/api` and `/ws` to `:8080`)
- **Frontend build / test / lint**: `cd frontend && npm run build && npm run test && npm run lint`

## 3. Core Invariants & Guardrails

1. **Transaction & I/O Isolation**: Never perform external network I/O (TDLib, Mattermost HTTP/WS, IMAPS/SMTP) inside `@Transactional`. Use `TransactionTemplate` for short DB reads/writes around external calls.
2. **Schema Integrity**: Hibernate runs with `ddl-auto: validate`. Any JPA entity change in `domain/` requires a matching Flyway migration in `src/main/resources/db/migration/`.
3. **Tenant & Credential Security**:
   - Scope all REST/repository queries by authenticated `@AuthenticationPrincipal Long userId`.
   - Encrypt provider credentials with `CryptoService` (AES-256-GCM + AAD `user:<userId>:<PROVIDER>`).
   - Validate all external Mattermost URLs and Email hosts/ports through `ConnectorNetworkGuard` (SSRF protection).
4. **Idempotency**: Incoming, synced, and outgoing messages deduplicate on `(chat_id, external_message_id)`.
5. **File Storage**: Uploads are capped at 10 MB, path-traversal-checked against `app.storage.uploads-dir` (`./uploads`), and served with `Content-Disposition: attachment` + `X-Content-Type-Options: nosniff`.
6. **Single-Node Stateful Constraints**: `./tdlib-sessions`, `./uploads`, Mattermost WebSockets, and the in-memory STOMP broker assume a single backend node. `tdlight-natives` in `pom.xml` is parameterized via `${tdlight.classifier}` (Docker `Dockerfile` builds with `linux_amd64_gnu_ssl3`, and in Docker on Windows TDLib sessions must live in a Linux named volume rather than an NTFS bind mount).
7. **Git Hygiene**: Never commit `tdlib-sessions/`, `uploads/`, `.idea/`, `target/`, `frontend/node_modules/`, or `docs/reports/*`.
