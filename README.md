# Мультимессенджер-агрегатор

---

## О проекте

**Мультимессенджер-агрегатор** — веб-приложение, объединяющее личные чаты **Telegram**, рабочие чаты **Mattermost** и личные почтовые ящики **Email** в едином интерфейсе.

**Возможности:**

- единый список чатов, каналов и почтовых тредов изо всех подключённых аккаунтов;
- подключение нескольких личных аккаунтов **Telegram** через TDLib (вход по номеру телефона, коду подтверждения и облачному паролю 2FA);
- подключение корпоративных/личных серверов **Mattermost** через REST API v4 + WebSocket (по URL сервера и Personal Access Token);
- подключение нескольких личных почтовых ящиков **Email** по IMAP/SMTP (Gmail, Яндекс, Mail.ru и др., группировка писем в диалоги);
- отправка и получение сообщений и писем без перехода в родные клиенты;
- пересылка сообщений между каналами (Telegram ↔ Mattermost ↔ Email и между разными аккаунтами);
- единый поиск по всем чатам, письмам и контактам;
- доставка новых сообщений, писем и статусов авторизации в реальном времени через WebSocket (STOMP);
- работа с вложениями (текст, файлы).

Архитектура коннекторов (`MessengerConnector` + `ConnectorRegistry`) позволяет добавлять новые каналы связи без изменения ядра приложения.

---

## Стек

| Слой | Технологии |
|---|---|
| **Backend** | Java 21 LTS (Virtual Threads), Spring Boot 3.4.3, Spring MVC, Spring Security (JWT + AES-256-GCM), Spring Data JPA (Hibernate), WebSocket (STOMP) |
| **Интеграции** | `tdlight-java` (официальный TDLib для личных аккаунтов Telegram), `Mattermost REST API v4 + WebSocket` (через `java.net.http.HttpClient` / WebSocket), `spring-boot-starter-mail` + Eclipse Angus Mail (`jakarta.mail` для IMAP/SMTP) |
| **База данных** | PostgreSQL 16 (Docker Compose), Flyway |
| **Frontend** | React 19, Vite, JavaScript (JSX), Tailwind CSS v4, `shadcn/ui` (Radix UI), `stomp.js` (STOMP over WebSocket), `lucide-react` |
| **Сборка и VSC** | Maven (`mvn`), Git |

---

## Архитектура

```text
┌─────────────────────────┐    REST (JSON)     ┌──────────────────────────┐
│   Browser (React/Vite)  │◄──────────────────►│     Spring Boot API      │
│   Tailwind + STOMP.js   │◄─── WS (STOMP) ───►│   Security / Services    │
└─────────────────────────┘                    └───────┬──────────┬───────┘
                                                       │          │
                                    ConnectorRegistry  │          │ JPA / Flyway
                              ┌─────────────────────────────▼──┐   ┌───▼────────────┐
                              │  Telegram (tdlight-java)     │   │  PostgreSQL 16 │
                              │  Mattermost (REST v4 + WS)   │   └────────────────┘
                              │  Email (IMAP / SMTP)         │
                              └──────────────────────────────┘
```

**Разделение транспортов:**

| Задача | Транспорт |
|---|---|
| Регистрация, вход (JWT), CRUD аккаунтов | REST |
| Подключение Telegram (отправка телефона, кода, 2FA) | REST + WS (события состояния) |
| Подключение Mattermost (URL сервера + токен) и почты (IMAP/SMTP) | REST |
| Единый список чатов и история сообщений | REST |
| Отправка и пересылка сообщений / писем | REST (команда) + WS (подтверждение/обновление) |
| Загрузка и скачивание вложений | REST (`multipart/form-data` / binary) |
| Поиск по всем чатам и письмам | REST |
| Новые входящие сообщения, письма и статусы | WebSocket (STOMP) |

---

## Структура репозитория

```text
Multi-Messenger-Java/
├── pom.xml                        # Maven-конфигурация (Java 21, Spring Boot, Security/JWT, JPA, Flyway)
├── Dockerfile                     # Multi-stage сборка (frontend SPA + Java 21 backend)
├── docker-compose.yml             # PostgreSQL 16 (5433:5432), Mattermost и app для локального/Docker-запуска
├── src/main/
│   ├── java/ru/net/messenger/
│   │   ├── config/                # Security, JWT, WebSocketConfig (STOMP + JWT)
│   │   ├── domain/                # JPA-сущности (6 таблиц)
│   │   │   └── enums/             # Перечисления (ProviderType, AccountStatus, ChatType, MessageDirection, PresenceStatus)
│   │   ├── repo/                  # Spring Data JPA репозитории
│   │   ├── dto/                   # DTO для REST с валидацией
│   │   ├── service/               # AuthService, UserService, AccountService, ChatService, MessageService, IngestionService, HistorySyncService, FileService, CryptoService, SelfPresenceService, RealtimeEventService
│   │   ├── web/                   # Health, Auth, User, Account, Chat, Message, File контроллеры
│   │   └── connector/             # MessengerConnector, ConnectorRegistry, ConnectorCapabilities, ConnectorNetworkGuard, ConnectorStartupListener, capability/, event/, model/
│   │       ├── telegram/          # TelegramConnector, TelegramSessionManager, TelegramMapper, TelegramRateLimitGuard
│   │       ├── mattermost/        # MattermostConnector
│   │       └── email/             # EmailConnector
│   └── resources/
│       ├── application.yml        # Конфигурация Spring, PostgreSQL, Flyway, JWT, TDLib
│       ├── application-dev.yml    # Dev-профиль (localhost:5433, allow-private-hosts=true)
│       └── db/migration/          # Миграции Flyway (V1–V8)
├── frontend/                      # React + Vite + Tailwind CSS v4 + @stomp/stompjs
├── docs/                          # Документация проекта и материалы для отчёта по ГОСТ
│   ├── README.md                  # Оглавление документации
│   ├── architecture.md            # Архитектура и работа Spring/ORM поверх Java Core
│   ├── database.md                # Описание 6 таблиц БД и связей
│   ├── use-cases.md               # Участники и 12 бизнес-процессов (UC-1…UC-12)
│   ├── use-case.puml              # PlantUML Use Case диаграмма (12 сценариев)
│   ├── er.puml                    # PlantUML ER-диаграмма (6 таблиц, V1–V5)
│   ├── decisions/                 # Архитектурные решения (ADR-001…ADR-017)
│   ├── bpmn/                      # Схемы бизнес-процессов в нотации BPMN 2.0
│   └── assets/                    # курсовая.PDF, uml_diagram.png, ви.png
└── README.md
```

---

## Быстрый старт

### Вариант 1. Запуск и обновление через Docker Compose (Single-Origin)

`docker-compose.yml` поднимает PostgreSQL 16 (`postgres`, порт `5433:5432`), тестовый Mattermost (`mattermost`, порт `8065`) и само приложение (`app`, multi-stage сборка фронтенда и Java 21 backend в `Dockerfile`, порт `8080`). Данные БД, вложения и сессии TDLib сохраняются в Docker named volumes (`pg_data`, `uploads_data`, `tdlib_sessions`).

#### 1. Подготовить `.env` в корне репозитория

Создайте файл `.env` (подхватывается сервисом `app` через `env_file`) с ключами Telegram (`my.telegram.org`) и секретами:

```dotenv
SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/messenger
SPRING_DATASOURCE_USERNAME=messenger
SPRING_DATASOURCE_PASSWORD=messenger
TELEGRAM_API_ID=123456
TELEGRAM_API_HASH=your_api_hash
JWT_SECRET=your_256bit_base64_secret
APP_ENCRYPTION_KEY=your_32byte_aes_key
```

#### 2. Первый запуск

```bash
docker compose up -d --build
```

После старта приложение (React SPA + REST API + WebSocket `/ws`) доступно на `http://localhost:8080`, тестовый Mattermost — на `http://localhost:8065`. Миграции Flyway (`V1`–`V8`) применяются автоматически.

#### 3. Обновление контейнера после изменений в коде

Пересобрать и перезапустить только `app` (PostgreSQL, вложения и сессии TDLib в `volumes` сохраняются):

```bash
docker compose up -d --build app
```

При необходимости полной пересборки без кэша Docker:

```bash
docker compose build --no-cache app
docker compose up -d app
```

#### 4. Логи и остановка

```bash
docker compose logs -f app
docker compose down
```

> `docker compose down` не удаляет named volumes (`pg_data`, `uploads_data`, `tdlib_sessions`). Флаг `-v` удалит БД, загруженные файлы и сессии Telegram.

---

### Вариант 2. Локальный запуск для разработки (JDK 21 + Vite)

#### 1. Поднять PostgreSQL (и тестовый Mattermost)

```bash
docker compose up -d postgres mattermost
```

#### 2. Задать переменные окружения и запустить backend

Требуются **JDK 21 LTS** и API-ключи Telegram (`my.telegram.org`):

```bash
export TELEGRAM_API_ID=123456
export TELEGRAM_API_HASH=your_api_hash
export JWT_SECRET=your_256bit_base64_secret
export APP_ENCRYPTION_KEY=your_32byte_aes_key

mvn spring-boot:run
```

Backend стартует на `http://localhost:8080` (PostgreSQL в Docker слушает порт `5433`, тестовый Mattermost — `http://localhost:8065`). Миграции Flyway (`V1`–`V8`) применяются автоматически.
*(Работают REST API, вложения `/api/files`, WebSocket `/ws`, Telegram, Mattermost, Email и React-фронтенд `frontend/`.)*

#### 3. Запустить frontend

```bash
cd frontend
npm install
npm run dev
```

Открыть `http://localhost:5173`.

---

## HTTP API

Все ответы — `application/json`. Авторизация: `Authorization: Bearer <jwt>`.

### Аутентификация

| Метод | Путь | Тело запроса | Ответ |
|---|---|---|---|
| `POST` | `/api/auth/register` | `{username, email, password}` | `201 UserDto` |
| `POST` | `/api/auth/login` | `{login, password}` | `200 {accessToken, userId, username}` |
| `GET` | `/api/auth/me` | — | `200 {userId}` |

### Подключённые аккаунты (Telegram, Mattermost и Email)

| Метод | Путь | Тело запроса | Ответ |
|---|---|---|---|
| `GET` | `/api/accounts` | — | `200 [AccountDto]` |
| `POST` | `/api/accounts/{provider}/connect` | JSON-реквизиты провайдера (`phone` / `serverUrl`+`accessToken` / `email`+IMAP/SMTP) | `201 AccountDto` |
| `POST` | `/api/accounts/{id}/auth-step` | `{step, value}` (`code` / `password` для Telegram) | `200 AccountDto` |
| `POST` | `/api/accounts/{id}/sync` | — | `200` |
| `POST` | `/api/accounts/presence` | `{status}` (`ACTIVE`/`IDLE`/`OFFLINE`) | `204` |
| `PUT` | `/api/accounts/{id}/presence` | `{status, manual?}` | `200 AccountDto` |
| `DELETE` | `/api/accounts/{id}` | — | `204` |

### Чаты и треды

| Метод | Путь | Тело запроса | Ответ |
|---|---|---|---|
| `GET` | `/api/chats?provider=&accountId=` | — | `200 [ChatDto]` |
| `GET` | `/api/chats/{id}` | — | `200 ChatDto` |
| `GET` | `/api/chats/{id}/avatar` | — | `200 binary` |
| `POST` | `/api/chats/{id}/history/load?limit=` | — | `200 HistoryLoadResponse` |
| `POST` | `/api/chats/{id}/read` | `{lastReadExternalMessageId?}` | `204` |

### Сообщения, пересылка и поиск

| Метод | Путь | Тело запроса | Ответ |
|---|---|---|---|
| `GET` | `/api/chats/{id}/messages?before=&limit=` | — | `200 [MessageDto]` |
| `POST` | `/api/chats/{id}/messages` | `{body, subject?, replyToMessageId?}` | `201 MessageDto` |
| `POST` | `/api/messages/{id}/forward` | `{targetChatId}` | `201 MessageDto` |
| `PATCH` | `/api/messages/{id}` | `{body}` | `200 MessageDto` |
| `DELETE` | `/api/messages/{id}?forEveryone=` | — | `204` |
| `GET` | `/api/messages/search?q=` | — | `200 [MessageDto]` |

### Сервис и пользователи

| Метод | Путь | Тело запроса | Ответ |
|---|---|---|---|
| `GET` | `/api/health` | — | `200 {status, timestamp}` |
| `GET` | `/api/users` | — | `200 [UserDto]` |
| `POST` | `/api/users` | `{username, email, password}` | `201 UserDto` |

### Файлы (вложения)

| Метод | Путь | Тело запроса | Ответ |
|---|---|---|---|
| `POST` | `/api/files` | `multipart/form-data` (`messageId`, `file`) | `201 AttachmentDto` |
| `GET` | `/api/files/{id}` | — | `200 binary` |
| `GET` | `/api/files/members/{id}/avatar` | — | `200 binary` |

### Коды ошибок

| Код | Когда |
|---|---|
| `400` | Невалидные данные запроса, неподходящее состояние авторизации Telegram или некорректные параметры (токен Mattermost, путь файла, `replyToMessageId`) |
| `401` | Нет или просрочен JWT-токен |
| `404` | Аккаунт, чат, сообщение, файл не найден или нет прав доступа |
| `409` | Конфликт (`username`, `email` или внешний аккаунт уже подключён) |
| `413` | Размер вложения превышает лимит |
| `502` | Ошибка взаимодействия с внешним провайдером (Telegram TDLib / Mattermost / IMAP / SMTP) |
| `503` | Провайдер или интеграция не настроены (например, не заданы `TELEGRAM_API_ID` / `TELEGRAM_API_HASH`) |

---

## WebSocket (STOMP)

Endpoint: `/ws`. Авторизация — заголовок `Authorization: Bearer <jwt>` в STOMP-фрейме `CONNECT`.

| Направление | Destination | Payload |
|---|---|---|
| `S → C` | `/user/queue/messages` | `MessageDto` (новое, отредактированное или удалённое сообщение) |
| `S → C` | `/user/queue/accounts` | `{accountId, provider, status, rateLimitUntil?, selfPresenceStatus?, ...}` (статус сессии, rate-limit, self-presence) |
| `S → C` | `/user/queue/presence` | `{chatId, presenceStatus, lastSeenAt}` (обновление статуса присутствия собеседника) |
| `S → C` | `/user/queue/chats` | `{chatId, lastReadOutboxExternalId, lastReadInboxExternalId, unreadCount}` (статусы прочтения и непрочитанные) |

---

## Схема БД (6 таблиц)

| Таблица | Назначение | Основные поля и связи |
|---|---|---|
| `users` | Пользователи системы | `id`, `username`, `email`, `password_hash`, `created_at` |
| `connected_accounts` | Подключённые внешние аккаунты | `id`, `user_id` → `users`, `provider` (`TELEGRAM`/`MATTERMOST`/`EMAIL`), `account_identifier`, `encrypted_credentials`, `session_path`, `status`, `rate_limit_until`, `rate_limit_reason`, `self_presence_status`, `self_presence_manual`, `created_at` |
| `chats` | Чаты и почтовые треды | `id`, `connected_account_id` → `connected_accounts`, `external_chat_id`, `type` (`PRIVATE`/`GROUP`/`EMAIL_THREAD`), `title`, `avatar_path`, `presence_status`, `last_seen_at`, `last_message_at`, `history_sync_cursor`, `history_fully_synced`, `last_synced_at`, `last_read_outbox_external_id`, `last_read_inbox_external_id`, `unread_count` |
| `chat_members` | Участники чатов / собеседники | `id`, `chat_id` → `chats`, `external_user_id`, `display_name`, `contact_handle` (username / email), `avatar_path` |
| `messages` | Сообщения и письма | `id`, `chat_id` → `chats`, `sender_member_id` → `chat_members`, `external_message_id`, `reply_to_external_id`, `thread_root_external_id`, `reply_preview`, `subject`, `body`, `direction` (`INCOMING`/`OUTGOING`), `sent_at`, `edited_at`, `deleted_at` |
| `attachments` | Вложения к сообщениям | `id`, `message_id` → `messages`, `file_name`, `mime_type`, `file_size`, `storage_path` |

---

## Бизнес-процессы (Use Cases)

В системе автоматизированы следующие 12 бизнес-процессов (требуется не менее 7):

1. **UC-1:** Регистрация нового пользователя в агрегаторе.
2. **UC-2:** Аутентификация пользователя и получение JWT-токена.
3. **UC-3:** Подключение личного аккаунта Telegram (телефон → код → 2FA).
4. **UC-4:** Подключение сервера Mattermost (проверка URL и токена + подписка на WebSocket).
5. **UC-5:** Подключение почтового ящика (проверка IMAP/SMTP и шифрование пароля приложения).
6. **UC-6:** Отключение и удаление внешнего аккаунта с очисткой сессии.
7. **UC-7:** Синхронизация и формирование единого списка чатов, каналов и почтовых тредов.
8. **UC-8:** Загрузка истории переписки и вложений выбранного чата/треда.
9. **UC-9:** Приём входящих сообщений (Telegram TDLib, Mattermost WS) в реальном времени через WebSocket (письма IMAP синхронизируются в **UC-7**).
10. **UC-10:** Отправка сообщения или письма через соответствующий коннектор; вложения сохраняются локально через `/api/files`.
11. **UC-11:** Пересылка сообщения между подключёнными каналами (Telegram ↔ Mattermost ↔ Email).
12. **UC-12:** Сквозной поиск по сообщениям и письмам во всех подключённых аккаунтах.

---

## Соответствие требованиям курсовой

| Требование из `docs/assets/курсовая.PDF` | Где реализовано |
|---|---|
| Определение области применения | Раздел «О проекте» и введение отчёта |
| Бизнес-сущности и use cases (≥ 7 БП) | `UC-1`…`UC-12` ([docs/use-cases.md](docs/use-cases.md)), диаграммы в `docs/` |
| Схема БД (≥ 5 таблиц) | 6 таблиц, миграции Flyway `V1`–`V8` (`src/main/resources/db/migration/V1__init.sql` … `V8__message_lifecycle_and_read_state.sql`) |
| Веб-интерфейс | `frontend/` (React + Vite + Tailwind CSS) |
| Описание HTTP-методов (JSON) | Раздел «HTTP API» |
| Серверная часть на Java (Spring + ORM) | Корень проекта (`pom.xml`, `src/main/java/...`), Spring Boot + JPA |
| Весь код в Git | Этот репозиторий |
| Оформление отчёта по ГОСТ | `docs/` |
