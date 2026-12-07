# ADR-002: Выбор интегрируемых каналов связи (Telegram TDLib + Mattermost + Email)

## Status
Accepted

## Date
2026-12-04

## Context
Цель проекта — объединить реальные личные переписки пользователя в едином веб-интерфейсе через расширяемую архитектуру коннекторов (`MessengerConnector` + `ConnectorRegistry`). В раннем черновике фигурировал Discord Bot API.

## Decision
Реализовать интеграцию с тремя каналами:
1. **Telegram** (личные аккаунты через `tdlight-java` / TDLib).
2. **Mattermost** (корпоративный/командный мессенджер через официальный REST API v4 + WebSocket).
3. **Email** (личные почтовые ящики через `jakarta.mail` / IMAP + SMTP).

## Alternatives Considered

### Telegram Bot API + Discord Bot API (JDA)
- Плюсы: простая регистрация по bot-токену.
- Минусы: боты не видят личные переписки пользователя и не соответствуют сценарию «все мои чаты в одном окне».
- Отклонено: пользовательские аккаунты Telegram через TDLib дают полноценный агрегатор.

### WhatsApp (неофициальные клиенты) и VK User API
- Плюсы: популярные мессенджеры.
- Минусы: неофициальные протоколы WhatsApp нестабильны и ведут к банам; VK закрыл доступ к методам `messages.*` для новых пользовательских приложений.
- Отклонено в пользу стабильных открытых протоколов (Mattermost REST/WS и Email IMAP/SMTP).

## Consequences
- `ProviderType` включает `TELEGRAM`, `MATTERMOST`, `EMAIL`.
- Устаревший [uml_diagram.png](../assets/uml_diagram.png) с Discord API подлежит замене на актуальную диаграмму в `docs/`.
- Учётные данные (пароли приложений Email, токены Mattermost) должны храниться в БД в зашифрованном виде (AES-256-GCM).
