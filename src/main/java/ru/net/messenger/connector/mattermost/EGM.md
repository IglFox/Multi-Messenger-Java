# mattermost

## Overview
Implements the `ProviderType.MATTERMOST` connector using `java.net.http.HttpClient` for REST API v4 and WebSocket real-time events.

## Interface
- `[MattermostConnector.java:MattermostConnector]` - `ProviderType.MATTERMOST` connector implementing `MessageSender`, `MessageEditor`, `MessageDeleter`, `ReadStateUpdater`, `HistoryLoader`, `PresenceSupport`, `SelfPresenceUpdater` (`providerType`, `useThreadRootForReply`, `restoreActiveSession`, `verifyConnection`, `syncChats`, `loadHistoryBefore`, `sendMessage`, `sendAttachment`, `editMessage`, `deleteMessage`, `markAsRead`, `refreshPresence`, `updateSelfPresence`, `disconnect`, `shutdown`, `MattermostCredentials` record)

## Invariants
- `[MattermostConnector.java:MattermostConnector]` - Validates `creds.serverUrl()` via `ConnectorNetworkGuard.validateHttpUrl` before every HTTP request and WebSocket dial, and configures `HttpClient.Redirect.NEVER` to prevent SSRF bypass via HTTP redirects
- `[MattermostConnector.java:MattermostConnector]` - Keys `userNameCache` by `accountId:mmUserId` with 5-min TTL (`USER_CACHE_TTL`), bounded size (`MAX_USER_CACHE_SIZE`), and eviction on `disconnect`
- `[MattermostConnector.java:MattermostConnector]` - Caps WebSocket `frameBuffer` at `MAX_WS_FRAME_CHARS` (1 MB), uses `root_id` for replies (`useThreadRootForReply() == true`), and rejects replying to system posts

## Side Effects
- `[MattermostConnector.java:MattermostConnector]` - Performs HTTP/WebSocket calls to Mattermost server (`posted`, `post_edited`, `post_deleted`, `channel_viewed`), polls `/api/v4/users/status/ids` every 15s (`pollActiveStatuses`, gated on active STOMP sessions in `SimpUserRegistry` when available), downloads user avatars to `./uploads/avatars/`, maintains `activeSockets`/`accountUserIds`/`accountOwnerUserIds`/`activeCredentials`/`dmPeerToChannelId`/`lastKnownStatuses` in memory, and publishes `ConnectorEvent`s via `ConnectorEventSink`

## Verification
- Run: `mvn test`
