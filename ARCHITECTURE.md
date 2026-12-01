# Architecture (Talkora)

Status: **v2 (Supabase).** On 2026-12-01 the owner asked to unblock Antigravity, so the Gradle scaffold and
contracts were built. The backend design has not been explicitly approved, and no backend is built.
The earlier Firebase proposal is in Git, commit `3ac0b23`.

## 1. Intent

A personal Android messaging app: private one-to-one chat with media, voice messages and audio/video
calls. Antigravity owns the UI; Claude owns everything below it.

**Goals:** messages that survive bad networks, calls that ring reliably and connect across networks, and
data only conversation members can reach.

**Not now:** group chats (the model is ready), Updates/stories, iOS, end-to-end encryption.

**Failure would be:** fake backends behind real screens, notifications sent from clients, or calls that
work only on one Wi-Fi network.

### Decided by the owner (2026-12-01)

- Kotlin with Jetpack Compose.
- One-to-one now, groups-ready.
- **Supabase for the database. Firebase for notifications only.**
- Git in this folder.
- App ID in the form `com.<name>.com`, name chosen by Claude: **`com.talkora.com`**, app name **Talkora**.

### How Claude reads "Firebase for notification only"

| Brief's Firebase service | Now |
|---|---|
| Authentication | Supabase Auth |
| Firestore | Supabase Postgres |
| Storage | Supabase Storage |
| Cloud Functions | Postgres functions and Supabase Edge Functions |
| Cloud Messaging | **Firebase, kept** |
| App Check | **Dropped.** It does not protect Supabase |
| Crashlytics | **Dropped.** No crash reporting unless the owner wants it back |

With only FCM, the Firebase project does not need the Blaze plan.

## 2. Approaches considered

Supabase's Android client has no offline database like Firestore's, so this choice matters more now.

| | A. Local database + RPC + realtime hints (recommended) | B. Direct table access + Postgres Changes | C. Third-party sync engine |
|---|---|---|---|
| Reading | UI reads Room; the app syncs it | UI reads the network | UI reads a synced local copy |
| Sending | Room outbox, then one database function | Insert into the table | Engine uploads |
| Offline | Full: history and queued sends | None | Full |
| Realtime | Private broadcast (Supabase's recommended method) | Simpler, scales less well | Engine |
| Effort | Highest | Lowest | Medium, plus another paid vendor |

**A.** A chat app that shows nothing offline and loses unsent messages would miss the first goal.

## 3. System

```
 Compose UI + ViewModels (Antigravity)
            |  Kotlin interfaces only (API_CONTRACTS.md)
 Data, sync, media, notifications, calling (Claude)
     |            |
   Room      +----+------+----------+------------+-----------------+
 (local      |           |          |            |                 |
  copy,    Auth      Postgres    Storage      Realtime        Edge Functions
  outbox)            RPC + RLS   private      private         push, TURN, forward,
                         |       buckets      channels        account deletion
                         |                                         |
                    push outbox ---------------------------> FCM -> devices

 Call media: device <--- WebRTC (DTLS-SRTP) ---> device, via TURN when needed
```

## 4. Modules and ownership

| Module | Contents | Owner |
|---|---|---|
| `:app` | Application, manifest, wiring, deep-link entry | Claude |
| `:ui` | Composables, ViewModels, navigation, theme, icons, strings | **Antigravity** |
| `:core:contracts` | Models and interfaces; no Supabase or Firebase types | Claude |
| `:core:data` | Supabase client, Room, sync, outbox | Claude |
| `:core:media` | Capture, compression, voice recording and playback | Claude |
| `:core:notifications` | FCM service, channels, notifications. The only Firebase user | Claude |
| `:core:calling` | WebRTC, Telecom, call service | Claude |
| `:core:testing` | In-memory doubles for tests and previews; never in a release | Claude |
| `supabase/` | Migrations, policies, Edge Functions, tests | Claude |

1. `:ui` depends only on `:core:contracts`, plus `:core:testing` for tests. The app's `uiPreview` build type runs
   the UI on `:core:testing` sample data; debug and release do not contain it.
2. Backend types never cross the boundary. (This change of backend altered only a few contract lines.)
3. Contract changes go into `API_CONTRACTS.md` first, with a version bump.
4. Claude scaffolds the Gradle project once. Antigravity starts in `:ui` after that commit.

## 5. Stack

The Android scaffold versions are pinned in `gradle/libs.versions.toml` and build together. Supabase, Firebase,
Room, Media3, Telecom and WebRTC are not added yet, so they are unproven.

| Item | Version |
|---|---|
| Kotlin / AGP / Gradle | 2.4.21 / 9.5.3 / 9.9.3 |
| Compose BOM | 2026.09.00 (2026.11.01 needs Android SDK 37.1, not installed) |
| supabase-kt BOM / Ktor | 3.9.0 / 3.6.2 |
| Firebase BoM (messaging only) | 35.2.0 |
| Hilt | 2.60.1 |
| Room / WorkManager / Media3 | 2.8.5 / 2.12.0 / 1.11.1 |
| core-telecom | 1.1.0 |
| WebRTC | `io.github.webrtc-sdk:android` 150.7871.09 |

`minSdk` 26; `compileSdk` 37; `targetSdk` 36.

**Local tools:** Supabase CLI is 2.117.0; 3.4.0 is current. In v2 some commands could target the hosted
project by default; v3 is local by default and confirms hosted changes
([source](https://supabase.com/changelog/supabase-cli-v3)). Recommended: upgrade before linking a hosted
project. Docker is installed but was not running; the local stack needs it.

## 6. Key behaviours

**Ordering.** Each message gets a `seq` from its conversation's counter, taken under a row lock, so order
matches commit order.

**Sync.** Every change to a message (send, edit, delete, reaction) also gets a new `change_seq`. After a
reconnect the app asks for everything above the last `change_seq` it saw, so no update is missed.

**Realtime is a hint.** Broadcasts carry only an ID and `change_seq`; the app then reads the row under RLS.
Realtime caches channel permissions until the token refreshes
([source](https://supabase.com/docs/guides/realtime/authorization)), so row content is not put in broadcasts.

**Sending.** The client picks the message UUID; `send_message` ignores a repeat. Media uploads first
(resumable, with progress, through WorkManager), then the message is created.

**Receipts and unread.** One watermark per member. Unread is counted from the database, so no counter can
drift.

**Logout.** Remove this device's registration, sign out (local scope), close channels, delete Room, the
outbox and media cache.

## 7. Testing

| Level | Tool |
|---|---|
| Schema, RLS, functions | pgTAP through `supabase test db`; every allow has a deny test |
| Edge Functions | Deno tests against the local stack |
| Repositories and sync | Android tests against the local stack, including dropped connections |
| Calls, Doze, lock screen | Two physical phones on different networks |

`supabase db advisors` runs before each migration is committed. A phase is complete only when its test
output is in `IMPLEMENTATION_STATUS.md`.

## 8. Cost and plan limits

| Supabase Free | Effect here |
|---|---|
| Pauses after about 7 days of low activity | Messaging and calls stop until restored by hand |
| 1 GB files, 5 GB egress a month | Reached quickly with video |
| 50 MB per file | Video limit set to 50 MB |
| 200 realtime connections, 100 messages/s | Fine for a personal app |
| 500 MB database | Fine at first |

Sources: [pricing](https://supabase.com/pricing.md),
[files](https://supabase.com/docs/guides/storage/uploads/file-limits),
[realtime](https://supabase.com/docs/guides/realtime/limits),
[pausing](https://supabase.com/docs/guides/platform/free-project-pausing).
Pro is not paused, has 100 GB of files and 250 GB of egress, and its spend cap is on by default.

**Email needs its own provider.** Supabase's built-in email sends only to project team members, 2 per hour
([source](https://supabase.com/docs/guides/auth/auth-smtp)). Nobody else can register until a custom SMTP
service is set up.

## 9. Open decisions

| # | Decision | Recommendation | Needed by |
|---|---|---|---|
| 1 | Approve this design | Approach A | Now |
| 2 | Start Docker Desktop | Yes; local Supabase costs nothing | Phase 2 |
| 3 | Upgrade Supabase CLI to v3 | Yes | Phase 2 |
| 4 | Move the folder out of OneDrive | Yes; sync can also damage `.git` | Phase 2 |
| 5 | Hosted Supabase project, plan and region | Free to start; region nearest users | First real device test |
| 6 | SMTP provider | Owner's choice | First outside user |
| 7 | Firebase project (FCM only, no billing) | Yes | Phase 6 |
| 8 | Crash reporting | Optional | Phase 8 |
| 9 | TURN provider | Cloudflare Realtime TURN | Phase 7 |
| 10 | Google Play or direct install | Owner's choice | Phase 8 |
