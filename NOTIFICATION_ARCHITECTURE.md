# Notification Architecture

Status: proposed (Phase 6).

## 1. Registration: FIDs instead of tokens

The brief asks for FCM device tokens. Firebase has deprecated the registration-token APIs in favour of
**Firebase Installation IDs (FIDs)**, and recommends FIDs for new work. We use FIDs; this meets the same
requirement. [Source](https://firebase.google.com/docs/cloud-messaging/manage-tokens)

- `onRegistered()` writes `users/{uid}/devices/{fid}` with a fresh `updatedAt`. One document per device
  gives multi-device support.
- The SDK delivers the current FID on app starts, which covers refresh.
- Logout deletes the device document before signing out.
- A send that returns "unregistered" deletes that device. A daily job deletes devices unseen for 30 days;
  opening the app registers again.

`AndroidConfigV2` is a preview with an early-access SDK. We do not use it; revisit once it is stable.
[Source](https://firebase.google.com/docs/cloud-messaging/send/v2-api)

## 2. Sending

Functions only. Payloads are data messages so the app controls grouping, actions and deduplication.

| Event | Priority | TTL | Recipients |
|---|---|---|---|
| Message | High | 1 day | Other members, unless muted, blocked or disabled |
| Incoming call | High | 45 s (ring window) | All callee devices |
| Call cancelled / answered elsewhere | High, replaces the ringing notification | 45 s | Callee devices |
| Missed call | High | 1 day | All callee devices |
| Read on another device | Normal | 1 hour | The reader's other devices |

Every high-priority push must end in a visible change, or Android may deprioritise later ones.
[Source](https://firebase.google.com/docs/cloud-messaging/android-message-priority)
Devices whose notifications are off are skipped.

Payload: `v`, `kind`, `conversationId`, `messageId` or `callId`, `senderId`, `senderName`, `preview`,
`sentAt`. With previews off, the server sends "New message" and no text. Payload text passes through
Google's servers.

## 3. Receiving

1. Post the notification immediately, with no network call in `onMessageReceived`.
2. Then an expedited WorkManager job syncs the conversation and advances `lastDeliveredAt`.

So "delivered" means the device received it, even if the app was not opened.

**Deduplication:** one notification per conversation (tag = conversation ID, `MessagingStyle`); recent
message IDs are remembered and repeats ignored; nothing is posted for the conversation on screen.

## 4. Channels

| ID | Importance | Use |
|---|---|---|
| `messages` | High | Messages |
| `calls_incoming` | Max, ringtone | Ringing calls |
| `calls_ongoing` | Low | Active call |
| `calls_missed` | Default | Missed calls |
| `uploads` | Low | Upload progress |

Users can override channels in system settings; code cannot raise a lowered channel.

## 5. Permissions

- Android 13+: request `POST_NOTIFICATIONS` after sign-in, with a reason first. If denied, show the state
  in settings with a link. Calls then ring only while the app is open.
- Android 14+: check `canUseFullScreenIntent()`. If unavailable, use a heads-up `CallStyle` notification
  and offer the settings link.

## 6. Deep links

`chatapp://conversation/{cid}?message={mid}` and `chatapp://call/{callId}`, as explicit immutable
`PendingIntent`s to `:app`. They are not exported to the browser. The target is resolved after checking
sign-in and that the notification's account is the current one. IDs are never treated as authorization.

Actions: inline Reply and Mark as read for messages; Answer and Decline for calls.

## 7. Limits to be honest about

- Force-stopped apps receive nothing until opened.
- Some manufacturers kill background apps beyond standard Android rules.
- Devices without Google Play services do not get FCM.

## 8. Test plan

Foreground, background, swiped away, Doze (`adb shell dumpsys deviceidle force-idle`), reboot, permission
denied, two devices on one account, duplicate events, logout then send, account switch, and locked screen.
