# Relay on a weak network: design

Date: 2026-12-15. Status: approved in conversation; written up for the plan.

## Why

The owner's words: "When I open app in low network it doesn't load the chats and sends messages late." They want the app faster "not in the frontend wise but the backend wise", which means how it talks to the server, not how it looks.

Success looks like this:
- On a slow or patchy connection, new chats and messages appear as soon as anything gets through.
- Typed messages leave as soon as the network allows.
- Friends and blocked lists show instantly from the phone.

## What we found (2026-12-15)

The server is not the bottleneck. It is in Mumbai, and most calls take 3 to 50 ms inside the database. The app is:

- **Loading.** New chats and messages arrive through one refresh pass, a long chain of calls:
  - It fetches stories first, then the chat list.
  - For each new chat it fetches messages one after another, and only then writes the list.
  - Each call times out after 10 s. If any one call fails, the whole pass counts as failed and starts again from the top.
  - On a weak network it may never finish (`SyncEngine.refreshLocked`).
- **Wasted traffic.** Opening Home calls `get_friends` about 5 times. It also calls `get_blocked` once per screen that watches it, and `backup_info` on every resume. `touch_last_seen` runs from two timers at once in the foreground. `get_live_call` and `get_calls` run on every return to the foreground. When a call fails on the network, a profile lookup tries up to 4 versions in a row (v4→v1).
- **Sending:**
  - One message is sent at a time across all chats, so a message waiting to retry blocks every other chat.
  - Each successful send triggers a full refresh pass.
  - Sending shares the E2E lock with decrypting incoming batches.
  - Nothing listens for the network coming back.
  - An "unknown" error such as a timeout turns into FAILED after 3 tries.
  - GIF and location messages are not queued: on failure their row is deleted.
- **No connectivity listener** exists anywhere.

## Goals

1. **Friends and blocked lists are kept on the phone** and shown instantly. They are refreshed only when something changes, or once per app start.
2. **The chat list comes first.**
   - Fetch the inbox and write it at once. Stories and per-chat messages follow.
   - Save each chat's messages as they arrive.
   - One failing chat no longer restarts the rest.
3. **Sending is fast and steady:**
   - A stuck message in one chat does not hold up other chats.
   - A send does not trigger a full refresh.
   - A send does not wait long behind incoming decryption.
4. **When the network returns, the app sends and syncs at once.** Network failures keep retrying, also after the app is closed (the clock icon, never "failed" for network reasons).
5. **Less background traffic:**
   - One "online" heartbeat.
   - `backup_info` at most once a day, plus after backup actions.
   - Live-call checks only when they can matter.
   - No profile fallback chain on network errors.

## Non-goals

- No visible UI changes. The owner said no to a "Connecting…" line.
- No server or database changes in this work. Calming the pg_cron timers and adding the missing indexes is a separate, later step, and it needs the owner's go-ahead for live changes.
- No change to encryption, the message format or the RPCs' signatures.

## Anti-goals (a failure even if it "works")

- Any message lost, duplicated, sent out of order within a chat, or sent unencrypted where it was encrypted before.
- Signal session state corrupted by interleaving sends and decrypts.
- A blocked person's messages or calls getting through because the blocked list was stale.
- Battery drain from a busy retry loop while offline.

## Approaches considered

- **A. Fix the existing SyncEngine and send loop in place (picked).** The design already has the right bones: a Room cache for chats and messages, a persisted outbox in `messages.state`, and per-chat `syncedChange`. Most of the slowness comes from ordering, all-or-nothing retries and duplicate calls. This is the smallest change with the biggest effect.
- **B. Move sending to a WorkManager-only outbox.** It survives process death by design, but it is slower to react in the foreground and adds scheduling delay to every message. Rejected as the main path; WorkManager is used only as the background backstop (goal 4).
- **C. A new sync protocol: one combined "home bundle" RPC and a server-side delta feed.** It needs server changes, which are out of scope now. It may come later.

## The design

### 1. Friends and blocked on the phone
- **Friends** are saved per account in the same SharedPreferences store as the blocked list (`ProfileCache`, a new key `f:<me>`). `observe()` emits the saved list at once and no longer emits `null` when a saved list exists.
- **When friends refresh:**
  - once per app process start;
  - on a "friends" realtime hint;
  - after my own add, answer, cancel or remove;
  - on realtime resubscribe, but only if the last refresh is more than 30 s old.
- Only one refresh runs at a time; calls made in the meantime share it. A new collector never triggers a call by itself.
- **When blocked refreshes:** once per process start, and after my own block or unblock. A new collector reads the cache only. The list only changes through my own actions, and the start-up refresh covers changes made from another device.
- **Blocking stays enforced by the server.** The phone list is for display and the composer state. If the server refuses an action because of a block, that wins.

### 2. Refresh pass: list first, progress kept
- **New order:** pending reads (`flushReads`), then `get_inbox_v2`, then write the list (`replaceInbox`), then hot chats, then stories, then catch-up per chat, then the E2E pending and asked checks. Key checks (`checkKeys`) run in the background and never block the list.
- **New chats** are written to the list straight away. Their messages and previews are fetched afterwards. For a moment a brand-new encrypted chat may show its usual "new message" preview, until its messages arrive in the same pass. That is my call; it beats an empty list.
- **Each chat's catch-up stands alone.** Its progress (`syncedChange`) is saved as each page lands. If one chat fails, it is retried with backoff on its own, and the rest of the pass carries on. The pass counts as failed only if the inbox call itself failed.
- **Stories:** fetched at most once every 60 s, unless a story hint arrives.

### 3. Sending
- **Per-chat lanes.** The next message to send is the oldest SENDING one in a chat that is not waiting out a backoff. Order within a chat stays strict. A chat in backoff is skipped until its retry time, and other chats keep going.
- **After a successful send**, the answer is stored and the next message goes straight away. One refresh pass runs once the queue is empty, never one per message.
- **The E2E lock is shared, but briefly.** Incoming decryption (`openWaiting`, `openIncoming`, `answerRequests`) today holds the lock *while waiting on the network* (fetching envelopes, asking again, acks, sending again). Those network calls move outside the lock, so the lock covers only reading and writing Signal session state. Session state is still never touched by two operations at once. Sending keeps its lock as it is.
- **Error kinds.**
  - Network, timeout, offline, not signed in and rate-limited errors are "waiting": the message keeps retrying with backoff (1 s doubling, 6 s max, as today; a code comment records that longer waits felt like the app had stopped) and never turns FAILED on its own. Gateway errors (HTTP 408, 502, 503, 504 and 520 to 530) count as network errors.
  - Real refusals stay FAILED as today, for example blocked, not a member, or bad input.
  - Unknown errors keep the 3 tries, but a timeout is no longer "unknown".
- **GIF and location messages** are queued like text: the row stays SENDING and retries. They are no longer deleted on failure.
- **Link previews.** The composer waits for a pending preview (up to 2.5 s) only while a network is connected. Offline, it sends right away without the preview.

### 4. The network coming back
- A `ConnectivityManager.NetworkCallback` is registered once (`NetworkWatch`). When it fires `onAvailable`, it wakes the send lanes, skipping their backoff, and nudges a refresh pass. While there is no network, the lanes sleep instead of spinning.
- **Background backstop.** When a message is queued, or a send fails for a network reason, a unique WorkManager job is enqueued: `send-pending`, with `NetworkType.CONNECTED` and `KEEP`. The job runs the send lanes until no SENDING rows are left, or about 9 minutes pass, and then re-enqueues itself if rows remain. This covers sending after the app is swiped away. The job never sends on its own. It starts the same in-process send lanes and waits until they are empty, so at most one sender exists per process and nothing is sent twice. Each row stays keyed by its client message id, as today. Media uploads keep their current foreground service and are not part of this job.

### 5. Less background traffic
- **`touch_last_seen`:** while the app is in the foreground, only the foreground loop runs. The worker skips its call when the app is visible. Background behaviour stays as it is.
- **`backup_info`:** on sign-in, then at most once every 24 h on resume, plus after any backup or restore action.
- **`get_live_call` and `get_calls`:** at start, on call hints, and on realtime resubscribe. The foreground-return call is dropped if one ran in the last 30 s.
- **Profile lookup:** fall back from v4 to v3, v2 and v1 only when the error says the function does not exist, never on network errors.

## Constraints

- Release-signed builds only on the owner's phone (W4EYYDCEEM5XY54H), installed with `install -r`.
- Test sends go only to the Nishant, Test Account or Relay chats. No test calls without asking.
- Every release goes to GitHub with the APK after a secret scan. The next version is 2.8.0 (versionCode 88).
- Commit locally after each batch; push only as part of the release.
- The relay-ai APP_GUIDE needs no change (no visible feature changes).

## Testing

- **Unit tests:**
  - friends and blocked caching and refresh coalescing;
  - send-lane choice (per-chat order, skipping chats in backoff);
  - error classification (timeout counts as waiting, a refusal as FAILED);
  - refresh pass isolation (one chat failing does not fail the pass).
- **Device check:**
  - Use the emulator with network throttling (`network speed gsm` / `network delay gprs`) and airplane-mode toggles. Restarting an emulator needs the owner's okay, because the system is short on memory.
  - Then the owner's phone: send to the Nishant chat with mobile data off and on again, and confirm it leaves on reconnect, and after the app is swiped away.

## Left to the builder

- Exact class and file names for `NetworkWatch` and the send worker.
- How "waiting until" backoff times are held per chat (in memory is fine; a restart just retries at once).
