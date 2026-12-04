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
| **Backend** | Java 21 LTS (Virtual Threads), Spring Boot 3.4+, Spring MVC, Spring Security (JWT + AES-256-GCM), Spring Data JPA (Hibernate), WebSocket (STOMP), SpringDoc OpenAPI |
| **Интеграции** | `tdlight-java` (официальный TDLib для личных аккаунтов Telegram), `Mattermost REST API v4 + WebSocket` (через `java.net.http.HttpClient` / WebSocket), `spring-boot-starter-mail` + Eclipse Angus Mail (`jakarta.mail` для IMAP/SMTP) |
| **База данных** | PostgreSQL 16 (Docker Compose), Flyway |
| **Frontend** | React, Vite, JavaScript (JSX), Tailwind CSS v4, `@stomp/stompjs`, `lucide-react` |
| **Сборка и VSC** | Maven (`mvnw`), Git |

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
├── docker-compose.yml             # PostgreSQL 16 для локального запуска
├── src/main/
│   ├── java/ru/net/messenger/
│   │   ├── config/                # Security, JWT, WebSocketConfig (STOMP + JWT)
│   │   ├── domain/                # JPA-сущности (6 таблиц)
│   │   │   └── enums/             # Перечисления (ProviderType, AccountStatus, ChatType, MessageDirection)
│   │   ├── repo/                  # Spring Data JPA репозитории
│   │   ├── dto/                   # DTO для REST с валидацией
│   │   ├── service/               # UserService, AuthService, AccountService, ChatService, MessageService, FileService, CryptoService, IncomingMessageService, RealtimeEventService
│   │   ├── web/                   # Health, Auth, User, Account, Chat, Message, File контроллеры
│   │   └── connector/             # MessengerConnector, AbstractMessengerConnector, ConnectorRegistry, TelegramConnector, MattermostConnector, EmailConnector
│   └── resources/
│       ├── application.yml        # Конфигурация Spring, PostgreSQL, Flyway, JWT, TDLib
│       └── db/migration/          # Миграции Flyway (V1__init.sql, V2__messenger_schema.sql, V3__constraints_and_indexes.sql)
├── frontend/                      # (в разработке) React + Vite + Tailwind CSS
├── docs/                          # Документация проекта и материалы для отчёта по ГОСТ
│   ├── README.md                  # Оглавление документации
│   ├── architecture.md            # Архитектура и работа Spring/ORM поверх Java Core
│   ├── database.md                # Описание 6 таблиц БД и связей
│   └── use-cases.md               # Участники и 12 бизнес-процессов (UC-1…UC-12)
├── курсовая.PDF                   # ТЗ курсового проекта
└── README.md
```

---

## Быстрый старт

### 1. Поднять PostgreSQL

```bash
docker compose up -d
```

### 2. Задать переменные окружения и запустить backend

Требуются **JDK 21 LTS** и API-ключи Telegram (`my.telegram.org`):

```bash
export TELEGRAM_API_ID=123456
export TELEGRAM_API_HASH=your_api_hash
export JWT_SECRET=your_256bit_base64_secret
export APP_ENCRYPTION_KEY=your_32byte_aes_key

./mvnw spring-boot:run
```

Backend стартует на `http://localhost:8080` (PostgreSQL в Docker слушает порт `5433`, тестовый Mattermost — `http://localhost:8065`). Миграции Flyway (`V1`–`V3`) применяются автоматически.
*(Swagger UI и фронтенд `frontend/` подключаются на следующих этапах; на бэкенде работают REST API, вложения `/api/files`, WebSocket `/ws`, Telegram, Mattermost и Email.)*

### 3. Запустить frontend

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
| `POST` | `/api/auth/register` | `{username, email, password}` | `201 {userId, username}` |
| `POST` | `/api/auth/login` | `{login, password}` | `200 {accessToken, userId, username}` |

### Подключённые аккаунты (Telegram, Mattermost и Email)

| Метод | Путь | Тело запроса | Ответ |
|---|---|---|---|
| `GET` | `/api/accounts` | — | `200 [AccountDto]` |
| `POST` | `/api/accounts/telegram/start` | `{phone}` | `201 {accountId, authState}` |
| `POST` | `/api/accounts/telegram/{id}/code` | `{code}` | `200 {accountId, authState}` |
| `POST` | `/api/accounts/telegram/{id}/password` | `{password}` | `200 {accountId, authState}` |
| `POST` | `/api/accounts/mattermost` | `{serverUrl, accessToken}` | `201 AccountDto` |
| `POST` | `/api/accounts/email` | `{email, imapHost, imapPort, smtpHost, smtpPort, appPassword}` | `201 AccountDto` |
| `POST` | `/api/accounts/{id}/sync` | — | `200` |
| `DELETE` | `/api/accounts/{id}` | — | `204` |

### Чаты и треды

| Метод | Путь | Тело запроса | Ответ |
|---|---|---|---|
| `GET` | `/api/chats?provider=&accountId=` | — | `200 [ChatDto]` |
| `GET` | `/api/chats/{id}` | — | `200 ChatDto` |

### Сообщения, пересылка и поиск

| Метод | Путь | Тело запроса | Ответ |
|---|---|---|---|
| `GET` | `/api/chats/{id}/messages?limit=` | — | `200 [MessageDto]` |
| `POST` | `/api/chats/{id}/messages` | `{body, subject?}` | `201 MessageDto` |
| `POST` | `/api/messages/{id}/forward` | `{targetChatId}` | `201 MessageDto` |
| `GET` | `/api/messages/search?q=` | — | `200 [MessageDto]` |

### Файлы (вложения)

| Метод | Путь | Тело запроса | Ответ |
|---|---|---|---|
| `POST` | `/api/files` | `multipart/form-data` (`file`) | `201 {attachmentId, fileName, mimeType, size}` |
| `GET` | `/api/files/{id}` | — | `200 binary` |

### Коды ошибок

| Код | Когда |
|---|---|
| `400` | Невалидные данные запроса или неверный код/настройки IMAP/SMTP |
| `401` | Нет или просрочен JWT-токен |
| `403` | Нет прав на доступ к аккаунту или чату |
| `404` | Аккаунт, чат, сообщение или файл не найден |
| `409` | Конфликт (`username`, `email` или внешний аккаунт уже подключён) |
| `413` | Размер вложения превышает лимит |
| `502` | Ошибка взаимодействия с внешним провайдером (Telegram TDLib / Mattermost / IMAP / SMTP) |

---

## WebSocket (STOMP)

Endpoint: `/ws`. Авторизация — заголовок `Authorization: Bearer <jwt>` в STOMP-фрейме `CONNECT`.

| Направление | Destination | Payload |
|---|---|---|
| `C → S` | `/app/chats/{id}/read` | `{lastMessageId}` |
| `S → C` | `/user/queue/messages` | `MessageDto` (новое входящее сообщение/письмо или статус отправки) |
| `S → C` | `/user/queue/accounts` | `{accountId, provider, status}` (изменение статуса сессии Telegram/Email) |
| `S → C` | `/topic/chats/{id}/messages` | `MessageDto` (обновления активного открытого чата) |

---

## Схема БД (6 таблиц)

| Таблица | Назначение | Основные поля и связи |
|---|---|---|
| `users` | Пользователи системы | `id`, `username`, `email`, `password_hash`, `created_at` |
| `connected_accounts` | Подключённые внешние аккаунты | `id`, `user_id` → `users`, `provider` (`TELEGRAM`/`MATTERMOST`/`EMAIL`), `account_identifier`, `encrypted_credentials`, `session_path`, `status`, `created_at` |
| `chats` | Чаты и почтовые треды | `id`, `connected_account_id` → `connected_accounts`, `external_chat_id`, `type` (`PRIVATE`/`GROUP`/`EMAIL_THREAD`), `title`, `last_message_at` |
| `chat_members` | Участники чатов / собеседники | `id`, `chat_id` → `chats`, `external_user_id`, `display_name`, `contact_handle` (username / email) |
| `messages` | Сообщения и письма | `id`, `chat_id` → `chats`, `sender_member_id` → `chat_members`, `external_message_id`, `subject`, `body`, `direction` (`INCOMING`/`OUTGOING`), `sent_at` |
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
9. **UC-9:** Приём входящих сообщений (Telegram TDLib, Mattermost WS) и писем (IMAP) в реальном времени через WebSocket.
10. **UC-10:** Отправка сообщения или письма (включая вложения) через соответствующий коннектор.
11. **UC-11:** Пересылка сообщения между подключёнными каналами (Telegram ↔ Mattermost ↔ Email).
12. **UC-12:** Сквозной поиск по сообщениям и письмам во всех подключённых аккаунтах.

---

## Соответствие требованиям курсовой

| Требование из `курсовая.PDF` | Где реализовано |
|---|---|
| Определение области применения | Раздел «О проекте» и введение отчёта |
| Бизнес-сущности и use cases (≥ 7 БП) | `UC-1`…`UC-12` ([docs/use-cases.md](docs/use-cases.md)), диаграммы в `docs/` |
| Схема БД (≥ 5 таблиц) | 6 таблиц, `src/main/resources/db/migration/V1__init.sql` и `V2__messenger_schema.sql` |
| Веб-интерфейс | `frontend/` (React + Vite + Tailwind CSS) |
| Описание HTTP-методов (JSON) | Раздел «HTTP API» и Swagger UI (`/swagger-ui.html`) |
| Серверная часть на Java (Spring + ORM) | Корень проекта (`pom.xml`, `src/main/java/...`), Spring Boot + JPA |
| Весь код в Git | Этот репозиторий |
| Оформление отчёта по ГОСТ | `docs/` |
