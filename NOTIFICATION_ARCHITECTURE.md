# Notification Architecture

Status: proposed (Phase 6). FCM is the only Firebase service used.

## 1. Registration: FIDs instead of tokens

The brief asks for FCM device tokens. Firebase has deprecated the registration-token APIs in favour of
**Firebase Installation IDs (FIDs)**. We use FIDs, which meets the same requirement.
[Source](https://firebase.google.com/docs/cloud-messaging/manage-tokens)

- `onRegistered()` calls `register_device`, which stores the FID with a fresh time. One row per device.
- The SDK delivers the current FID on app starts, which covers refresh.
- Logout calls `unregister_device` before signing out. If offline, it is retried, and registering the FID for
  another account moves it.
- A send that returns "unregistered" deletes the row. Devices unseen for 30 days are pruned; opening the app
  registers again.

`AndroidConfigV2` is a preview with an early-access SDK, so it is not used.

## 2. Sending

```
 message / call change  --same transaction-->  private.push_outbox
        |                                           |
        +-- pg_net pokes push-dispatch after commit |
        +-- cron sweep every 30 s (missed pokes) ---+
                                                    v
                        Edge Function push-dispatch -> FCM HTTP v1 (`fid` target)
```

Because the outbox row is written in the same transaction as the message, a push cannot be lost, or sent
for a message that failed to save. Failures retry with backoff; `dedupe_key` stops duplicates in the
outbox. A crash after FCM accepts but before we record it can send twice; the client ignores the repeat.
FCM's v1 API accepts a `fid` target
([source](https://firebase.google.com/docs/reference/fcm/rest/v1/projects.messages)).

Payloads are data messages so the app controls grouping, actions and deduplication.

| Event | Priority | TTL | Recipients |
|---|---|---|---|
| Message | High | 1 day | Other members, unless muted, blocked or disabled |
| Incoming call | High | 45 s | All callee devices |
| Call cancelled / answered elsewhere | High, replaces the ringing notification | 45 s | Callee devices |
| Missed call | High | 1 day | All callee devices |
| Read on another device | Normal | 1 hour | The reader's other devices |

High-priority pushes must end in a visible change, or later ones may be deprioritised
([source](https://firebase.google.com/docs/cloud-messaging/android-message-priority)). Devices with
notifications off are skipped. Expired call invitations are dropped, not sent late.

Payload: `v`, `kind`, `account`, `conversationId`, `messageId` or `callId`, `senderId`, `senderName`,
`preview`, `sentAt`. With previews off, the server sends no text. Preview text passes through Google.

## 3. Receiving

1. Post the notification immediately, with no network call in `onMessageReceived`.
2. Then an expedited WorkManager job syncs the conversation and calls `mark_delivered`.

So "delivered" means the device received it, even if the app was not opened.

Drop the push if `account` is not the signed-in user. One notification per conversation (`MessagingStyle`);
repeated message IDs are ignored; nothing is posted for the conversation on screen.

## 4. Channels

| ID | Importance | Use |
|---|---|---|
| `messages` | High | Messages |
| `calls_incoming` | Max, ringtone | Ringing |
| `calls_ongoing` | Low | Active call |
| `calls_missed` | Default | Missed calls |
| `uploads` | Low | Upload progress |

## 5. Permissions

- Android 13+: request `POST_NOTIFICATIONS` after sign-in, with a reason first. If denied, calls ring only
  while the app is open, and settings says so.
- Android 14+: check `canUseFullScreenIntent()`; otherwise use a heads-up `CallStyle` notification and offer
  the settings link.

## 6. Deep links

`talkora://conversation/{id}?message={id}` and `talkora://call/{id}`, as explicit immutable
`PendingIntent`s, not exported to the browser. IDs are never treated as authorization.

Actions: Reply and Mark as read for messages; Answer and Decline for calls.

## 7. Limits to be honest about

- Force-stopped apps receive nothing until opened.
- Some manufacturers kill background apps beyond standard Android rules.
- Devices without Google Play services do not get FCM.
- A paused Supabase Free project sends nothing.

## 8. Test plan

Foreground, background, swiped away, Doze, reboot, permission denied, two devices on one account, duplicate
and delayed outbox rows, Edge Function down then recovered, logout then send, account switch, locked screen.
