# Project Assessment

Inspected 2026-12-01, read-only. No existing file was changed.

## 1. Summary

**There is no application here yet.** The folder holds one file, a UI reference image. There is no
source code, build system, Firebase configuration, documentation or Git repository.

The brief describes an existing project with working functionality. A search of the Desktop,
Documents and usual Android project folders (three levels deep, names containing "chat" or
"messag") found no other copy. If an app exists elsewhere, it needs to be copied in before Phase 2.

| Brief expects | Found |
|---|---|
| Android framework and language | None. Undecided |
| Source files, dependencies, navigation, components | None |
| UI designs and reference files | One image with two screens |
| Firebase configuration | None (`firebase.json`, `.firebaserc`, `google-services.json` all absent) |
| Implemented or unfinished features | None |
| Git repository | None, here or in any parent folder |

## 2. Files

| File | Size | Description |
|---|---|---|
| `d7ee638f3450a9afe694e41c333ec3cc.webp` | 96,098 bytes | Mockup of two phone screens |

The image's origin and licence are unknown. Treat it as a visual reference: do not crop its photos
or icons into the app.

## 3. What the mockup shows

The frames are iPhones. The Dynamic Island, iOS status bar and home indicator are part of the frame,
not the app UI, and should not be reproduced on Android.

**Chats screen:** search, camera and overflow buttons; a row of story tiles with unseen counts;
filter chips (All, Favorites, Work, Groups, one cut off at "Com"); a conversation list with avatar,
preview, relative time, unread badge, pin and read ticks; a bottom bar (Chats, Call, Updates,
Profile) and a separate "+" button.

**Conversation screen:** back, title, "2 People Active", video-call and overflow buttons; date
separator; incoming and outgoing bubbles with sender avatars, time and ticks; attachment shortcuts
(Files, Images, Audio, Video); message field and send button.

### Where the mockup and the brief differ

| Item | Mockup | Brief | Consequence |
|---|---|---|---|
| Group chats | Shown, including the only open conversation | Only one-to-one; groups "if implemented" | Changes the data model, rules and receipts |
| Stories / Updates | Story row and a tab | Not mentioned | A separate feature with its own storage and expiry |
| Filters (Favorites, Work...) | Shown | Not mentioned | Needs per-user labels |
| Pinned chats | Shown | Not mentioned | Needs per-user state |
| Audio call button | Not in the conversation header | Required | Needs a place in the UI |
| Voice recording control | "Audio" shortcut only, no mic button | Required | Needs a UI |
| Reply, reactions, edit, forward, typing | Not shown | Required | Need a UI |
| Sign-in, profile, settings, search, media viewer, call screens | Not shown | Required | Need designs from Antigravity |

## 4. Development machine

| Tool | State |
|---|---|
| Flutter / Dart | 3.47.5 stable / 3.13.4 |
| Android SDK platforms | 34, 35, 36, 36.1, 37.0 |
| Build tools | 35.0.0, 36.0.0 |
| NDK | 21.2, 28.0, 28.2, 29.0 |
| Android Studio JDK | OpenJDK 25.0.2 (a matching Gradle version is required) |
| Gradle | No global install. Use a project wrapper |
| Node / Firebase CLI | 24.21.0 / 15.32.0 |
| FlutterFire CLI | Not installed |
| Emulators | `streamix_phone`, `streamix_tv` (named for another project) |
| Connected devices | None |
| `JAVA_HOME`, `ANDROID_HOME` | Not set |

Two `agy.exe` (Antigravity) processes were running. Whether either was working in this folder was
not established; neither had written a file here at inspection time.

## 5. Firebase

The Firebase CLI is signed in. The account has three projects, and none is named for this app. They
belong to other work and should not be reused, so a dedicated project is needed.
**Creating it requires the owner's approval.**

## 6. MCP servers and tools

| Server or tool | State | Use here |
|---|---|---|
| Firebase MCP | Connected, authenticated | Project and app setup, rules, deployment |
| Google developer docs (in Firebase MCP) | Connected | Official Firebase, Android and Flutter docs |
| Dart / Flutter MCP | Connected | Only if Flutter is chosen |
| Desktop Commander, IDE diagnostics | Connected | Processes and diagnostics, if needed |
| Twilio docs | Connected | Reference for one TURN option |
| Web search | Available | WebRTC and TURN documentation |
| GitHub | **No MCP server.** `gh` CLI is signed in | Repository work, when requested |
| WebRTC docs | **No MCP server** | Web search instead |
| Very Good CLI MCP | Failed to connect | Not needed |

Other connected servers (Shopify, Gmail, Higgsfield, Cloudinary and similar) have no role here. No
server was installed and no permission was added. Firebase calls so far were reads only.

## 7. Verified platform constraints

1. **Cloud Storage requires the Blaze plan**, in force since 2026-02-03. On Spark, calls fail with
   402/403. Blaze keeps a no-cost allowance; new buckets get the free tier in `us-central1`,
   `us-east1` and `us-west1`.
   [Source](https://firebase.google.com/docs/storage/faqs-storage-changes-announced-sept-2024)
2. **Firestore has no native presence.** Firebase's documented approach uses Realtime Database
   `onDisconnect`. This adds a service the brief does not list.
   [Source](https://firebase.google.com/docs/firestore/solutions/presence)
3. **High-priority FCM must produce a visible notification**, or future messages may be
   deprioritised. [Source](https://firebase.google.com/docs/cloud-messaging/android-message-priority)
4. **Full-screen call screens on Android 14+** are limited to calling and alarm apps, and the user
   can revoke them. A heads-up notification fallback is required.
   [Source](https://developer.android.com/about/versions/14/behavior-changes-14)
5. **Background calls** use the Telecom library, a `phoneCall` foreground service and a `CallStyle`
   notification posted within 5 seconds.
   [Source](https://developer.android.com/develop/connectivity/telecom/voip-app/telecom)
6. **Storage rules can check Firestore membership**, limited to two document reads per evaluation
   and the default database.
   [Source](https://firebase.google.com/docs/storage/security/rules-conditions)
7. **App Check settings depend on distribution.** `PLAY_RECOGNIZED` is required by default and is
   unavailable to apps not on Google Play.
   [Source](https://firebase.google.com/docs/app-check/android/play-integrity-provider)

8. **FCM registration tokens are deprecated** in favour of Firebase Installation IDs.
   [Source](https://firebase.google.com/docs/cloud-messaging/manage-tokens)

Partly verified: both candidate WebRTC libraries have 16 KB ELF alignment on 64-bit ABIs (binaries
inspected). Google Play requires 16 KB support for apps targeting Android 15+. Runtime is untested.

## 8. Risks

| Risk | Mitigation |
|---|---|
| Claude and Antigravity scaffold different apps in one folder | Agree the stack first. One agent scaffolds, once |
| No Git, so no way to undo either agent's changes | Initialise Git before any code |
| Folder is under OneDrive (its process was not running at inspection). Sync can lock build files | Move outside OneDrive, or exclude it from sync |
| Emulators cannot fully prove calls, Doze or lock-screen behaviour | Test on two physical phones on different networks |

## 9. Later change

After this inspection the owner chose Supabase for the backend and Firebase for notifications only.
Constraints 1, 2, 6 and 7 above no longer apply. Also found on this machine: Supabase CLI 2.117.0 (3.4.0 is
current), Docker installed but not running, Deno installed. The Supabase MCP server is installed but not
signed in. A Git repository was created on 2026-12-01 at the owner's request.

## 10. Decisions

Made by the owner on 2026-12-01: Kotlin with Jetpack Compose; one-to-one now, groups-ready data model,
no Updates. Open decisions are listed in `ARCHITECTURE.md` section 9.
