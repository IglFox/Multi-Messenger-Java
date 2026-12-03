# ADR-003: Аутентификация (Stateless JWT + SecurityFilterChain), Real-time (STOMP) и Frontend

## Status
Accepted

## Date
2026-12-04

## Context
Веб-интерфейс и бэкенд разделены: SPA-клиент общается с сервером по REST и WebSocket. Необходимо защитить эндпоинты, безопасно передавать идентификатор пользователя и доставлять события в реальном времени (новые сообщения, письма, шаги 2FA Telegram).

## Decision
- **Аутентификация:** Spring Security (`SessionCreationPolicy.STATELESS`) + JWT (`jjwt`, HS256) в заголовке `Authorization: Bearer <token>` и `BCryptPasswordEncoder` для паролей.
- **Регистрация фильтра:** `JwtAuthFilter` (наследник `OncePerRequestFilter`) не помечается `@Component` и создаётся напрямую в `SecurityConfig`, чтобы исключить двойную регистрацию в сервлет-контейнере Tomcat.
- **Real-time:** WebSocket по протоколу STOMP (`/ws`) + `@stomp/stompjs` на фронтенде.
- **Frontend:** React + Vite + JavaScript (JSX) + Tailwind CSS v4.

## Alternatives Considered

### Cookie-сессии (`JSESSIONID`) и Thymeleaf / Vanilla JS
- Плюсы: меньше настройки на старте.
- Минусы: сложнее поддерживать многошаговый UI (вход в Telegram по коду/2FA, переключение аккаунтов и почтовых тредов) на чистом DOM; при cookie-аутентификации требуется CSRF-защита.
- Отклонено: React + Bearer JWT + STOMP дают чистую архитектуру для интерактивного мессенджера.

## Consequences
- CSRF отключён обоснованно (аутентификация только через явный заголовок `Authorization: Bearer`, не через cookie).
- При переходе на хранение JWT в `HttpOnly` cookie потребуется вернуть CSRF-защиту (зафиксировано в `TODO` в `SecurityConfig`).
