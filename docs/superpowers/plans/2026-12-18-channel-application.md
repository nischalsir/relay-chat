# Stricter Channel Application Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Channel applications ask for type, purpose, reason, optional link and an ID card; reviewers can approve, reject or ask for more; ID photos are deleted once decided.

**Architecture:** One migration (v93) adds the fields, a private `relay-ids` bucket with tight policies, new
`*_v2` functions and an ID-photo deletion queue swept by the existing 15-minute storage-cleanup function. The
app gets a three-step apply screen, needs-more handling, and a richer admin review card.

**Tech Stack:** Postgres 17 + pgTAP, Supabase Storage, Deno edge function, Kotlin/Compose (Hilt, supabase-kt, coil3).

**Spec:** docs/superpowers/specs/2026-12-18-channel-application-design.md

## Global Constraints

- Kinds (wire): `shop`, `school`, `club`, `creator`, `news`, `other`. ID types: `citizenship`, `passport`, `licence`, `national_id`.
- Lengths: name 1–50; "what will you post" (`about`) 30–300; why 30–300; link null or `^https?://\S{3,}$`, ≤ 200; name on ID 2–80. All trimmed.
- ID photo path `<user id>/<uuid>.webp` in bucket `relay-ids` (5 MB, image/jpeg, image/png, image/webp); front required, back optional.
- Open application = status `pending` or `needs_more`; one open per person; apply limited 3 a day (existing `check_rate`).
- Only Relay admins allowed the `channels` section read ID photos, and only while an open application points at them. No one updates or deletes through storage policies.
- Approve, reject and 30-day expiry clear the photo columns and queue the files; cleanup removes queued files within 15 minutes; unreferenced files older than a day are swept.
- An admin can't decide or ask more on their own application: `own_application`.
- Old `apply_channel(name, about)` raises `update_required`.
- Error names used by the app: `invalid_name`, `invalid_input`, `invalid_file`, `already_applied`, `not_open`, `own_application`, `update_required`, `already_decided`, `not_found`.
- Backend pattern: private functions with `security definer set search_path = ''`, public `security invoker` wrappers; revoke from public/anon/authenticated, grant to authenticated.

## Review Focus

1. A photo path in another user's folder, or one already used by another application → `invalid_file` (test in Task 1).
2. A reviewer opening an ID photo after the decision, or an admin without `channels` opening it at all → no rows (Task 1).
3. Resubmitting when the application isn't `needs_more`, or someone else's application → `not_open` / `not_found` (Task 1).
4. Picking a huge or HEIC photo in the app → encoded to WebP ≤ 1600 px long side, or a clear "can't use this photo" error, never a crash (Task 3 encoder test of the size rule; Task 4 shows the error).
5. Leaving the apply screen half filled and coming back after the app is killed → typed fields survive (`rememberSaveable`); photos may need picking again (Task 4 view-model test keeps form state in the view model).

---

### Task 1: Server — fields, bucket, functions, deletion queue

**Files:**
- Create: `supabase/migrations/20261218170000_relay_v93_channel_application.sql`
- Create: `supabase/tests/channel_application_test.sql`

**Interfaces:**
- Produces (public, for authenticated):
  - `apply_channel_v2(name text, kind text, about text, why text, link text, id_name text, id_type text, id_front text, id_back text) returns uuid`
  - `resubmit_channel(request_id uuid, name text, kind text, about text, why text, link text, id_name text, id_type text, id_front text, id_back text) returns void` — null `id_front` keeps the current one; `id_back` = `''` removes it, null keeps it.
  - `my_channel_request_v2() returns table (id uuid, name text, about text, status text, reason text, channel_id uuid, created_at timestamptz, kind text, why text, link text, id_name text, id_type text)`
  - `relay_admin_channel_requests_v2(wanted text) returns table (id uuid, user_id uuid, username text, display_name text, avatar_path text, friends int, joined_at timestamptz, name text, kind text, about text, why text, link text, id_name text, id_type text, id_front text, id_back text, status text, reason text, created_at timestamptz)` — photo paths null unless status open.
  - `relay_admin_channel_more(request_id uuid, why text) returns void`
  - `id_files_to_remove(batch int) returns table (path text)` and `id_files_removed(paths text[]) returns void` — service role only (revoke from authenticated too).
- Changes: `relay_admin_decide_channel` accepts `needs_more`, refuses `own_application`, forgets the photos (patched with `pg_get_functiondef` + `replace`, raise if unchanged).

- [ ] **Step 1: Write `channel_application_test.sql`** (pgTAP, users …a1 applicant, …a2 admin with sections `{channels}`, …a3 admin with sections `{stars}`, …a4 other user; storage objects inserted directly as the test does for channel photos in `channel_page_test.sql`). Assertions:
  - `apply_channel(...)` old → throws `update_required`.
  - each length/kind/id_type/link rule → `invalid_input` (`invalid_name` for name).
  - front path in a4's folder → `invalid_file`; path not in bucket → `invalid_file`; wrong mimetype → `invalid_file`.
  - valid apply → row pending with all fields; second apply → `already_applied`.
  - storage select as a1 (applicant) → 0 rows; as a3 → 0; as a4 → 0; as a2 → 1.
  - a4 reusing a1's front path in their own apply → `invalid_file`.
  - `relay_admin_channel_more` by a3 → throws (not allowed); by a2 with why '' → `invalid_input`; by a2 valid → status `needs_more`, Relay chat message to a1 contains the reason.
  - `resubmit_channel` by a4 → `not_found`; by a1 with a new front → status pending, old front path in `private.id_photo_deletions`.
  - `resubmit_channel` when pending → `not_open`.
  - a2 applying and deciding own → `own_application`.
  - approve by a2 → photo columns null, both paths queued, `id_name`/`id_type` kept; a2 storage select → 0 rows.
  - reject path same; `relay_admin_channel_requests_v2('pending')` returns photo paths for open, null after decision.
  - expiry: set `submitted_at` to 31 days ago, run `private.expire_channel_requests()` → status rejected, reason 'It waited too long — please apply again.', photos queued.
  - sweep: an object in a1's folder created 2 days ago and unreferenced → listed by `id_files_to_remove`; referenced → not listed; `id_files_removed` empties the queue rows.
  - cron job `channel-requests-expire` exists.

- [ ] **Step 2: Run it** — `supabase test db supabase/tests/channel_application_test.sql` — Expected: FAIL (functions missing).

- [ ] **Step 3: Write the migration.** Columns: `kind`, `why`, `link`, `id_name`, `id_type`, `id_front`, `id_back`, `consent_at`, `asked_more_at`, `submitted_at timestamptz not null default now()`; status check adds `needs_more`; unique open index becomes `status in ('pending','needs_more')`. Table `private.id_photo_deletions (path text primary key, at timestamptz default now())` with RLS. Helpers: `private.id_photo_ok(uid, path, request uuid)` (regex, object exists in `relay-ids` with `owner_id = uid::text`, mimetype and 1..5242880 size, not referenced by another request), `private.forget_id_photos(request)`, `private.check_application(...)` raising the errors above. Bucket insert + policies "applicants add ID photos" (insert, own folder) and "channel reviewers read ID photos" (select, `private.can_read_id_photo(name)`). Daily cron `channel-requests-expire` at `29 3 * * *`. Relay chat copy:
  - asked for more: `'Relay needs a bit more for your channel "' || name || '": ' || why || ' Open Chats ⋯ → Channels to send it.'`
  - expired: `'Your request for the channel "' || name || '" waited too long, so we closed it. You can apply again.'`

- [ ] **Step 4: Run it** — Expected: all PASS. Then the full suite `supabase test db`: only the known baseline failures (accounts 4,7,61-64; e2e 33-35; people 41; r2_media 21; relay_platform 7,16-19; stories 6-8) plus any test that asserted the old `apply_channel` — update those to `apply_channel_v2`.

- [ ] **Step 5: Commit** both files.

### Task 2: Storage cleanup removes ID photos

**Files:**
- Modify: `supabase/functions/storage-cleanup/index.ts`, `supabase/functions/storage-cleanup/cleanup.ts`, `supabase/functions/storage-cleanup/cleanup_test.ts`

**Interfaces:**
- Consumes: `id_files_to_remove(batch)`, `id_files_removed(paths)` from Task 1.
- Produces: `idPaths(rows: { path: string }[]): string[]` in cleanup.ts (drops anything not matching `^[0-9a-f-]{36}/[0-9a-f-]{36}\.webp$`).

- [ ] **Step 1: Test** `idPaths` keeps `"<uuid>/<uuid>.webp"` and drops `"../x"`, `"a/b.png"`, `""`.
- [ ] **Step 2: Run** `deno test supabase/functions/storage-cleanup/` — Expected: FAIL.
- [ ] **Step 3: Implement**: after the existing work, call `id_files_to_remove` (batch 200), remove from `relay-ids`, then `id_files_removed` with the removed paths; an error there is logged and leaves the queue as it is (the response still reports the other counts).
- [ ] **Step 4: Run** — PASS; the whole `deno test --allow-all supabase/functions/` passes.
- [ ] **Step 5: Commit.**

### Task 3: Data layer

**Files:**
- Create: `core/contracts/src/main/kotlin/com/talkora/core/contracts/ChannelApplication.kt`
- Modify: `core/contracts/.../Channels.kt`, `core/data/.../ChatRemote.kt`, `core/data/.../SupabaseChannelRepository.kt`, `core/data/.../BitmapPhotoEncoder.kt`, `core/data/.../DataModule.kt`
- Test: `core/data/src/test/kotlin/com/talkora/core/data/ChannelApplicationTest.kt`

**Interfaces:**
- Produces (contracts):
  - `enum class ChannelKind(val wire: String, val label: String)` — Shop / business, School / college, Club / community, Creator, News / info, Other.
  - `enum class IdType(val wire: String, val label: String)` — Citizenship, Passport, Driving licence, National ID.
  - `ChannelRequestStatus` gains `NEEDS_MORE`.
  - `data class ChannelForm(name, kind: ChannelKind?, about, why, link, idName, idType: IdType?, idFront: Uri?, idBack: Uri?, consent: Boolean)`
  - `fun channelFormProblem(form: ChannelForm, hasFront: Boolean): String?` — returns the first problem as user copy ("Add a name", "Pick what kind of channel it is", "Tell us what you'll post (at least 30 characters)", "Tell us why you want a channel (at least 30 characters)", "Check the link — it should start with https://", "Type your name as it is on your ID", "Pick your ID type", "Add a photo of the front of your ID", "Tick the box to confirm it's your real ID"), else null.
  - `ChannelRequest` gains `kind: ChannelKind?, why: String?, link: String?, idName: String?, idType: IdType?`.
  - `ChannelApplication` gains `kind, why, link, idName, idType, idFront: MediaRef?, idBack: MediaRef?, joinedAt: Instant?`.
  - `ChannelRepository`: `apply(form: ChannelForm)` replaces `apply(name, about)`; `resubmit(request: String, form: ChannelForm)` (null photo = keep); `askForMore(application: String, reason: String)`.
- `CoverPhotoEncoder(context, maxDim: Int = 1920)`; ID photos use `maxDim = 1600`.

- [ ] **Step 1: Tests**: `channelFormProblem` returns each message above for the matching bad field and null for a full form; link `http://x.y` ok, `www.x.com` not; `parseApplication(json)` maps `id_front` to `MediaRef("relay-ids/…")` and null stays null; `requestStatus("needs_more") == NEEDS_MORE`.
- [ ] **Step 2: Run** `./gradlew :core:data:testDebugUnitTest --tests "*ChannelApplicationTest*" -q --max-workers=2` — FAIL.
- [ ] **Step 3: Implement**: uploads go to `relay-ids` at `<my id>/<uuid>.webp` before the RPC; remote calls the v2 functions; `myRequest()` falls back to the old function when v2 is missing (as `searchChannels` does); server error names map through the existing error mapping (`update_required` → a message telling them to update).
- [ ] **Step 4: Run** — PASS, and all `:core:data` tests pass.
- [ ] **Step 5: Commit.**

### Task 4: App — apply screen, needs-more, review card

**Files:**
- Create: `ui/src/main/kotlin/com/talkora/ui/chats/ChannelApply.kt` (view model + three-step screen)
- Modify: `ui/.../chats/ChannelScreens.kt` (Channels screen states, review card, ask-for-more), `ui/.../ChatApp.kt` (route `channel_apply`)
- Test: `ui/src/test/kotlin/com/talkora/ui/chats/ChannelApplyViewModelTest.kt`

**Interfaces:**
- Consumes: Task 3 contracts.
- Produces: `ChannelApplyViewModel` with `form`, `step` (0..2), `next()`, `back()`, `problem`, `send(done)`, `load()` (prefills from `myRequest()` when `NEEDS_MORE`, and then `send` calls `resubmit`); `Routes.CHANNEL_APPLY = "channel_apply"`.

- [ ] **Step 1: Tests** (fake `ChannelRepository`): `next()` on step 0 with a 10-character "about" stays on step 0 and sets the about problem; a full form reaches step 2; `send` without consent doesn't call the repo; `send` with consent calls `apply` once and `done`; after `load()` with a NEEDS_MORE request the form is prefilled and `send` calls `resubmit`; a Failure keeps the form and shows the error.
- [ ] **Step 2: Run** `./gradlew :ui:testDebugUnitTest --tests "*ChannelApplyViewModelTest*" -q --max-workers=2` — FAIL.
- [ ] **Step 3: Implement** the screen (kind and ID type as chips, photo pickers with previews, summary + consent tick), the Channels screen states (waiting; "Relay asked for more: <reason>" with "Send again"; approved; not approved with "Apply again"; "Apply for a channel" button otherwise), and the review card (all fields, ID name next to profile name, photo thumbnails opening full screen with the app's existing image viewer if there is one, else a Dialog), with Approve · Ask for more (reason required) · Reject.
- [ ] **Step 4: Run** the test, then `./gradlew testDebugUnitTest assembleRelease -q --max-workers=2` — exit 0.
- [ ] **Step 5: Commit.**

### Task 5: Relay AI knows the new form

**Files:**
- Modify: `supabase/functions/relay-ai/guide.ts` (the "Start your own channel" line), `supabase/functions/relay-ai/guides.ts` (`start-channel` steps), their tests.

- [ ] **Step 1: Tests**: `guide_test.ts` `'start a channel'` expects `'Start a channel'`, `'ID'`, `'Relay reviews each channel'`; guides test expects 3 steps for `start-channel`: `'Chats ⋯ → Channels → Apply for a channel'`, `'Fill in your channel: name, type, what you\'ll post and why'`, `'Add your ID, tick the box and tap Send'`.
- [ ] **Step 2: Run** `deno test --allow-all supabase/functions/relay-ai/` — FAIL.
- [ ] **Step 3: Implement** the text (mention the ID is deleted after review, and "Relay may ask for more").
- [ ] **Step 4: Run** — PASS.
- [ ] **Step 5: Commit.**

## Closing checks

- Full DB suite (Docker started and stopped by me), Deno tests, unit tests + assembleRelease.
- Final self-review against the spec and Review Focus; rulings into the ledger.
- Ask the owner before the live steps: apply v93, deploy `storage-cleanup` and `relay-ai`.
- After: emulator check with the Test Account and a made-up sample ID (apply, waiting state, admin card shows photos, own-application refusal message), and retake the `start-channel` guide pictures (blurred) — uploading them is a live step, included in the same question.
