# mattermost

## Overview
Implements the `ProviderType.MATTERMOST` connector using `java.net.http.HttpClient` for REST API v4 and WebSocket real-time events.

## Interface
- `[MattermostConnector.java:MattermostConnector]` - `ProviderType.MATTERMOST` connector (`useThreadRootForReply`, `restoreActiveSession`, `verifyConnection`, `syncChats`, `fetchMessages`, `sendMessage`, `sendAttachment`, `disconnect`, `shutdown`, `MattermostCredentials` record)

## Invariants
- `[MattermostConnector.java:MattermostConnector]` - Validates `creds.serverUrl()` via `ConnectorNetworkGuard.validateHttpUrl` before every HTTP request and WebSocket dial
- `[MattermostConnector.java:MattermostConnector]` - Keys `userNameCache` by `accountId:mmUserId` with 5-min TTL (`USER_CACHE_TTL`), bounded size (`MAX_USER_CACHE_SIZE`), and eviction on `disconnect`
- `[MattermostConnector.java:MattermostConnector]` - Caps WebSocket `frameBuffer` at `MAX_WS_FRAME_CHARS` (1 MB), uses `root_id` for replies (`useThreadRootForReply() == true`), and rejects replying to system posts

## Side Effects
- `[MattermostConnector.java:MattermostConnector]` - Performs HTTP/WebSocket calls to Mattermost server, polls `/api/v4/users/status/ids` every 15s (`pollActiveStatuses`), downloads user avatars to `./uploads/avatars/`, maintains `activeSockets`/`accountUserIds`/`dmPeerToChannelId` in memory, publishes `IncomingMessageEvent`, and pushes `/user/queue/presence` via `RealtimeEventService`

## Verification
- Run: `mvn test`
