# Architecture

Status: **proposed, awaiting owner approval.** Nothing described here is built yet.

## 1. Intent

A personal Android messaging app: private one-to-one chat with media, voice messages and
audio/video calls, on Firebase. Antigravity owns the UI; Claude owns everything below it.

**Goals:** messages that survive bad networks, calls that ring reliably and connect across networks,
and data only conversation members can reach.

**Not now:** group chats (the model is ready for them), Updates/stories, iOS, end-to-end encryption.

**Failure would be:** fake backends behind real screens, notifications sent from clients, or calls
that work only on one Wi-Fi network.

### Decided by the owner (2026-12-01)

- Kotlin with Jetpack Compose.
- One-to-one now, on a member-list model that can add groups without migration.

Everything else below is Claude's proposal.

## 2. Approaches considered

| | A. Direct Firestore + triggers (recommended) | B. All writes through functions | C. Own local database + sync |
|---|---|---|---|
| Sending a message | App writes to Firestore; rules check it; a function fans out | App calls a function | App writes to Room; sync engine uploads |
| Offline | Built into the Firestore SDK | Must be built | Full control |
| Latency | Lowest | Adds a round trip and cold starts | Low |
| Server control | Good: sensitive actions still use functions | Highest | Good |
| Effort and risk | Lowest | Medium | Highest: two sources of truth |

**A**, with functions for anything rules cannot safely decide: usernames, opening conversations,
user search, calls, TURN credentials and account deletion.

## 3. System

```
 Compose UI + ViewModels (Antigravity)
            |  Kotlin interfaces only (API_CONTRACTS.md)
 Data, media, notifications, calling (Claude)
            |
   +--------+----------+-------------+--------------+
   |        |          |             |              |
  Auth   Firestore   Storage   Realtime DB     Functions (2nd gen)
         messages,   media     presence,       fan-out, FCM, calls,
         profiles,             typing          usernames, TURN creds
         call state                                  |
                                              FCM -> devices

 Call media: device <--- WebRTC (DTLS-SRTP) ---> device, via TURN when needed
```

**Realtime Database is an addition to the brief's service list.** Firestore has no presence support;
Firebase's documented solution uses Realtime Database
([source](https://firebase.google.com/docs/firestore/solutions/presence)). It also suits typing
indicators, which would otherwise be billed Firestore writes.

## 4. Modules and ownership

| Module | Contents | Owner |
|---|---|---|
| `:app` | Application, manifest, dependency wiring, deep-link entry | Claude |
| `:ui` | Composables, ViewModels, navigation, theme, icons, strings | **Antigravity** |
| `:core:contracts` | Models and interfaces. No Firebase or Android UI types | Claude |
| `:core:data` | Firebase implementations, upload outbox | Claude |
| `:core:media` | Capture, compression, voice recording and playback | Claude |
| `:core:notifications` | FCM service, channels, notification building | Claude |
| `:core:calling` | WebRTC, Telecom, call service | Claude |
| `:core:testing` | In-memory doubles for tests and Compose previews; never a release dependency | Claude |
| `functions/`, rules, `firebase.json` | Backend | Claude |

Rules of the boundary:

1. `:ui` depends only on `:core:contracts`, plus `:core:testing` for previews and tests.
2. Firebase types never cross the boundary.
3. Contract changes go into `API_CONTRACTS.md` first, with a version bump.
4. Claude scaffolds the Gradle project once. Antigravity starts in `:ui` after that commit.

## 5. Stack

Latest stable versions on 2026-12-01, read from the package repositories. Compatibility as a set is
**not yet tested**; Phase 2 pins what actually builds.

| Item | Version | Note |
|---|---|---|
| Kotlin | 2.4.21 | |
| Android Gradle Plugin | 9.5.3 | |
| Gradle wrapper | 9.9.3 | |
| Compose BOM | 2026.11.01 | |
| Firebase BoM | 35.2.0 | |
| Hilt | 2.60.1 | |
| Media3 | 1.11.1 | Playback and video compression |
| WorkManager / Room | 2.12.0 / 2.8.5 | Room holds only the upload outbox |
| core-telecom | 1.1.0 | Stable since 2026-11-04 |
| WebRTC | `io.github.webrtc-sdk:android` 150.7871.09 | See CALLING_ARCHITECTURE.md |
| Functions | Node 24, `firebase-functions` 7.4.0, `firebase-admin` 14.5.1 | TypeScript |
| Rules tests | `@firebase/rules-unit-testing` 6.0.0 | |

`minSdk` 26, `compileSdk`/`targetSdk` 36 unless a dependency needs newer.

## 6. Key behaviours

**Sending text.** The client picks the message ID, so a retry cannot create a duplicate. Firestore
queues the write offline. A pending write shows as `Sending`, a server-confirmed one as `Sent`.

**Sending media.** Outbox row in Room -> compress and make a thumbnail -> WorkManager upload with
progress -> create the message only after upload succeeds. This survives process death; failures
keep the row and offer retry.

**Receipts.** One watermark per member (`lastDeliveredAt`, `lastReadAt`), not a write per message.

**Unread counts.** Written only by functions. Triggers run at least once and unordered, so each
message's fan-out is recorded in the same transaction that increments the count.

**Pagination.** A live listener on the newest 50 messages; older pages of 50 by cursor.

**Logout.** Remove this device's registration, stop listeners, sign out, then clear the Firestore
cache, outbox and media cache, so the next account sees nothing.

## 7. Testing

| Level | Tool |
|---|---|
| Rules (Firestore, Storage, RTDB) | Emulator Suite. Every allow has a matching deny test |
| Functions | Emulator Suite, including duplicate-event tests |
| Repositories | Android tests against emulators |
| Calls, Doze, lock screen | Two physical phones on different networks |

A phase is complete only when its tests have run and their output is recorded in
`IMPLEMENTATION_STATUS.md`.

## 8. Cost

Blaze is required for Storage and for deploying Functions. It includes no-cost allowances, but it is
pay-as-you-go: there is **no hard spending cap**, and a budget alert only notifies. Main cost drivers
are media storage and download, Firestore reads, and TURN traffic for relayed video.

## 9. Decisions still open

| # | Decision | Recommendation | Needed by |
|---|---|---|---|
| 1 | Approve this design | Approach A | Now |
| 2 | Application ID (permanent once published) | Owner's choice | Phase 2 |
| 3 | New Firebase project on Blaze, with a budget alert | Yes; owner enables billing | Phase 2 (project), Phase 5 (Storage) |
| 4 | Region (Firestore location is permanent) | Nearest to most users. `us-central1` gets Storage's free tier | Phase 2 |
| 5 | Realtime Database | Yes | Phase 4 |
| 6 | Git, and moving the folder out of OneDrive | Yes to both | Phase 2 |
| 7 | Google Play or direct install | Owner's choice | Phase 8 |
| 8 | TURN provider | Cloudflare Realtime TURN | Phase 7 |

Phases 2-4 can be developed on local emulators before any billing is enabled.
