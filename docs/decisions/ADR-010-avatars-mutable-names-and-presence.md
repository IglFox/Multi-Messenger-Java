# ADR-010: Локальное кэширование аватарок, обновление имён и live-статусы (Presence)

## Status
Accepted

## Date
2026-12-07

## Context
После унификации списка чатов и ленты сообщений проявились три пробела UX и синхронизации:
1. В интерфейсе отображались только цветные инициалы без реальных аватарок пользователей и чатов. При этом URL-ы аватарок Mattermost требуют `Authorization: Bearer <token>`, а файлы TDLib хранятся локально в нативной сессии.
2. Имена собеседников (`ChatMember.displayName`, `Chat.title`) и кэши коннекторов не обновлялись при переименовании аккаунтов во внешних мессенджерах.
3. Отсутствовал статус присутствия собеседника (`онлайн`, `отошёл`, `не беспокоить`, `не в сети`, `был(а) в сети`), а Mattermost в новых версиях не всегда рассылает `status_change` по WebSocket.

## Decision
1. **Схема БД (`V5__avatars_and_presence.sql`):** в `chats` добавлены `avatar_path`, `presence_status` (`PresenceStatus`: `ONLINE`, `OFFLINE`, `AWAY`, `DND`, `RECENTLY`, `UNKNOWN`), `last_seen_at`; в `chat_members` добавлен `avatar_path`.
2. **Локальное кэширование и защищённая раздача аватарок:**
   - Коннекторы скачивают аватарки (`TelegramMapper.downloadAvatar` из TDLib, `MattermostConnector.downloadUserAvatar` через REST `/api/v4/users/{id}/image`) в `./uploads/avatars/` через `FileService`.
   - Раздача идёт через `GET /api/chats/{id}/avatar` и `GET /api/files/members/{id}/avatar` с проверкой владельца `userId`, `Cache-Control: private, max-age=300` и защитой от path traversal.
   - На фронтенде `avatar.jsx` загружает изображения с JWT-заголовком `Authorization: Bearer`, кэширует `objectUrl` в памяти и при отсутствии/ошибке автоматически откатывается к цветным инициалам.
3. **Обновление имён:** в `TelegramMapper` и `MattermostConnector` добавлен 5-минутный TTL на кэши пользователей/чатов (+ инвалидация по `UpdateUser`/`UpdateChatTitle`), а `MessageService.ensureMember` обновляет `displayName` при любом изменении реального имени, не только при замене заглушки.
4. **Live-статусы и STOMP `/user/queue/presence`:**
   - Telegram обновляет статус по `TdApi.UpdateUserStatus` и при `syncChats`.
   - Mattermost запрашивает `POST /api/v4/users/status/ids` при `syncChats`, слушает WS-событие `status_change` и дополнительно опрашивает статусы активных аккаунтов раз в 15 секунд (`pollActiveStatuses`), отправляя обновления в `/user/queue/presence` только при реальном изменении статуса.

## Alternatives Considered

### Прямые ссылки на внешние URL аватарок в браузере
- Минусы: браузер не может передать Bearer-токен Mattermost в `<img src>`, а ссылки TDLib не существуют вне сервера; возникает риск утечки токенов.
- Отклонено в пользу локального кэша `./uploads/avatars/` и авторизованных эндпоинтов `/api/chats/{id}/avatar` и `/api/files/members/{id}/avatar`.

### Полагаться только на Mattermost WebSocket `status_change`
- Минусы: современные серверы Mattermost не всегда рассылают `status_change` всем участникам, из-за чего статус в UI обновлялся только после перезагрузки страницы.
- Отклонено в пользу гибридного подхода: WS `status_change` + 15-секундный фоновый опрос `/api/v4/users/status/ids` с дедупликацией по `lastKnownStatuses`.

## Consequences
- Аватарки и статусы работают единообразно для Telegram и Mattermost без утечки внешних токенов на клиент.
- На фронтенде `selectedChat` обновляется при каждом `refreshAccountsAndChats()` и через STOMP `/user/queue/presence` без перезагрузки страницы.
- Локальная папка `./uploads/avatars/` расширяет single-node ограничение хранилища ([ADR-006](./ADR-006-db-idempotency-tx-isolation-and-storage.md)).
