# Relay on a Weak Network Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** On a slow or patchy connection, chats appear and messages leave as soon as anything gets through, and friends and blocked lists show instantly from the phone.

**Architecture:** Fix the existing `SyncEngine` and repositories in place:
- write the inbox first, and isolate per-chat failures;
- send in per-chat lanes;
- keep network calls out of the E2E lock;
- add a connectivity listener and a WorkManager backstop;
- cache the friends list;
- trim duplicate calls.

The pure decision logic (lane choice, error outcome, retry timing, refresh gating) lives in small classes with unit tests. The wiring is checked on a device.

**Tech Stack:** Kotlin, coroutines/Flow, Room, Hilt, WorkManager, supabase-kt 3.9 with OkHttp, JUnit4 + kotlinx-coroutines-test.

**Spec:** `docs/superpowers/specs/2026-12-15-weak-network-design.md`

## Global Constraints

- No visible UI changes. There is no "Connecting…" line.
- No server, database or RPC-signature changes; no live Supabase changes.
- No message may be lost, duplicated, reordered within a chat, or sent unencrypted where it was encrypted before.
- Sending backoff stays at 1 s doubling to a 6 s maximum (`SEND_RETRY_MAX_MS = 6_000`).
- Network errors never turn a message FAILED. Gateway HTTP statuses 408, 502, 503, 504 and 520–530 count as network errors.
- Friends refresh on: process start, a "friends" broadcast, my own add/answer/cancel/remove, and a realtime resubscribe only if the last refresh is more than 30 s old.
- Blocked refreshes on process start and after my own block or unblock.
- `backup_info` runs at most once every 24 h on resume, plus after backup actions and on a fresh sign-in.
- The foreground-return live-call check is skipped if one ran in the last 30 s.
- Stories are fetched at most once every 60 s, unless a story hint arrives.
- Release-signed builds only on the owner's phone W4EYYDCEEM5XY54H, installed with `install -r`; never uninstall.
- Test sends only to the Nishant, Test Account or Relay chats. No test calls.
- Commit locally after each task; push only in the release task. Never stage the deleted `tools/` folder.
- Commit trailer:
  ```
  Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>
  Claude-Session: https://claude.ai/code/session_014d9p2K7mRpFEwTKcy8V8wR
  ```

## Review Focus

1. **Two messages typed in one chat while offline, then the network returns.** Both must arrive in the order typed, each exactly once. Pinned in Task 5 (`SendLanesTest.keepsOrderWithinAChat`), and on the device in Task 10.
2. **A GIF sent with no network.** It must stay in the chat with the clock icon and go out on reconnect, not vanish. Pinned in Task 6, device step.
3. **The app is swiped away with a message still waiting.** It must leave once the network is back. Pinned in Task 8, device step.
4. **One chat whose catch-up keeps failing.** It must not stop other chats from updating or delay new messages. Pinned in Task 4 (`ChatRetryTest.othersStayDue`).
5. **Signing in to a second account on the same phone.** It must never show the first account's cached friends. Pinned in Task 2 (`FriendsCacheTest.keyedPerAccount`).

---

### Task 1: Network errors are "waiting", never "failed"

**Files:**
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/Errors.kt`
- Test: `core/data/src/test/kotlin/com/talkora/core/data/ErrorKindsTest.kt` (new)

**Interfaces:**
- Produces: `internal fun gatewayStatus(code: Int): Boolean`. A `RestException` with a gateway status maps to `AppError.Offline` in `toAppError()`.

- [ ] **Step 1: Write the failing tests**

```kotlin
class ErrorKindsTest {
    @Test fun gatewayStatusesCountAsNetwork() {
        listOf(408, 502, 503, 504, 520, 524, 530).forEach { assertTrue("$it", gatewayStatus(it)) }
        listOf(400, 401, 404, 409, 500, 501, 531).forEach { assertFalse("$it", gatewayStatus(it)) }
    }
    @Test fun timeoutsAreOffline() {
        assertEquals(AppError.Offline, java.net.SocketTimeoutException("t").toAppError())
        assertEquals(AppError.Offline, io.ktor.client.plugins.HttpRequestTimeoutException("u", 10_000).toAppError())
    }
}
```

- [ ] **Step 2: Run the tests to check they fail.** Run `./gradlew :core:data:testDebugUnitTest --tests "*ErrorKindsTest*"`. Expected: FAIL to compile (`gatewayStatus` unresolved).
- [ ] **Step 3: Implement it.** Add `gatewayStatus(code)`: true for 408, 502, 503 and 504, and for 520..530. In the `is RestException` branch of `toAppError`, return `AppError.Offline` first when `gatewayStatus(statusCode)`. If `HttpRequestTimeoutException` is not already an `IOException` on this Ktor version, add an explicit branch for it mapping to `Offline`.
- [ ] **Step 4: Run the tests to check they pass.** Run the same command. Expected: PASS.
- [ ] **Step 5: Commit** with the message "Network: gateway errors and timeouts count as offline".

### Task 2: Friends list kept on the phone, refreshed only on change

**Files:**
- Create: `core/data/src/main/kotlin/com/talkora/core/data/RefreshGate.kt`
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/ProfileCache.kt` (interface plus `AndroidProfileCache`: friends key `f:<viewer>`)
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/SupabaseFriendRepository.kt`
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/SyncEngine.kt` (change `friendHints` to emit `Boolean`)
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/DataModule.kt:217` (pass the cache)
- Test: `core/data/src/test/kotlin/com/talkora/core/data/RefreshGateTest.kt` and `FriendsCacheTest.kt` (new)

**Interfaces:**
- Produces:
  - `internal class RefreshGate(private val minGapMs: Long, private val clock: () -> Long = System::currentTimeMillis)` with `suspend fun run(force: Boolean, block: suspend () -> Unit)` and `val everRan: Boolean`.
    - Concurrent callers share one in-flight run.
    - A non-forced call is skipped if the last successful run is younger than `minGapMs`.
    - A failed run does not count as a success.
  - `ProfileCache.getFriendRows(viewerId: String): String?` and `putFriendRows(viewerId: String, json: String)`. These store the raw `get_friends` JSON.
  - `SyncEngine.friendHints: MutableSharedFlow<Boolean>`: `true` for a "friends" broadcast, `false` for a resubscribe.
  - `internal fun decodeFriendRows(json: String): List<Friend>`.

- [ ] **Step 1: Write the failing tests**

```kotlin
class RefreshGateTest {
    @Test fun concurrentCallersShareOneRun() = runTest {
        var runs = 0; val gate = RefreshGate(30_000) { 0L }
        coroutineScope { repeat(5) { launch { gate.run(force = false) { runs++; delay(100) } } } }
        assertEquals(1, runs)
    }
    @Test fun nonForcedSkipsWithinGap() = runTest {
        var now = 0L; var runs = 0; val gate = RefreshGate(30_000) { now }
        gate.run(false) { runs++ }; now = 29_999; gate.run(false) { runs++ }
        assertEquals(1, runs); now = 30_001; gate.run(false) { runs++ }; assertEquals(2, runs)
    }
    @Test fun forcedAlwaysRuns() = runTest {
        var runs = 0; val gate = RefreshGate(30_000) { 0L }
        gate.run(false) { runs++ }; gate.run(true) { runs++ }; assertEquals(2, runs)
    }
    @Test fun failureDoesNotCount() = runTest {
        var runs = 0; val gate = RefreshGate(30_000) { 0L }
        runCatching { gate.run(false) { runs++; error("x") } }; gate.run(false) { runs++ }
        assertEquals(2, runs); assertTrue(gate.everRan)
    }
}
class FriendsCacheTest {
    @Test fun decodesStoredRows() { /* JSON of one accepted friend row as get_friends returns it → one Friend with the same user id, username and state */ }
    @Test fun keyedPerAccount() { /* in-memory ProfileCache fake: putFriendRows("a", j); assertNull(getFriendRows("b")) */ }
}
```

  `FriendsCacheTest` uses a small in-memory `ProfileCache` fake in the test file. If the existing `ProfileCacheTest` already has one, reuse it.

- [ ] **Step 2: Run the tests to check they fail.** Run `./gradlew :core:data:testDebugUnitTest --tests "*RefreshGateTest*" --tests "*FriendsCacheTest*"`. Expected: FAIL to compile.
- [ ] **Step 3: Implement `RefreshGate`** with a `Mutex`, a shared `Deferred` for the in-flight run, and `lastSuccess: Long`.
- [ ] **Step 4: Rewire `SupabaseFriendRepository`.** It takes `cache: ProfileCache?`, and `hints` becomes `SharedFlow<Boolean>`. It uses one `RefreshGate(minGapMs = 30_000)`.
  - `observe()` seeds `lists[me]` from `cache.getFriendRows(me)` (decoded) when empty. It calls `gate.run(false)` only if `!gate.everRan`, so a new collector never triggers a call by itself.
  - Hints: `true` calls `refresh()`; `false` calls `gate.run(false) { load() }`.
  - `refresh()` is `gate.run(true) { load() }`. `load()` calls `get_friends`, stores the decoded list and `putFriendRows(me, result.data)`.
  - add/answer/cancel/remove call `refresh()` as today.
  - In `SyncEngine`: the "friends" broadcast emits `true`, and the SUBSCRIBED status emits `false`. Update any other `friendHints` collectors to compile.
- [ ] **Step 5: Run the tests to check they pass.** Run the Step 2 command, then `./gradlew :app:assembleDebug`. Expected: PASS, BUILD SUCCESSFUL.
- [ ] **Step 6: Commit** with the message "Friends list kept on the phone; refreshed only when it changes".

### Task 3: Blocked list and profiles stop calling on every screen

**Files:**
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/SupabaseProfileRepository.kt`
- Test: `core/data/src/test/kotlin/com/talkora/core/data/ProfileFallbackTest.kt` (new)

**Interfaces:**
- Consumes: `RefreshGate` (Task 2); the existing `missingFunction(e, function)` from `ChatRemote.kt:205`.
- Produces: `internal suspend fun <T> withFallback(steps: List<Pair<String, suspend () -> T>>): T`.
  - It tries each step in order.
  - It moves to the next only when `missingFunction(error, stepName)` is true.
  - Any other error is rethrown at once.

- [ ] **Step 1: Write the failing tests**

```kotlin
class ProfileFallbackTest {
    @Test fun networkErrorStopsAtFirstStep() = runTest {
        var calls = 0
        val r = runCatching { withFallback(listOf("get_profile_v4" to { calls++; throw java.io.IOException("down") }, "get_profile_v3" to { calls++; 1 })) }
        assertTrue(r.isFailure); assertEquals(1, calls)
    }
    @Test fun missingFunctionFallsBack() = runTest {
        val r = withFallback(listOf("get_profile_v4" to { throw RuntimeException("PGRST202 Could not find the function public.get_profile_v4") }, "get_profile_v3" to { 3 }))
        assertEquals(3, r)
    }
}
```

- [ ] **Step 2: Run the tests to check they fail.** Run `./gradlew :core:data:testDebugUnitTest --tests "*ProfileFallbackTest*"`. Expected: FAIL to compile.
- [ ] **Step 3: Implement `withFallback`** and use it in `load(me, id)` for v4 → v3 → v2 → v1.
- [ ] **Step 4: Change `observeBlocked()`.** It emits the cache and starts `loadBlocked()` only through a per-repository `RefreshGate(Long.MAX_VALUE)` with `force = false`, so it runs once per process. `block` and `unblock` keep calling `loadBlocked()` directly.
- [ ] **Step 5: Run the tests to check they pass.** Run the Step 2 command and `./gradlew :app:assembleDebug`. Expected: PASS, BUILD SUCCESSFUL.
- [ ] **Step 6: Commit** with the message "Blocked list once per start; profile fallback only when a function is missing".

### Task 4: Refresh pass shows the list first and isolates failing chats

**Files:**
- Create: `core/data/src/main/kotlin/com/talkora/core/data/ChatRetry.kt`
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/SyncEngine.kt` (`refreshLocked`, `keepUp`)
- Test: `core/data/src/test/kotlin/com/talkora/core/data/ChatRetryTest.kt` (new)

**Interfaces:**
- Produces: `internal class ChatRetry(private val clock: () -> Long)` with:
  - `fun failed(id: String)`: backoff of 2 s doubling, max 60 s, per chat;
  - `fun succeeded(id: String)`;
  - `fun due(id: String): Boolean`;
  - `fun nextDueAt(): Long?`.

- [ ] **Step 1: Write the failing tests**

```kotlin
class ChatRetryTest {
    @Test fun backsOffPerChat() { var now = 0L; val r = ChatRetry { now }
        r.failed("a"); assertFalse(r.due("a")); now = 2_000; assertTrue(r.due("a"))
        r.failed("a"); now = 5_999; assertFalse(r.due("a")); now = 6_000; assertTrue(r.due("a")) }
    @Test fun capsAtSixtySeconds() { var now = 0L; val r = ChatRetry { now }
        repeat(10) { r.failed("a") }; assertEquals(60_000L, r.nextDueAt()) }
    @Test fun othersStayDue() { val r = ChatRetry { 0L }; r.failed("a"); assertTrue(r.due("b")) }
    @Test fun successClears() { val r = ChatRetry { 0L }; r.failed("a"); r.succeeded("a"); assertTrue(r.due("a")); assertNull(r.nextDueAt()) }
}
```

- [ ] **Step 2: Run the tests to check they fail.** Run `./gradlew :core:data:testDebugUnitTest --tests "*ChatRetryTest*"`. Expected: FAIL to compile.
- [ ] **Step 3: Implement `ChatRetry`.**
- [ ] **Step 4: Rewrite `refreshLocked(me)`** in this order:
  1. `flushReads()`.
  2. `checkKeys(me)`, inline only when `e2e.device() == null`.
  3. Hot chats.
  4. `remote.inbox()`, then `dao.replaceInbox(inbox + existing story rows)` at once.
  5. `learnPeople`.
  6. Stories, if 60 s have passed since the last fetch, or a hot chat id from this pass is a story conversation, or no story rows exist yet: `replaceInbox(inbox + fresh stories)`. On failure, the existing story rows stay.
  7. For every row where `syncedChange < changeCounter` and `retry.due(id)`: `catchUp(row)` (the existing branch for `syncedChange == 0` fetches the first page), then `retry.succeeded`; on failure, `retry.failed`.
  8. `confirmDelivery`, `openWaiting`, `answerRequests` and `listOpened`, as today.
  9. Finally `checkKeys(me)` for the hourly top-up.

  Remove the pre-listing `page` fetch for new chats and the `ChatsBehind` throw. If `retry.nextDueAt()` is set, launch one delayed `nudge()` for it, replacing any earlier pending one. Only an inbox failure throws.
- [ ] **Step 5: Make the `keepUp` failure backoff wait interruptible.** It becomes `withTimeoutOrNull(wait) { networkBack.first() }`. `networkBack: Flow<Unit>` is a new constructor parameter defaulting to `emptyFlow()`; Task 7 supplies the real one.
- [ ] **Step 6: Run the tests and build.** Run `./gradlew :core:data:testDebugUnitTest :app:assembleDebug`. Expected: all PASS, BUILD SUCCESSFUL.
- [ ] **Step 7: Commit** with the message "Sync: chat list first, each chat catches up on its own".

### Task 5: Per-chat send lanes

**Files:**
- Create: `core/data/src/main/kotlin/com/talkora/core/data/SendLanes.kt`
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/LocalDatabase.kt` (new query; no schema change)
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/SyncEngine.kt` (`send` loop for texts)
- Test: `core/data/src/test/kotlin/com/talkora/core/data/SendLanesTest.kt` (new)

**Interfaces:**
- Produces:
  - DAO: `@Query("SELECT * FROM messages WHERE state = 1 AND type IN ('text','gif','location') ORDER BY sentAt, id") fun observeOutgoing(): Flow<List<MessageRow>>`.
  - `internal enum class SendOutcome { RETRY, FAIL }` and `internal fun outcomeOf(error: AppError, unknownTries: Int): SendOutcome`:
    - `Offline`, `NotSignedIn` and `RateLimited` give RETRY;
    - `Unknown` gives RETRY while `unknownTries < 3`, else FAIL;
    - anything else gives FAIL.
  - `internal class SendLanes(private val clock: () -> Long)` with:
    - `fun next(rows: List<MessageRow>): MessageRow?`: the head (oldest) of each chat, skipping chats resting; the oldest eligible head across chats;
    - `fun rest(chat: String)`: backoff of 1 s doubling to 6 s, per chat;
    - `fun clear(chat: String)`;
    - `fun wakeAll()`;
    - `fun nextWakeAt(): Long?`.

- [ ] **Step 1: Write the failing tests**

```kotlin
class SendLanesTest {
    private fun row(id: String, chat: String, at: Long) = MessageRow(id = id, conversationId = chat, seq = null, changeSeq = 0, senderId = "me",
        type = "text", text = id, replyToId = null, replySenderId = null, replyType = null, replyText = null, forwarded = false,
        reactions = "{}", sentAt = at, edited = false, unsent = false, hidden = false, state = MessageRow.SENDING)
    @Test fun keepsOrderWithinAChat() { val l = SendLanes { 0L }
        assertEquals("a1", l.next(listOf(row("a2","A",2), row("a1","A",1)))?.id) }
    @Test fun restingChatDoesNotBlockOthers() { val l = SendLanes { 0L }; l.rest("A")
        assertEquals("b1", l.next(listOf(row("a1","A",1), row("b1","B",5)))?.id) }
    @Test fun restingChatKeepsItsOrder() { val l = SendLanes { 0L }; l.rest("A")
        assertNull(l.next(listOf(row("a1","A",1), row("a2","A",2)))) }
    @Test fun backoffCapsAtSix() { var now = 0L; val l = SendLanes { now }
        repeat(6) { l.rest("A") }; assertEquals(6_000L, l.nextWakeAt()) }
    @Test fun wakeAllClearsRests() { val l = SendLanes { 0L }; l.rest("A"); l.wakeAll()
        assertEquals("a1", l.next(listOf(row("a1","A",1)))?.id) }
    @Test fun outcomes() {
        assertEquals(SendOutcome.RETRY, outcomeOf(AppError.Offline, 99))
        assertEquals(SendOutcome.RETRY, outcomeOf(AppError.Unknown, 2))
        assertEquals(SendOutcome.FAIL, outcomeOf(AppError.Unknown, 3))
        assertEquals(SendOutcome.FAIL, outcomeOf(AppError.Blocked, 0))
    }
}
```

  Match `MessageRow`'s real constructor; copy `waiting()` in `SupabaseChatRepositories.kt:809`.

- [ ] **Step 2: Run the tests to check they fail.** Run `./gradlew :core:data:testDebugUnitTest --tests "*SendLanesTest*"`. Expected: FAIL to compile.
- [ ] **Step 3: Implement `SendLanes`, `SendOutcome` and `outcomeOf`.**
- [ ] **Step 4: Replace the text `send(...)` loop in `SyncEngine`.** The loop:
  - Collects `dao.observeOutgoing()`.
  - Picks `lanes.next(rows)`.
  - With no pick, waits for whichever comes first: the row list changing, `nextWakeAt`, or `networkBack`. On `networkBack`, it calls `wakeAll()`.
  - Delivers through the existing `sendText` path, wrapped in `attempt`.
  - On success: `dao.storeAnswer`, then `lanes.clear(chat)`. When the outgoing list becomes empty, it calls `nudge()` once, instead of nudging after every message.
  - On RETRY: `lanes.rest(chat)`.
  - On FAIL: `moveState(SENDING → FAILED)`.
  - It keeps the unknown-try count per row id.

  The media lane (`observeNextMedia`) is unchanged. `observeNextText` is no longer used by the engine; delete it if nothing else uses it.
- [ ] **Step 5: Run the tests and build.** Run `./gradlew :core:data:testDebugUnitTest :app:assembleDebug`. Expected: PASS, BUILD SUCCESSFUL.
- [ ] **Step 6: Commit** with the message "Sending: one lane per chat; a stuck chat no longer holds up others".

### Task 6: GIFs and places are queued like text

**Files:**
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/SupabaseChatRepositories.kt` (`postGif`, the non-live `postLocation`, `sendEncrypted`)
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/SyncEngine.kt` (lane delivery by type)

**Interfaces:**
- Consumes: `observeOutgoing()` and the lanes (Task 5).
- Produces: `SyncEngine.deliver(row: MessageRow, me: String): MessageRow`.
  - `"text"` goes to the existing `sendText`.
  - `"gif"` and `"location"`:
    - If `e2e.willEncrypt(chat)`, it calls `e2e.send(row, content, null)` with `content = {v:1, t:type, media:<row.media as JSON>}`. A null result throws `ServerCodeException("encrypted_only")` for groups, else `IOException("e2e_send_failed")`. The answer becomes `card.toRow().copy(type, media = row.media, encrypted = true)`.
    - Otherwise, a group throws `encrypted_only`. Anything else goes to `remote.sendGif(row.id, chat, media, row.replyToId, row.forwarded)` or `remote.sendLocation(row.id, chat, media, row.replyToId)`.

- [ ] **Step 1: Change `postGif` and `postLocation` with `live == null`.** After validation they insert `waiting(messageId, id, me, type, null, reply, forwarded).copy(media = what.toString())` and return `Success(MessageId(messageId))`, with no network. The live-location path keeps its inline send and `sendEncrypted`.
- [ ] **Step 2: Implement `deliver` and use it in the lane** from Task 5.
- [ ] **Step 3: Build.** Run `./gradlew :core:data:testDebugUnitTest :app:assembleDebug`. Expected: PASS, BUILD SUCCESSFUL.
- [ ] **Step 4: Device check (Review Focus 2).** On the release build on the emulator:
  - Turn airplane mode on and send a GIF in the Test Account to Nishant chat. Expected: it stays with the clock icon.
  - Turn airplane mode off. Expected: it is delivered once.
- [ ] **Step 5: Commit** with the message "GIFs and places wait and retry instead of disappearing".

### Task 7: The network coming back wakes sending and sync

**Files:**
- Create: `core/data/src/main/kotlin/com/talkora/core/data/NetworkWatch.kt`
- Modify: `core/contracts/src/main/kotlin/com/talkora/core/contracts/App.kt` (`AppWindow.online`)
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/DataModule.kt` (create it once and pass `networkBack` to `SyncEngine`)
- Modify: `ui/src/main/kotlin/com/talkora/ui/conversation/ConversationViewModel.kt:~690` (wait for the preview only when online)

**Interfaces:**
- Produces:
  - `internal class NetworkWatch(context: Context)` with `val back: SharedFlow<Unit>`. It emits when `ConnectivityManager.registerDefaultNetworkCallback` reports `onAvailable` after a loss, or at first availability. It also keeps `AppWindow.online` updated.
  - `AppWindow.online: MutableStateFlow<Boolean>`, initially `true`.

- [ ] **Step 1: Implement `NetworkWatch`.** Wire `back` into `SyncEngine(networkBack = watch.back)`. In `ConversationViewModel`, skip the 2.5 s preview wait when `!AppWindow.online.value`.
- [ ] **Step 2: Build.** Run `./gradlew :app:assembleDebug`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 3: Device check (Review Focus 1).** On the emulator:
  - With airplane mode on, type "one" and then "two" in the Nishant chat. Also type "x" in the Relay chat.
  - Turn airplane mode off.
  - Expected: all three leave within about 2 s of the network returning; "one" arrives before "two"; there are no duplicates. Check on the owner's phone or in the Test Account.
- [ ] **Step 4: Commit** with the message "Sending and sync wake the moment the network returns".

### Task 8: Background backstop for waiting messages

**Files:**
- Create: `core/data/src/main/kotlin/com/talkora/core/data/SendPendingWorker.kt`
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/PresenceHeartbeat.kt` (add the method to `HeartbeatEntry`, or add a sibling entry point)
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/SyncEngine.kt` (`PushSync` gains `drainOutbox`)
- Modify: `DataModule.kt` (pass a `wantBackgroundSend` lambda)

**Interfaces:**
- Produces:
  - `suspend fun drainOutbox(maxMs: Long): Boolean` on `PushSync`, implemented by `SyncEngine`. It waits for `ready` and then until `observeOutgoing()` is empty, or until `maxMs` passes. It returns true when empty.
  - `SendPendingWorker.enqueue(context)`: unique work `"send-pending"`, `ExistingWorkPolicy.KEEP`, `NetworkType.CONNECTED`, with linear backoff of 30 s.
  - `doWork()`: `drainOutbox(9 * 60_000)` returns `Result.success()` when empty, else `Result.retry()`.
  - `SyncEngine` constructor gains `wantBackgroundSend: () -> Unit = {}`, called when a lane takes a RETRY and when `observeOutgoing()` goes from empty to not empty.

- [ ] **Step 1: Implement and wire.**
- [ ] **Step 2: Build.** Run `./gradlew :core:data:testDebugUnitTest :app:assembleDebug`. Expected: PASS, BUILD SUCCESSFUL.
- [ ] **Step 3: Device check (Review Focus 3).** On the emulator:
  - Turn airplane mode on, send "bg" in the Nishant chat, then swipe the app away.
  - Turn airplane mode off and wait 1–2 minutes without opening the app.
  - Expected: "bg" arrives once.
- [ ] **Step 4: Commit** with the message "Waiting messages also leave after the app is closed".

### Task 9: Keep network calls out of the E2E lock

**Files:**
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/e2e/E2e.kt` (`openIncoming` :587, `openWaiting` :408, `answerRequests` :636)

**Interfaces:**
- Consumes: nothing new. The public signatures are unchanged.

- [ ] **Step 1: `openIncoming`.** Read `dao.local()` and fetch `remote.envelopes(...)` before `lock.withLock`. Inside the lock, only `storeFor`, `decrypt` and the local DAO writes run.
- [ ] **Step 2: `openWaiting`.**
  - Before the lock: `local`, `waitingToOpen`, `remote.pending`, `remote.envelopes`.
  - Inside the lock: the decrypt loops, `chats.opened`/`editedHere`/`quoteOpened`, and the session resets.
  - After the lock: the `askAgain` calls (collect the ids to ask inside the lock, ask outside, then `triedToOpen` for the accepted ones), `remote.ack(opened)` and `unanswerable`.
  - Keep the rate-limit pause logic exactly as it is.
- [ ] **Step 3: `answerRequests`.**
  - `remote.asked` runs before the lock.
  - Per target device, take the lock for `deleteSession` + `startSessions` + encrypting all of that device's messages.
  - Call `remote.sendAgain` for the encrypted results after releasing the lock.
- [ ] **Step 4: Run the tests and build.** Run `./gradlew :core:data:testDebugUnitTest :app:assembleDebug`. Expected: PASS (including `FileCryptAndE2eHelpersTest`), BUILD SUCCESSFUL.
- [ ] **Step 5: Device check.** In the Nishant chat, exchange 5 messages each way between the owner's phone and the Test Account. Expected: every message opens (none stuck on "Waiting for this message"), and the sends are not delayed.
- [ ] **Step 6: Commit** with the message "E2E: no network waits while holding the lock".

### Task 10: Trim background traffic

**Files:**
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/SyncEngine.kt` (`heartbeatIfSignedIn`, the foreground CALL hint)
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/backup/ChatBackupService.kt` (`refresh`) and its contracts interface (`core/contracts/.../Backup.kt`)
- Modify: the internal callers of backup refresh after a backup, restore or turn-on

**Interfaces:**
- Produces: `refresh(force: Boolean = false)` on the backup service interface.
  - Non-forced: it skips `remote.info()` when `info_at:<me>` in its prefs is less than 24 h old.
  - It stores `info_at:<me>` after a successful fetch.
  - A user with no stored time always fetches (fresh sign-in).

- [ ] **Step 1: `heartbeatIfSignedIn()`.** If `foreground.first()` is true, return `true` without calling `touchLastSeen`; the foreground loop already sends it. The worker keeps re-pulsing.
- [ ] **Step 2: Throttle the foreground-return `callHints.emit(CallHint.CALL)`.** Skip it when the last emission from this foreground source was less than 30 s ago. Realtime "call" broadcasts and the resubscribe emits stay unthrottled.
- [ ] **Step 3: Backup.** Add `force` with the 24 h rule. Pass `force = true` from backup/restore/turn-on flows. The `ChatApp.kt:719` resume call stays non-forced.
- [ ] **Step 4: Build and run the tests.** Run `./gradlew :core:data:testDebugUnitTest :ui:testDebugUnitTest :app:assembleDebug`. Expected: PASS, BUILD SUCCESSFUL.
- [ ] **Step 5: Measure.** On the emulator, open the app, wait 2 minutes in Chats, and count the RPCs. Run `pg_stat_statements` before and after; this is a read-only query. Expected: `get_friends` ≤ 1, `get_blocked` ≤ 1, `backup_info` ≤ 1, and `touch_last_seen` about 2 for the session.
- [ ] **Step 6: Commit** with the message "Less background traffic: one heartbeat, daily backup check, fewer call checks".

### Task 11: Weak-network test and release 2.8.0

**Files:**
- Modify: `app/build.gradle.kts` (`versionCode = 88`, `versionName = "2.8.0"`)

- [ ] **Step 1: Throttled check.** Ask the owner before restarting the emulator. Then set the emulator console to `network speed gsm` and `network delay gprs`. Cold-start the app.
  - Expected: the cached chats show at once.
  - Expected: a message sent from the owner's phone to the Test Account appears within one refresh pass.
  - Expected: a message typed on the emulator leaves without other chats waiting on it.
- [ ] **Step 2: Bump the version, then build release.** Run `./gradlew :app:assembleRelease`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 3: Owner's phone.** Install with `adb -s <owner phone> install -r <release apk>`, screenshotting before tapping. Send to the Nishant chat with mobile data off, then on. Expected: it leaves on reconnect, and once.
- [ ] **Step 4: Release.**
  - Scan the diff for secrets: KLIPY, TURN, the Supabase secret, FCM, passwords, the owner's email and the Sketchfab token.
  - Commit and push the branch, then create GitHub release `v2.8.0` with the APK attached.
- [ ] **Step 5: Report** to the owner using DONE / PARTIALLY DONE / NOT DONE / NEEDS EXTERNAL CONFIGURATION.
