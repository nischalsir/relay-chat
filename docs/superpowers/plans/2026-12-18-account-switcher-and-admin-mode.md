# Account switcher and admin mode Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** One sign-in, several modes: the Settings ⌄ switcher offers My account, each channel you run, and Relay admin; admin
mode is its own full-screen space (Home · Requests · Content · Team) and each admin's sections are enforced by the server.

**Architecture:** Two migrations add `sections text[]` to `private.relay_admins` with `private.require_relay_admin_for(section)`,
patch every admin function to check its own section, and add `my_channels()`. The app gets an `AdminSection` enum, a pure
`adminSpace()` that decides which tabs/chips/tiles an admin sees, a "Switch to" block in `SwitchAccountSheet`, and a new
`AdminModeScreen` that re-hosts the existing section composables.

**Tech Stack:** Postgres 17 / pgTAP (supabase test db), Kotlin, Jetpack Compose, Hilt, supabase-kt, JUnit4.

**Spec:** docs/superpowers/specs/2026-12-18-account-switcher-and-admin-mode-design.md

## Global Constraints

- Backend: private-schema functions with public wrappers, `set search_path = ''`; existing public signatures unchanged.
- Section keys (exact, lower case): `stars, verification, inbox, tickets, channels, announcements, festivals, packs, faq, settings`.
- Labels (exact, same words as chips): Stars, Verification, Inbox, Tickets, Channels, Announcements, Festivals, Packs, FAQ, Settings.
- `sections is null` = everything. Owners always have everything. Team management (`relay_admin_set_admin`, new
  `relay_admin_set_sections`) is owner-only.
- A refused section raises `not_allowed`; the app shows "You don't have access to this section."
- Old app versions keep working: no signature changes, overview keeps every existing key (some may be null).
- Normal users (no admin, no channel) see the switcher exactly as today: no "Switch to" block.
- Live Supabase changes only after the owner says yes; local DB first. Commit by path (`git add -- <paths>`), never push.
- Use they/them for the owner in any text.

## Section map (every admin-gated function → its check)

| Section | Functions (schema) |
|---|---|
| stars | private.admin_star_topups, admin_star_withdrawals, admin_decide_star_topup, admin_decide_star_withdrawal, admin_grant_stars |
| verification | private.relay_admin_verifications, relay_admin_decide, relay_admin_set_verified |
| inbox | private.relay_admin_inbox, relay_admin_thread, relay_admin_reply, relay_admin_thread_state |
| tickets | private.relay_admin_tickets, relay_admin_ticket_status |
| channels | private.relay_admin_channel_requests, relay_admin_decide_channel |
| announcements | private.relay_admin_announcements, relay_admin_save_announcement, relay_admin_send_announcement, relay_admin_remove_announcement |
| festivals | public.relay_admin_occasions, relay_admin_plan_occasion, relay_admin_save_occasion, relay_admin_set_event_icon, relay_admin_set_occasion, relay_admin_test_occasion |
| packs | public.relay_admin_packs, relay_admin_save_pack, relay_admin_publish_pack, relay_admin_delete_pack |
| faq | private.relay_admin_faq, relay_admin_save_faq, relay_admin_delete_faq, relay_admin_save_category, relay_admin_delete_category |
| settings | private.relay_admin_settings, relay_admin_save_settings, relay_admin_profile, relay_admin_ai_status (set_ai, ask_phones stay owner-only) |
| any admin | private.relay_admin_overview, relay_admin_admins, relay_admin_history, relay_admin_note; storage policies (is_relay_admin_now) |
| owner only | private.relay_admin_set_admin, relay_admin_set_ai, relay_admin_ask_phones, new relay_admin_set_sections |

## Review Focus

1. An owner who also has a `sections` value stored (e.g. demoted then promoted) must still get everything — test in Task 1.
2. An admin with `sections = '{}'` (nothing ticked) can still open admin mode and sees only Home — tests in Task 1 and Task 3.
3. A new app against the old (not yet migrated) server: overview without `sections`, `my_channels` missing → app treats as
   all sections and no channel rows, never crashes — test in Task 2.
4. Removing a section while the admin is on that tab: the tab disappears and the space falls back to Home — test in Task 3.
5. Unknown section keys in the list sent by an owner are refused (`invalid_input`), not silently stored — test in Task 1.

---

### Task 1: Server sections and enforcement (migration v90)

**Files:**
- Create: `supabase/migrations/20261218140000_relay_v90_admin_sections.sql`
- Test: `supabase/tests/relay_admin_sections_test.sql`

**Interfaces:**
- Produces (SQL):
  - `private.relay_admins.sections text[] null` with check `sections <@ private.admin_section_keys()`.
  - `private.admin_section_keys() returns text[]` (immutable, the 10 keys in Global Constraints order).
  - `private.relay_admin_can(uid uuid, section text) returns boolean` — owner → true; admin with null sections → true; else `section = any(sections)`; non-admin → false.
  - `private.relay_admin_sections_of(uid uuid) returns text[]` — effective list (all keys for owner/null), null for non-admin.
  - `private.require_relay_admin_for(section text) returns uuid` — `require_relay_admin()` then raise `not_allowed` unless can.
  - `private.relay_admin_set_sections(name text, wanted text[]) returns void` + `public.relay_admin_set_sections(username text, sections text[])` — owner only; target must be an admin and not an owner (`invalid_role`); unknown key → `invalid_input`; null = all; logs `admin_sections`.
  - `relay_admin_admins()` rows gain `"sections"` (null = all).
  - `relay_admin_overview()` gains `"sections"` (effective array), `"starRequests"` (pending topups + withdrawals, null without stars), `"channelRequests"` (pending, null without channels); `pending`/`awaitingPayment`/`rejected` null without verification, `waiting` null without inbox, `openTickets` null without tickets.
- Every function in the Section map gets its section check via `pg_temp.patch` (pg_get_functiondef + regexp_replace of `private.require_relay_admin()` / `require_relay_admin(false)` → `private.require_relay_admin_for('<key>')`; raise if unchanged).

- [ ] **Step 1: Write the failing test** `supabase/tests/relay_admin_sections_test.sql` (pgTAP, act_as pattern from relay_platform_test.sql; users a1 owner, a2 admin, a3 normal):
  - `relay_admin_can(a2,'inbox')` true while sections null.
  - owner sets a2 to `{inbox}`: a2 calls `relay_admin_inbox('waiting')` lives_ok; `relay_admin_tickets(null)` throws `not_allowed`; one call per remaining section (stars `admin_star_topups(null)`, verification `relay_admin_verifications(null)`, channels `relay_admin_channel_requests('pending')`, announcements `relay_admin_announcements()`, festivals `relay_admin_occasions()`, packs `relay_admin_packs()`, faq `relay_admin_faq()`, settings `relay_admin_settings()`) throws `not_allowed`.
  - a2 overview: `sections = '["inbox"]'`, `waiting` not null, `openTickets` is null, `pending` is null, `starRequests` is null.
  - a2 calling `relay_admin_set_sections` throws `not_admin`; a3 calling `relay_admin_overview()` throws `not_admin`.
  - owner with a stored `{inbox}` (direct update) still passes `relay_admin_tickets(null)` (Review Focus 1).
  - `{}` stored: overview lives_ok, `sections = '[]'` (Review Focus 2).
  - `relay_admin_set_sections('plat_2', '{inbox,bogus}')` throws `invalid_input` (Review Focus 5); on an owner throws `invalid_role`.
  - set back to null → `relay_admin_admins()` row for a2 has `sections` null; all 10 sections callable again.
- [ ] **Step 2: Run** `supabase test db supabase/tests/relay_admin_sections_test.sql` — Expected: FAIL (function relay_admin_can does not exist).
- [ ] **Step 3: Write the migration** with the Interfaces above; grants: revoke from public/anon, grant the public wrapper to authenticated.
- [ ] **Step 4: Apply** `supabase migration up` then run the test — Expected: all pass. Full suite `supabase test db` — Expected: only the 19 baseline failures.
- [ ] **Step 5: Commit** `git add -- supabase/migrations/20261218140000_relay_v90_admin_sections.sql supabase/tests/relay_admin_sections_test.sql`

### Task 2: My channels (v91) and app data layer

**Files:**
- Create: `supabase/migrations/20261218140100_relay_v91_my_channels.sql`
- Modify: `supabase/tests/relay_admin_sections_test.sql` (my_channels cases)
- Modify: `core/contracts/src/main/kotlin/com/talkora/core/contracts/Relay.kt`, `Channels.kt`
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/RelayData.kt`, `ChatRemote.kt`, channel repository impl, `Errors.kt`
- Create test: `core/data/src/test/kotlin/com/talkora/core/data/AdminSectionsTest.kt`

**Interfaces:**
- SQL: `private.my_channels() returns table (id uuid, title text, followers int)` — channels where I'm a member with `admin` and `left_seq is null`, ordered by title; public wrapper `public.my_channels()`.
- Kotlin (contracts):
  - `enum class AdminSection(val key: String, val label: String)` in Relay.kt, entries in Global Constraints order; `companion fun parse(keys: List<String>?): Set<AdminSection>?` (null → null; unknown keys dropped).
  - `AdminOverview`: `pending/awaitingPayment/rejected/waiting/openTickets: Int?`, new `starRequests: Int? = null`, `channelRequests: Int? = null`, `sections: Set<AdminSection> = AdminSection.entries.toSet()`.
  - `AdminMember.sections: Set<AdminSection>? = null` (null = all).
  - `RelayAdmin.setSections(username: String, sections: Set<AdminSection>?): AppResult<Unit>` (default Failure).
  - `data class MyChannel(val id: ConversationId, val title: String, val followers: Int)`; `ChannelRepository.mine(): AppResult<List<MyChannel>>` (default `Success(emptyList())`).
- Data: overview parses `sections` absent → all (Review Focus 3); `mine()` failing with a missing-function error → `Success(emptyList())`. `"not_allowed"` → `AppError.InvalidInput("notAllowed")`.

- [ ] **Step 1: Failing tests**: SQL — a2 (channel admin of a created channel) `my_channels()` returns that channel with followers ≥ 1; a3 gets 0 rows. Kotlin `AdminSectionsTest`: `parse(null) == null`; `parse(listOf("inbox","bogus")) == setOf(INBOX)`; `AdminSection.entries.map { it.key }` equals the 10 keys; `parseOverview(json without "sections").sections == all`; `parseOverview({"sections":["faq"],"waiting":null}).waiting == null`; `errorOf("not_allowed") == InvalidInput("notAllowed")`.
- [ ] **Step 2: Run** `supabase test db supabase/tests/relay_admin_sections_test.sql` and `./gradlew :core:data:testDebugUnitTest --tests "*AdminSectionsTest*" -q --max-workers=2` — Expected: FAIL.
- [ ] **Step 3: Implement** (extract `internal fun parseOverview(o: JsonObject): AdminOverview` in RelayData.kt for the test).
- [ ] **Step 4: Run** both — Expected: PASS; fix every compile break from nullable counts in `ui` (`?: 0` only where a count is shown).
- [ ] **Step 5: Commit** by path.

### Task 3: Admin space rules (pure)

**Files:**
- Create: `ui/src/main/kotlin/com/talkora/ui/relay/AdminSpace.kt`
- Test: `ui/src/test/kotlin/com/talkora/ui/relay/AdminSpaceTest.kt`

**Interfaces:**
- `enum class AdminBottom(val label: String) { HOME("Home"), REQUESTS("Requests"), CONTENT("Content"), TEAM("Team") }`
- `data class AdminSpace(val bottoms: List<AdminBottom>, val requests: List<AdminSection>, val content: List<AdminSection>, val tiles: List<AdminSection>)`
- `fun adminSpace(sections: Set<AdminSection>, owner: Boolean): AdminSpace`
  - requests = [VERIFICATION, STARS, INBOX, TICKETS, CHANNELS] ∩ sections (that order); content = [ANNOUNCEMENTS, FESTIVALS, PACKS, FAQ] ∩ sections.
  - bottoms: HOME always; REQUESTS if requests non-empty; CONTENT if content non-empty; TEAM if owner or SETTINGS in sections.
  - tiles = [VERIFICATION, INBOX, TICKETS, STARS, CHANNELS] ∩ sections.
- `fun requestCount(o: AdminOverview, s: AdminSection): Int?` — VERIFICATION→pending, STARS→starRequests, INBOX→waiting, TICKETS→openTickets, CHANNELS→channelRequests.
- `fun keepBottom(current: AdminBottom, space: AdminSpace): AdminBottom` — current if present else HOME (Review Focus 4).

- [ ] **Step 1: Failing tests**: all sections + owner → 4 bottoms, 5 requests, 4 content; `{INBOX}` non-owner → [HOME, REQUESTS], requests [INBOX], tiles [INBOX]; `{}` → [HOME] only, no tiles; `{SETTINGS}` → [HOME, TEAM]; `keepBottom(CONTENT, space without content) == HOME`; `requestCount(overview with starRequests=3, STARS) == 3`.
- [ ] **Step 2: Run** `./gradlew :ui:testDebugUnitTest --tests "*AdminSpaceTest*" -q --max-workers=2` — Expected: FAIL (unresolved).
- [ ] **Step 3: Implement.**  **Step 4: Run** — Expected: PASS.  **Step 5: Commit** by path.

### Task 4: Switcher modes (pure + sheet)

**Files:**
- Create: `ui/src/main/kotlin/com/talkora/ui/profile/SwitchModes.kt`
- Modify: `ui/src/main/kotlin/com/talkora/ui/profile/SwitchAccountSheet.kt`
- Test: `ui/src/test/kotlin/com/talkora/ui/profile/SwitchModesTest.kt`

**Interfaces:**
- `sealed interface AppMode { data object Account; data class Channel(val id: ConversationId, val title: String, val followers: Int); data object Admin }`
- `fun switchModes(admin: Boolean, channels: List<MyChannel>): List<AppMode>` — empty when `!admin && channels.isEmpty()`; otherwise `[Account] + channels.map(Channel) + (Admin if admin)`.
- `fun modeSubtitle(m: AppMode): String` — Account "Your chats and profile"; Channel "Channel · N followers" ("1 follower" singular); Admin "Relay admin tools".
- `SwitchAccountSheet(..., modes: List<AppMode> = emptyList(), current: AppMode = AppMode.Account, onMode: (AppMode) -> Unit = {})` — when `modes` non-empty, a "Switch to" heading and one row per mode (current ticked) above the accounts list; title stays "Switch account".

- [ ] **Step 1: Failing tests**: `switchModes(false, emptyList())` empty; `(true, emptyList())` == [Account, Admin]; `(false, [book club])` == [Account, Channel]; `(true, [c])` == [Account, Channel, Admin]; `modeSubtitle(Channel(...,1))` == "Channel · 1 follower"; `(..,12)` == "Channel · 12 followers".
- [ ] **Step 2: Run** `./gradlew :ui:testDebugUnitTest --tests "*SwitchModesTest*" -q --max-workers=2` — Expected: FAIL.
- [ ] **Step 3: Implement** the functions and the sheet block. **Step 4: Run** — Expected: PASS. **Step 5: Commit** by path.

### Task 5: Admin mode screen, team permissions, wiring

**Files:**
- Create: `ui/src/main/kotlin/com/talkora/ui/relay/AdminModeScreen.kt`
- Modify: `ui/src/main/kotlin/com/talkora/ui/relay/RelayAdminScreens.kt` (make section composables `internal`; `AdminsTab` gets a per-person permissions sheet with 10 checkboxes, all ticked by default on add; VM `setSections`, `setAdmin(username, role, sections)` which calls setAdmin then setSections when not all ticked; overview tiles from `adminSpace().tiles`; error text for `notAllowed`)
- Modify: `ui/src/main/kotlin/com/talkora/ui/ChatApp.kt` (switcher gets modes from `relayInfo.admin` + a `MyChannelsViewModel`/channel repo `mine()` loaded when the sheet opens; Admin → `Routes.RELAY_ADMIN`; Channel → `Routes.conversation(id)`; remove `onRelayAdminClick` from Settings; `Routes.RELAY_ADMIN` hosts `AdminModeScreen`)
- Modify: `ui/src/main/kotlin/com/talkora/ui/profile/ProfileScreens.kt` (drop the Relay admin row)

**Interfaces:**
- `AdminModeScreen(vm: RelayAdminViewModel, modes: List<AppMode>, onMode: (AppMode) -> Unit, onBack: () -> Unit)` — top bar "Relay admin ⌄" (tap → SwitchAccountSheet with modes only, no accounts); bottom bar from `adminSpace`; Requests/Content show chips (with `requestCount` badges) above the existing section composable; Team shows team list (owner) and Settings tab (if SETTINGS); `BackHandler` → onBack.

- [ ] **Step 1:** Build `./gradlew :app:assembleDebug -q --max-workers=2` — Expected: BUILD SUCCESSFUL.
- [ ] **Step 2:** Full unit tests `./gradlew testDebugUnitTest -q --max-workers=2` — Expected: all pass.
- [ ] **Step 3:** Emulator (Test Account, release build): Settings ⌄ shows Switch to with My account / Kathmandu Book Club / Relay admin; admin mode shows 4 bottom tabs; Back returns to Settings. (Against the live server before v90/v91: channel row absent, all sections shown — Review Focus 3.)
- [ ] **Step 4: Commit** by path.

### Task 6: Verify everything

- [ ] `supabase test db` — Expected: 19 baseline failures only, new file all green.
- [ ] `deno test supabase/functions/` — Expected: all pass.
- [ ] `./gradlew testDebugUnitTest -q --max-workers=2` and `:app:assembleRelease` — Expected: success.
- [ ] Ask the owner before applying v90/v91 live; after that, re-check on the emulator with the channel row and a restricted admin.
