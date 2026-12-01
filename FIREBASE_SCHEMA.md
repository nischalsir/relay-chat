# Firebase Schema

Status: proposed. "Server" means Cloud Functions with the Admin SDK.

## 1. Firestore

### `users/{uid}`: public profile
| Field | Type | Writer |
|---|---|---|
| `username`, `usernameLower` | string | Server (`claimUsername`) |
| `displayName` | string, 1-50 | Owner |
| `bio` | string, 0-160 | Owner |
| `photoPath` | Storage path or null | Owner |
| `createdAt`, `updatedAt` | timestamp | Server / owner |

Email is never stored here.

### `users/{uid}/private/settings`: owner only
`notifications { messages, calls, showPreview }`, `privacy { shareLastSeen, shareReadReceipts }`.

### `users/{uid}/devices/{fid}`: owner writes, server reads
`fid`, `model`, `appVersion`, `notificationsEnabled`, `updatedAt`. The document ID is the Firebase
Installation ID (see NOTIFICATION_ARCHITECTURE.md).

### `users/{uid}/blocks/{otherUid}`: owner only
`createdAt`.

### `users/{uid}/inbox/{cid}`: the chat list, one row per user
| Field | Writer |
|---|---|
| `type`, `otherUid` (direct only) | Server |
| `lastMessage { id, senderId, type, preview, sentAt }` | Server |
| `unreadCount` (capped at 100, shown as 99+), `sortAt` | Server |
| `pinned`, `archived`, `mutedUntil` | Owner |

`users/{uid}/inbox/{cid}/hidden/{mid}`: messages this user deleted for themselves. Owner only.

### `usernames/{usernameLower}`: server only
`uid`. Format `^[a-z0-9_]{3,20}$`. Claimed in a transaction, which guarantees uniqueness.

### `conversations/{cid}`
`type` (`direct` | `group`), `memberIds[]`, `createdBy`, `createdAt`, `title` and `photoPath` (groups,
later), `schemaVersion`. Server-written.

A direct conversation's ID is `d_{smallerUid}_{largerUid}`, so two people can never have duplicates.

### `conversations/{cid}/members/{uid}`
`role`, `joinedAt` (server); `lastDeliveredAt`, `lastReadAt`, `lastReadMessageId` (that member, forward
only). If a user turns read receipts off, their client does not publish `lastRead*`; unread state is
then advanced through the `markReadPrivately` function.

### `conversations/{cid}/messages/{mid}`: ID chosen by the client
| Field | Notes |
|---|---|
| `senderId` | Must equal the signed-in user |
| `type` | `text`, `image`, `video`, `file`, `voice`, `call`, `system`. The last two are server-only |
| `text` | 0-4000 characters; required for `text`, a caption for media |
| `media` | See below |
| `replyTo` | `{ messageId, senderId, type, preview }` |
| `forwarded` | boolean |
| `reactions` | map of `uid -> emoji`; each member may change only their own key |
| `sentAt` | Server timestamp; the ordering key |
| `editedAt`, `deletedAt` | timestamp or null |

`media`: `path`, `thumbPath`, `mimeType`, `sizeBytes`, `fileName`, `width`, `height`, `durationMs`,
`waveform` (voice, up to 64 values 0-100). **No binary data and no download URLs.**

Reactions as a map keep one listener per conversation. Very large groups would need a subcollection.

Editing: text by the sender, within 24 hours. Delete for everyone: sender only; clears `text`, `media`,
`replyTo`, `reactions`, sets `deletedAt`, and a function deletes the files.

Forwarding a media message copies the file into the target conversation through `forwardMedia`, because
members of the target cannot read the source conversation's files.

### `conversations/{cid}/fanout/{mid}`: server only
Records that a message was fanned out. Removed by a TTL policy after 7 days.

### `calls/{callId}`
`type` (`audio` | `video`), `conversationId`, `callerId`, `calleeId`, `participantIds[]`, `state`,
`createdAt`, `ringExpiresAt`, `answeredAt`, `endedAt`, `endReason`, `callerFid`, `answeredFid`.
Server-written. State machine in CALLING_ARCHITECTURE.md.

`calls/{callId}/signals/{id}`: `from`, `kind` (`offer` | `answer` | `candidate` | `restart`), `payload`,
`createdAt`. Participants create and read; never update. Deleted by TTL after one day.

### `reports/{id}`, `rateLimits/{key}`
Reports: create-only for users. Rate limits: server only.

## 2. Realtime Database

```
/status/{uid}/connections/{connId} = true        removed by onDisconnect (multi-device)
/status/{uid}/lastSeen             = timestamp   set by onDisconnect
/typing/{cid}/{uid}                = timestamp   removed by onDisconnect; stale after 6 s
/contacts/{uid}/{otherUid}         = true        server-written: who may see uid's status
/membership/{cid}/{uid}            = true        server-written: who may see typing
```

The last two exist because Realtime Database rules cannot read Firestore. On Android the connection
closes after 60 seconds without listeners, so the presence service keeps one open while the app is in
the foreground. Status reflects the Realtime Database connection and can briefly be wrong.

A user who hides last seen does not publish `/status`.

## 3. Storage

| Path | Limit | Types |
|---|---|---|
| `avatars/{uid}/{file}` | 5 MB | image |
| `conversations/{cid}/{uid}/{mid}/{file}` | image 10 MB, voice 10 MB, document 50 MB, video 100 MB | allow-list |

Limits are proposed defaults. Thumbnails are made on the device before upload, at up to 320 px.

Files are fetched by path through the authenticated SDK. Download URLs are not stored or shared: each
carries a long-lived token that bypasses rules.

A daily function deletes uploads older than 24 hours that no message references.

## 4. Queries and indexes

| Query | Index |
|---|---|
| Inbox: `archived == false`, `sortAt desc` | Composite |
| Messages: `sentAt desc`, limit 50 | Automatic |
| Unread recount: `sentAt > lastReadAt`, count | Automatic |
| Call history: `participantIds array-contains uid`, `createdAt desc` | Composite |
| Media gallery: `type in [...]`, `sentAt desc` | Composite |
| Stale devices (collection group): `updatedAt <` | Collection-group exemption |

Pinned chats are sorted first on the device. TTL policies: `fanout.expireAt`, `signals.expireAt`.

## 5. Functions

| Name | Kind | Purpose |
|---|---|---|
| `claimUsername` | callable | Set or change username |
| `searchUsers` | callable | Username prefix search; rate limited, honours blocks |
| `openDirectConversation` | callable | Create or return the conversation, members, inbox rows, RTDB mirrors |
| `forwardMedia` | callable | Copy a file after checking both memberships |
| `markReadPrivately` | callable | Advance unread without publishing a receipt |
| `startCall`, `acceptCall`, `declineCall`, `endCall` | callable | Transactional call state |
| `getIceServers` | callable | Short-lived TURN credentials, participants only |
| `signOutEverywhere`, `deleteAccount` | callable | Session and account management |
| `onMessageCreated` | trigger | Inbox, unread, FCM |
| `onMessageUpdated` | trigger | Preview refresh, file cleanup after deletion |
| `onMemberRead` | trigger | Recount unread; clear notifications on the user's other devices |
| `expireCall` | task queue | Mark unanswered calls missed |
| `pruneDevices`, `pruneOrphanUploads` | scheduled | Daily cleanup |

`onMessageCreated` skips the increment when the member's `lastReadAt` already covers the message, and
treats sending as reading for the sender.
