# capability

## Overview
Defines optional capability marker interfaces and capability enum values implemented by `MessengerConnector` providers and queried via `ConnectorRegistry.getCapabilities(ProviderType)`.

## Interface
- `[ConnectorCapability.java:ConnectorCapability]` - Enum of optional connector capabilities (`MESSAGE_SENDER`, `MESSAGE_EDITOR`, `MESSAGE_DELETER`, `READ_STATE_UPDATER`, `HISTORY_LOADER`, `PRESENCE_SUPPORT`, `AVATAR_SUPPORT`, `ATTACHMENT_LOADER`, `SELF_PRESENCE_UPDATER`)
- `[MessageSender.java:MessageSender]` - Outbound text and attachment sending (`sendMessage`, `sendAttachment`)
- `[MessageEditor.java:MessageEditor]` - Outbound message editing (`editMessage`)
- `[MessageDeleter.java:MessageDeleter]` - Message deletion (`deleteMessage`, `supportsRevokeForEveryone`)
- `[ReadStateUpdater.java:ReadStateUpdater]` - Outgoing read-receipt / mark-as-read propagation (`markAsRead`)
- `[HistoryLoader.java:HistoryLoader]` - Cursor-based paginated history backfill (`loadHistoryBefore`)
- `[PresenceSupport.java:PresenceSupport]` - Peer presence refresh (`refreshPresence`)
- `[AvatarSupport.java:AvatarSupport]` - Background avatar synchronization (`syncAvatars`)
- `[AttachmentLoader.java:AttachmentLoader]` - Lazy attachment download (`downloadAttachment`)
- `[SelfPresenceUpdater.java:SelfPresenceUpdater]` - Self online-status control (`updateSelfPresence`, `isServerManualStatus`)

## Invariants
- Capability interfaces accept `ConnectorAccountContext` (never JPA entities) to keep `connector/` isolated from `domain/` and `repo/`.
- `SelfPresenceUpdater.isServerManualStatus` defaults to `false`; providers that maintain a server-side manual override flag (e.g., Mattermost) override it so `AUTO` mode never clobbers native-client statuses.

## Side Effects
- None directly; implementations perform provider-specific network/session I/O.

## Verification
- Run: `mvn test`
