# frontend

## Overview
Monorepo React 19 + Vite + Tailwind CSS + shadcn/ui frontend workspace for the Multi-Messenger unified inbox (with lazy scroll-up history loading, scrollHeight anchoring, and provider rate-limit banner).

## Subdirectories & Boundaries
- `src`: [src/EGM.md](./src/EGM.md) - Root React SPA shell (`App.jsx`), JWT/REST API client (`api.js`), STOMP WebSocket client (`stomp.js`), custom hooks (`hooks/`), `components` (including `components/messages/`), and `lib` utilities (`cn`, `format.js`, `mediaCache.js`).
