# Channel Page Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Channels get a photo, a cover, a countdown and an announcement, shown as a page header above the posts, and
admins can edit all of it.

**Architecture:** One migration (v92) adds the page columns, new RPCs (none of the old ones change shape), storage
rules for `channels/<id>/` in the `avatars` and `covers` buckets, a minute job for countdowns, and the channel photo in
the inbox's `other_avatar_path`. The data layer adds `ChannelPage` and edit calls to `ChannelRepository`. The UI adds a
`ChannelHeader` slot to the conversation screen, an Edit page screen, and the photo and cover on the info screen.

**Tech Stack:** Postgres 17 + pgTAP (Supabase local, Docker), Kotlin/Compose, Hilt, supabase-kt, coil3.

**Spec:** docs/superpowers/specs/2026-12-18-channel-page-design.md

## Global Constraints

- No existing function signature, return shape or the `inbox_card` type changes. New things are new functions.
- Private functions with public `security invoker` wrappers, `set search_path = ''`, revoke from public/anon/authenticated,
  grant to authenticated only what the app calls.
- Only an active admin of the channel (`conversation_members.admin and left_seq is null`) changes its page; others get
  `not_admin`. Unknown or non-channel id: `not_found`.
- Name 1–50 characters (trimmed). About ≤ 300. Countdown title 1–60 characters, time in the future and at most 366 days
  ahead, else `invalid_input`.
- Photo paths: `channels/<channel id>/<uuid>.webp` in `avatars`; cover paths the same in `covers`. Anything else:
  `invalid_input`.
- Countdown message text, exactly: `⏳ <title> is starting now`, posted once, by `countdown_by`, only if that person is
  still an active admin; the countdown is marked done either way.
- Countdown display: more than a day `2d 04h`; more than an hour `4h 12m`; under an hour `12m 05s`; from the time
  until 24 hours after, `Happening now`; then hidden.
- Copy: header button `Edit page`; follower count `1 follower` / `N followers` (existing `followersText`).
- Commit by path only (`git add -- <paths>`), with the session's trailer. Never restore `tools/`.
- Live database changes only after the owner says yes.

## Review Focus

1. A follower (not admin) calling any set_* function or uploading to `channels/<id>/` → refused (`not_admin` / storage
   denied). Tested in Task 1.
2. Countdown admin removed or left before the time → no message, countdown still marked done, job doesn't retry
   forever. Tested in Task 1.
3. The countdown job runs twice in the same minute → only one message. Tested in Task 1.
4. A channel with no photo, cover, countdown or pin → header shows name, letter avatar and followers only; nothing
   crashes on nulls. Tested in Task 2 (parse) and Task 3 (text).
5. An old server without `get_channel_page` (app installed before v92 is live) → the app falls back to the existing
   `get_channel` info and shows no header extras. Tested in Task 2.

---

### Task 1: Server — v92 channel page

**Files:**
- Create: `supabase/migrations/20261218150000_relay_v92_channel_page.sql`
- Test: `supabase/tests/channel_page_test.sql`

**Interfaces:**
- Produces (public RPCs, all `authenticated`):
  - `get_channel_page(conversation_id uuid) returns jsonb` →
    `{id, title, about, photo, cover, followers, following, admin, countdown: {title, at, by_me} | null,
      announcement: {id, text, kind} | null}`; `countdown` is null when none or when `at < now() - 24h`;
    `announcement` is the pinned, not deleted message (`text` = its text, `kind` = its type).
  - `set_channel_title(conversation_id uuid, title text) returns void`
  - `set_channel_photo(conversation_id uuid, path text) returns void` (null removes)
  - `set_channel_cover(conversation_id uuid, path text) returns void` (null removes)
  - `set_channel_countdown(conversation_id uuid, title text, at timestamptz) returns void` (null title removes)
  - `search_channels_v2(words text) returns table (id uuid, title text, about text, followers int, following boolean, photo text)`
- Produces (private): `private.is_channel_admin(channel uuid, uid uuid) returns boolean`,
  `private.post_due_countdowns() returns integer` (messages posted), cron job `channel-countdowns` every minute.
- Inbox: `other_avatar_path` for a channel row is `conversations.photo_path`.

- [ ] **Step 1: Write the failing pgTAP test** `supabase/tests/channel_page_test.sql`, using the setup pattern of
  `relay_admin_sections_test.sql` (users via `tests.create_supabase_user`, a channel created with `apply_channel` +
  `relay_admin_decide_channel` by a Relay owner, a follower via `follow_channel`). Cases:
  - `get_channel_page` for admin: `admin = true`, `photo`, `cover`, `countdown`, `announcement` are null.
  - admin `set_channel_title(id, '  New name  ')` → title `New name`; `''` and 51 chars → `invalid_input`.
  - follower calling each of the four set_* functions → `not_admin`.
  - `set_channel_photo(id, 'channels/<id>/<uuid>.webp')` → page `photo` equals it, and the follower's `get_inbox_v2`
    row has `other_avatar_path` equal to it; `set_channel_photo(id, 'someone/x.webp')` → `invalid_input`;
    a path for another channel's id → `invalid_input`; `null` → photo null.
  - same three for `set_channel_cover`.
  - `set_channel_countdown(id, 'Book fair', now() + interval '2 days')` → page countdown title `Book fair`,
    `by_me` true for admin, false for follower; past time, 367 days ahead, `''`, 61 chars → `invalid_input`;
    `(id, null, null)` → countdown null.
  - pin a post as admin (`pin_message`) → page `announcement.id` is that message and `text` its text.
  - countdown at a past time set directly (update as postgres) → `post_due_countdowns()` returns 1, one new channel
    message with text `⏳ Book fair is starting now` from the admin; a second call returns 0 and no new message.
  - countdown whose `countdown_by` is no longer admin → `post_due_countdowns()` returns 0, no message,
    `countdown_posted_at` is set.
  - page countdown with `at = now() - interval '2 hours'` is shown; `now() - interval '25 hours'` → null.
  - storage: as follower, `insert into storage.objects (bucket_id, name, owner) values ('avatars', 'channels/<id>/a.webp', <follower>)`
    throws; as admin it succeeds; same for `covers`. A follower can select the admin-set photo object (can_read_avatar).
  - `search_channels_v2('<name part>')` returns the channel with its `photo`.
  - `cron.job` has a row named `channel-countdowns`.
- [ ] **Step 2: Run it, expect failures.** Start Docker Desktop and `supabase start` if needed.
  Run: `supabase test db supabase/tests/channel_page_test.sql`
  Expected: FAIL (functions do not exist).
- [ ] **Step 3: Write the migration.**
  - `alter table private.conversations add column photo_path text, add column cover_path text,
    add column countdown_title text check (countdown_title is null or char_length(countdown_title) between 1 and 60),
    add column countdown_at timestamptz, add column countdown_by uuid references auth.users (id) on delete set null,
    add column countdown_posted_at timestamptz;`
  - Path check helper `private.channel_file_ok(channel uuid, path text) returns boolean`:
    `path ~ ('^channels/' || channel || '/[0-9a-f-]{36}\.webp$')`.
  - Set functions: `uid := private.require_user()`, `not_found` unless `private.is_channel`, `not_admin` unless
    `private.is_channel_admin`, validate, update, then `perform private.hint(channel, 'conversation', private.next_change(channel))`
    so open apps refresh (use the same hint kind the title/about changes of groups use; check `rename_group`).
  - `get_channel_page`: `private.require_user()`; returns null for non-channels.
  - `post_due_countdowns`: `for update skip locked` over due rows (`countdown_at <= now() and countdown_posted_at is null`),
    insert the message following `private.relay_say`'s pattern (`next_change`, insert type `text`, update
    `last_message_at`, `hint`) with `sender_id = countdown_by`, then set `countdown_posted_at = now()`. The
    `channels_admin_only` trigger stays in force.
  - Inbox: patch the live `private.inbox_of(uuid, boolean, boolean)` with `pg_get_functiondef` + `regexp_replace`
    of `p.id, p.username, p.display_name, p.avatar_path,` →
    `p.id, p.username, p.display_name, case when c.type = 'channel' then c.photo_path else p.avatar_path end,`;
    raise if unchanged (as `pg_temp.gate` in v90).
  - Storage: `create or replace private.can_read_avatar(object_name text)` keeping its current body (copy from
    `20261201140435_accounts.sql`) `or exists (channel with photo_path = object_name)`; same for `private.can_read_cover`
    (current body from `20261211035000_relay_v62_security_and_bug_fixes.sql`) with `cover_path`. New insert policies
    `"channel admins add photo"` on `avatars` and `"channel admins add cover"` on `covers`:
    `name like 'channels/%' and private.channel_admin_path(name)`, where `private.channel_admin_path(name text)` casts
    `split_part(name, '/', 2)` to uuid inside an exception block (bad uuid → false) and checks `is_channel_admin`.
  - `select cron.schedule('channel-countdowns', '* * * * *', $$ select private.post_due_countdowns() $$);`
  - Public wrappers and grants per Global Constraints; `post_due_countdowns`, helpers: no grants.
- [ ] **Step 4: Run the new test.** Run: `supabase migration up` then `supabase test db supabase/tests/channel_page_test.sql`
  Expected: all pass.
- [ ] **Step 5: Full suite.** Run: `supabase test db > <workspace>/t1-all.log 2>&1; tail` Expected: only the 19
  baseline failures (accounts 4,7,61-64; e2e 33-35; people 41; r2_media 21; relay_platform 7,16-19; stories 6-8), and
  the exposure lists in accounts 4/7 differ from baseline only by the new public functions.
- [ ] **Step 6: Commit** `supabase/migrations/20261218150000_relay_v92_channel_page.sql supabase/tests/channel_page_test.sql`.

### Task 2: Data layer — ChannelPage and edits

**Files:**
- Modify: `core/contracts/src/main/kotlin/com/talkora/core/contracts/Channels.kt`
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/ChatRemote.kt`
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/SupabaseChannelRepository.kt`
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/DataModule.kt`
- Test: `core/data/src/test/kotlin/com/talkora/core/data/ChannelPageTest.kt`

**Interfaces:**
- Consumes: Task 1 RPCs.
- Produces (contracts):
  - `data class ChannelCountdown(val title: String, val at: Instant, val byMe: Boolean)`
  - `data class ChannelAnnouncement(val id: MessageId, val text: String?)`
  - `data class ChannelPage(val info: ChannelInfo, val photo: MediaRef?, val cover: MediaRef?, val countdown: ChannelCountdown?, val announcement: ChannelAnnouncement?)`
  - `ChannelInfo` gains `val photo: MediaRef? = null`.
  - `ChannelRepository` gains, each with a default `Failure(AppError.Unknown)` body except `page`:
    `suspend fun page(id: ConversationId): AppResult<ChannelPage?>`,
    `suspend fun rename(id: ConversationId, title: String): AppResult<Unit>`,
    `suspend fun setPhoto(id: ConversationId, source: Uri?): AppResult<Unit>`,
    `suspend fun setCover(id: ConversationId, source: Uri?): AppResult<Unit>`,
    `suspend fun setCountdown(id: ConversationId, title: String?, at: Instant?): AppResult<Unit>`,
    `suspend fun announce(id: ConversationId, text: String): AppResult<Unit>`;
    `const val COUNTDOWN_TITLE_MAX = 60`.
  - `internal fun parseChannelPage(o: JsonObject): ChannelPage` in SupabaseChannelRepository.kt
    (photo → `MediaRef("avatars/$p")`, cover → `MediaRef("covers/$p")`).
- `announce` = send a text message (existing `MessageRepository.send` path is not available here, so call
  `post_message` through `ChatRemote` the same way `sendQuick` does) then `pin_message`; if the pin fails the error is
  returned and the post stays.

- [ ] **Step 1: Failing tests** in `ChannelPageTest.kt`:
  - `parseChannelPage` of a full object gives photo `MediaRef("avatars/channels/c1/p.webp")`, cover
    `MediaRef("covers/channels/c1/c.webp")`, countdown `ChannelCountdown("Book fair", Instant.parse("2026-12-20T10:00:00Z"), true)`,
    announcement id `m1` and text `Doors open at 10`.
  - with photo, cover, countdown, announcement all null or absent → those are null, info title/followers kept.
  - `InboxCard(id = "c1", type = "channel", otherAvatarPath = "channels/c1/p.webp", …).toRow().avatarPath == "avatars/channels/c1/p.webp"`,
    and for a group row it stays null.
  - repository validation (fake `ChatRemote` not needed; check before any call): `rename(id, "  ")` and 51 chars →
    `Failure(InvalidInput)`; `setCountdown(id, "x", Instant.now().minusSeconds(60))` → `Failure(InvalidInput)`;
    `setCountdown(id, "x".repeat(61), future)` → `Failure(InvalidInput)`.
  - `page()` falls back to `info()` when the server lacks `get_channel_page` (use `missingFunction` as in
    `myChannels`): returns `ChannelPage(info, null, null, null, null)`.
- [ ] **Step 2: Run, expect failures.** `./gradlew :core:data:testDebugUnitTest --tests "*ChannelPageTest*" -q --max-workers=2`
- [ ] **Step 3: Implement.** ChatRemote: `channelPage(id)` (missingFunction → null so the repository falls back),
  `setChannelTitle`, `setChannelPhoto`, `setChannelCover`, `setChannelCountdown`, `searchChannels` calls
  `search_channels_v2` and falls back to `search_channels`; `ChannelCard` gains `photo: String? = null`.
  `toRow()`: `avatarPath = otherAvatarPath?.takeUnless { group }?.let { "avatars/$it" }`. Repository uploads like
  `SupabaseProfileRepository.setPhoto`/`setCoverPhoto` (`BitmapPhotoEncoder` for photo, `CoverPhotoEncoder` for cover,
  path `channels/<id>/<uuid>.webp`), then calls the RPC and `engine.refresh()`. DataModule passes `client`, both
  encoders and the message sender into `SupabaseChannelRepository`.
- [ ] **Step 4: Run the test, then** `./gradlew :core:data:testDebugUnitTest -q --max-workers=2`. Expected: PASS.
- [ ] **Step 5: Commit** the five files.

### Task 3: Countdown text

**Files:**
- Create: `ui/src/main/kotlin/com/talkora/ui/chats/ChannelPageText.kt`
- Test: `ui/src/test/kotlin/com/talkora/ui/chats/ChannelPageTextTest.kt`

**Interfaces:**
- Produces: `fun countdownText(at: Instant, now: Instant): String?`

- [ ] **Step 1: Failing test** with `at = 2026-12-20T10:00:00Z`:
  now = at − (2d 4h 12m 30s) → `2d 04h`; at − (4h 12m) → `4h 12m`; at − (12m 5s) → `12m 05s`; now = at → `Happening now`;
  at + 23h → `Happening now`; at + 24h + 1s → null.
- [ ] **Step 2:** `./gradlew :ui:testDebugUnitTest --tests "*ChannelPageTextTest*" -q --max-workers=2` → FAIL.
- [ ] **Step 3:** implement. **Step 4:** same command → PASS. **Step 5: Commit.**

### Task 4: Channel header, Edit page, info screen

**Files:**
- Create: `ui/src/main/kotlin/com/talkora/ui/chats/ChannelPage.kt` (`ChannelPageViewModel`, `ChannelHeader`, `EditChannelPageScreen`)
- Modify: `ui/src/main/kotlin/com/talkora/ui/chats/ChannelScreens.kt` (info screen shows cover + photo)
- Modify: `ui/src/main/kotlin/com/talkora/ui/conversation/ConversationScreen.kt`
- Modify: `ui/src/main/kotlin/com/talkora/ui/conversation/ConversationHeader.kt`
- Modify: `ui/src/main/kotlin/com/talkora/ui/ChatApp.kt`
- Test: `ui/src/test/kotlin/com/talkora/ui/chats/ChannelPageViewModelTest.kt`

**Interfaces:**
- Consumes: Task 2 contracts, Task 3 `countdownText`.
- Produces:
  - `@HiltViewModel class ChannelPageViewModel(channels: ChannelRepository)`: `page: ChannelPage?`, `busy`, `error`,
    `fun load(id)`, `fun rename(title)`, `fun setPhoto(uri?)`, `fun setCover(uri?)`, `fun setCountdown(title?, at?)`,
    `fun announce(text, done)`; each edit reloads the page.
  - `@Composable fun ChannelHeader(page: ChannelPage, expanded: Boolean, onToggle: () -> Unit, onOpenPage: () -> Unit, onEdit: (() -> Unit)?, onOpenAnnouncement: (MessageId) -> Unit)`;
    the countdown line re-composes every second while shown (`LaunchedEffect` ticker).
  - `ConversationScreen(…, channelHeader: (@Composable () -> Unit)? = null)`: when non-null it is drawn where
    `PinnedBar` is, and `PinnedBar` is not drawn (the header shows the announcement).
  - `ConversationHeader(…, onSwitch: (() -> Unit)? = null)`: when set, a ⌄ follows the title and tapping the title calls it.
  - `Routes.CHANNEL_EDIT = "channel_edit/{conversationId}"`, `Routes.channelEdit(id)`.
- Behaviour: header expanded when the chat opens; it collapses to one line (countdown and announcement) once the user
  scrolls the posts, and a tap expands it. Followers' header has no Edit button. In ChatApp's conversation route, when
  `state.summary?.channel != null`, load the page and pass `channelHeader`; when `channel.admin`, pass `onSwitch` opening
  the modes-only `SwitchAccountSheet` (as `AdminModeScreen` does) and `onEdit` navigating to `Routes.channelEdit`.
  Edit page: photo and cover pickers (`PickVisualMedia`), name, about (existing `setAbout`), countdown title + date and
  time pickers + Remove, announcement text + Post and pin.

- [ ] **Step 1: Failing test** with a fake `ChannelRepository`: `load` sets `page`; `rename("New")` calls
  `rename(id, "New")` then reloads; a failing `setCountdown` sets `error` and leaves `page`; `announce` calls `done` only
  on success.
- [ ] **Step 2:** `./gradlew :ui:testDebugUnitTest --tests "*ChannelPageViewModelTest*" -q --max-workers=2` → FAIL.
- [ ] **Step 3:** implement the view model, then the composables and wiring.
- [ ] **Step 4:** the test → PASS; then `./gradlew testDebugUnitTest assembleRelease -q --max-workers=2` → success.
- [ ] **Step 5: Commit** the changed files.

## Closing checks

- Full DB suite: only the baseline failures. Deno: `deno test --allow-all supabase/functions/` all pass.
- After the owner approves going live: apply v92 live, check advisors, then on the emulator (Test Account, which runs a
  channel): switcher → the channel → "<name> ⌄" title, header, Edit page; set photo, cover, a countdown 2 minutes ahead
  and an announcement; watch the countdown post arrive; check the chat list shows the photo.
