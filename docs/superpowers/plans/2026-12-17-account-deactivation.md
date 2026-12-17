# Account Deletion Grace Period Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deleting a Relay account deactivates it for 15 days (others see the username only); signing in during that
time shows a reactivation screen that restores everything after an emailed code; day 15 erases it as today.

**Architecture:** One Postgres gate (`private.require_user`) blocks a deactivated account everywhere; its showable
profile fields move into `private.deactivations.held` so every existing function shows username only. The
`delete-account` Edge Function deactivates instead of erasing and gains a cron-driven purge mode. The app adds a
`SessionState.Deactivated` and a reactivation screen that reuses the existing code-entry screen.

**Tech Stack:** Postgres 17 + pgTAP (`supabase test db`), Deno Edge Functions, Kotlin/Compose (Hilt, supabase-kt).

**Spec:** `docs/superpowers/specs/2026-12-17-account-deactivation-design.md`

## Global Constraints

- Grace period: exactly `interval '15 days'`; reactivation code freshness: 10 minutes (600 s), same as `delete-account`.
- Masked on deactivation (held and restored): `display_name, bio, avatar_path, cover_path, social_links, profile_song,
  card_public, name_style, verified_at, verified_until`; while deactivated `display_name = username`, `card_public = false`,
  the rest null. Username and accent stay.
- Error codes: `account_deactivated` (caller or target deactivated), `requires_code` (reactivate without fresh code).
- Every new function: `set search_path = ''`, private schema with a public wrapper only where the app calls it, execute
  revoked from `public, anon` (the "anon can execute nothing" / "every function pins its search_path" tests in
  `supabase/tests/accounts_test.sql` must stay green).
- Copy (verbatim): screen title "Your account is scheduled for deletion"; body "It will be deleted on <d MMM yyyy>.
  Keep it to get everything back."; buttons "Keep my account" / "Not now"; delete confirmation "Your account will be
  deactivated now and deleted on <date>. Sign in before then to keep it."
- App version 2.9.0 (versionCode 92). Nothing is applied to the live project or pushed without the owner's yes; release
  goes to GitHub with the APK after a secret scan.
- Commit by path only (`git add -- <paths>`); never stage the deleted `tools/` files.

## Review Focus

1. A deactivated account signing in on a **new phone**: `device_check` must not fail closed, or the code screen and the
   reactivation screen are unreachable → Task 1 test `device_check works while deactivated`.
2. Friends' **chat list** keeps the old name/photo after deactivation until the inbox refetches → Task 2 test that
   `inbox_of` for a friend returns `display_name = username` and null avatar right after `deactivate`.
3. Deleting **twice** (two taps, retry after timeout) must not overwrite `held` with already-masked values → Task 1 test
   `deactivate is idempotent and keeps the first held copy`.
4. A purge run that fails half-way for one account must not stop the others nor drop the row → Task 3 test in
   `purge_test.ts`.
5. Reactivating with a **passkey** session (no `otp` in `amr`) must demand the code, not succeed → Task 1 test
   `reactivate without a fresh code is refused` (amr `webauthn`).

---

### Task 1: Deactivation lifecycle in the database

**Files:**
- Create: `supabase/migrations/20261218100000_relay_v84_account_grace_period.sql`
- Create: `supabase/tests/deactivation_test.sql`

**Interfaces:**
- Produces:
  - table `private.deactivations(user_id uuid pk → auth.users on delete cascade, requested_at timestamptz default now(),
    purge_at timestamptz not null, held jsonb not null)`, RLS on, no policies.
  - `private.signed_in_user() returns uuid` — today's `require_user` body unchanged (signed in + email confirmed).
  - `private.require_user() returns uuid` — `signed_in_user()` then raise `account_deactivated` if a row exists.
  - `private.is_deactivated(uid uuid) returns boolean`.
  - `private.deactivate(uid uuid) returns timestamptz` (service role only): idempotent; returns `purge_at`.
  - `deactivation_status() returns jsonb` `{ "deactivated": bool, "purge_at": timestamptz|null }` (authenticated).
  - `reactivate() returns void` (authenticated): needs `amr` method `otp` or `email` ≤ 600 s old, else `requires_code`.
  - `private.purge_due(batch int) returns setof uuid` (service role): ids with `purge_at <= now()`.

- [ ] **Step 1: Write `supabase/tests/deactivation_test.sql`** (pgTAP, same fixture style as `accounts_test.sql`: users a,
  b, c; `act_as`; plus a helper `pg_temp.act_with_amr(who, method, age_seconds)` that sets `amr` in the JWT claims).
  Tests, by name:
  - `deactivate masks the profile`: after `private.deactivate(a)` as postgres, a's profile has `display_name = username`,
    null `avatar_path, bio, cover_path, social_links, profile_song, name_style, verified_at, verified_until`,
    `card_public = false`.
  - `deactivate sets purge 15 days out`: `purge_at` between `now() + 15 days - 1 minute` and `now() + 15 days`.
  - `deactivate removes push devices`: `count(*) from private.devices where user_id = a` is 0.
  - `deactivate is idempotent and keeps the first held copy`: a second call returns the same `purge_at` and `held`
    still has the original display name.
  - `a deactivated user is blocked`: as a, `throws_ok(select search_users('b'), 'account_deactivated')`.
  - `device_check works while deactivated`: as a, `device_check(<32+ char secret>, 'Pixel')` lives.
  - `status reports it`: as a, `deactivation_status()->>'deactivated' = 'true'` and `purge_at` matches.
  - `reactivate without a fresh code is refused`: amr `password` age 5 s → `requires_code`; amr `webauthn` → same;
    amr `otp` age 700 s → same.
  - `reactivate restores everything`: amr `otp` age 5 s → lives; profile fields equal the originals; no row left;
    `search_users` as a lives again.
  - `purge_due lists only accounts past their date`: set a's `purge_at` to `now() - 1 minute`, b deactivated fresh →
    returns only a.
  - `others cannot call the service functions`: as b, `deactivate`, `purge_due` throw permission denied.

- [ ] **Step 2: Run and see it fail**
  Run: `supabase start` (Docker Desktop must be running) then `supabase test db`
  Expected: `deactivation_test.sql` fails (functions missing); every other test file passes.

- [ ] **Step 3: Write the migration** with the Interfaces above. Rules the tests don't pin:
  - Replace calls of `private.require_user()` inside `device_check` with `private.signed_in_user()`; no other function
    changes in this task.
  - `deactivate` and `reactivate` both send `realtime.send('{}'::jsonb, 'friends', 'user:' || friend, true)` to every
    accepted friend of the user (same table `get_friends` reads).
  - `reactivate` reads `amr` from `auth.jwt()` like `delete-account` does (array of `{method, timestamp}`).

- [ ] **Step 4: Run** `supabase test db` — Expected: all files pass.

- [ ] **Step 5: Commit** `git add -- supabase/migrations/20261218100000_relay_v84_account_grace_period.sql supabase/tests/deactivation_test.sql`
  then `git commit -m "Database: deactivate for 15 days, gate, status and code reactivation"`.

### Task 2: What everyone else can do with a deactivated account

**Files:**
- Create: `supabase/migrations/20261218100100_relay_v85_deactivated_peers.sql`
- Modify: `supabase/tests/deactivation_test.sql`

**Interfaces:**
- Consumes: `private.is_deactivated(uuid)`, `private.deactivate(uuid)` from Task 1.
- Produces: `private.refuse_deactivated_peer(conversation uuid) returns void` — raises `account_deactivated` when the
  conversation is direct and the other member is deactivated.

- [ ] **Step 1: Add tests** (a and b are friends with a direct conversation; a is deactivated):
  - `search hides deactivated`: as b, `search_users(a's username)` returns no row for a.
  - `contacts hide deactivated`: as b, `match_contacts` with a's email/phone returns no row for a.
  - `others cannot reach a deactivated account`: as b, each of `open_direct_conversation(a)`, `send_text` /
    `send_message` / `send_encrypted` into the a–b conversation, `add_friend(a's username)` (from c), `start_call` to a,
    `send_star_gift_v2` to a → `account_deactivated`.
  - `groups keep working`: in a group with a, b and c, b's `send_text` lives.
  - `friends see username only`: as b, `inbox_of`/`get_friends` row for a has name = a's username and null photo.
  - `the username stays reserved`: as c, `claim_username(a's username)` → `username_taken`.
  - After `reactivate` (as a with fresh otp), b's `send_text` to a lives.

- [ ] **Step 2: Run** `supabase test db` — Expected: the new tests fail.

- [ ] **Step 3: Write the migration**: `refuse_deactivated_peer` called at the top of `private.post_message`,
  `private.send_text`, `private.send_encrypted` (direct conversations only), plus explicit target checks in
  `open_direct_conversation`, `add_friend`, `start_call`, `send_star_gift_v2`; `search_users` and `match_contacts`
  filter `not private.is_deactivated(p.id)`. Recreate each function from its current live body (`pg_get_functiondef`)
  with only these lines added.

- [ ] **Step 4: Run** `supabase test db` — Expected: all pass.

- [ ] **Step 5: Commit** both files: `git commit -m "Database: deactivated accounts can't be reached and are hidden from search"`.

### Task 3: `delete-account` deactivates; daily purge

**Files:**
- Create: `supabase/functions/delete-account/purge.ts`, `supabase/functions/delete-account/purge_test.ts`
- Modify: `supabase/functions/delete-account/index.ts`
- Create: `supabase/migrations/20261218100200_relay_v86_purge_deactivated_cron.sql`

**Interfaces:**
- Consumes: `private.deactivate(uuid)`, `private.purge_due(int)` (exposed to service role as RPCs `deactivate`,
  `purge_due` public wrappers granted to `service_role` only).
- Produces: `purgeAll(ids: string[], eraseOne: (id: string) => Promise<boolean>): Promise<{ erased: string[]; failed: string[] }>`
  in `purge.ts`; HTTP: user call → `{ ok: true, purgeAt }`; cron call (header `x-hook-secret`) → `{ erased, failed }`.

- [ ] **Step 1: Write `purge_test.ts`**:
  - `erases each due account`: ids `[a,b]`, eraseOne always true → `{erased:[a,b], failed:[]}`.
  - `one failure does not stop the rest`: eraseOne false for a → `{erased:[b], failed:[a]}`.
  - `a throwing eraser counts as failed`: eraseOne throws for a → a in failed, b erased.

- [ ] **Step 2: Run** `deno test supabase/functions/delete-account/` — Expected: FAIL (module missing).

- [ ] **Step 3: Implement** `purge.ts`; change `index.ts`: user path keeps the fresh-sign-in check, then RPC `deactivate`
  with the user's id, global sign-out, return `{ ok: true, purgeAt }` (no auth delete, no storage purge). Cron path:
  when `x-hook-secret` matches `STORAGE_CLEANUP_SECRET ?? PUSH_HOOK_SECRET` (use `sameSecret` from
  `../push-dispatch/fcm.ts`), call `purge_due(50)` and `purgeAll` with an eraser that runs today's code: auth
  `deleteUser`, then the four buckets via the existing `purgeFolder`. The function must accept the cron call without
  a user JWT: deploy with `verify_jwt` unchanged only if the cron sends the service-role key as bearer; otherwise
  route the secret path before `withSupabase` (decide by reading `withSupabase({ auth: 'user' })` behaviour; record
  the choice as a ruling).
- [ ] **Step 4: Cron migration**: `private.poke_purge()` like `private.poke_cleanup()` in
  `20261201154510_media.sql` (pg_net POST to `<project>/functions/v1/delete-account` with `x-hook-secret`), and
  `cron.schedule('purge-deactivated', '27 3 * * *', $$ select private.poke_purge() $$)`; revoke from public/anon/authenticated.
- [ ] **Step 5: Run** `deno check supabase/functions/delete-account/index.ts && deno test supabase/functions/` and
  `supabase test db` — Expected: all pass.
- [ ] **Step 6: Commit** the four files: `git commit -m "delete-account deactivates; a daily job erases accounts after 15 days"`.

### Task 4: App — deactivated session, keep-account calls, error mapping

**Files:**
- Modify: `core/contracts/src/main/kotlin/com/talkora/core/contracts/Account.kt`, `.../contracts/Common.kt`
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/SupabaseAuthRepository.kt`, `.../data/Errors.kt`
- Create: `core/data/src/main/kotlin/com/talkora/core/data/SessionRules.kt`
- Create: `core/data/src/test/kotlin/com/talkora/core/data/SessionRulesTest.kt`
- Modify: `core/testing/src/main/kotlin/com/talkora/core/testing/InMemoryAccount.kt`

**Interfaces:**
- Consumes: RPCs `deactivation_status`, `reactivate`; errors `account_deactivated`, `requires_code`.
- Produces:
  - `SessionState.Deactivated(val email: String, val purgeAt: java.time.Instant, val codeSentTo: String?)`
  - `AppError.AccountDeactivated`, `AppError.CodeRequired` (`Errors.kt`: `"account_deactivated"`, `"requires_code"`).
  - `AuthRepository.keepAccount(): AppResult<Unit>` — calls `reactivate`; on `CodeRequired` sends the email code
    (existing `sendDeviceCode`) and sets `codeSentTo`; on success clears the deactivated state.
  - `AuthRepository.confirmKeepAccount(code: String): AppResult<Unit>` — `verifyEmailOtp(EMAIL)` then `reactivate`.
  - `AuthRepository.resendKeepAccountCode(): AppResult<Unit>`.
  - Interface defaults return `AppResult.Success(Unit)` so fakes compile; `InMemoryAuthRepository` gets a real
    deactivated flag for UI tests.
  - `internal fun sessionFor(state: AccountState, unverified: String?, deviceCode: String?, deactivated: Deactivation?): SessionState`
    in `SessionRules.kt`, with `internal data class Deactivation(val email: String, val purgeAt: Instant, val codeSentTo: String?)`.

- [ ] **Step 1: Write `SessionRulesTest`**: `a deactivated signed-in account routes to Deactivated` (SignedIn with a
  profile + deactivation → `Deactivated`), `deactivation wins over Ready and NeedsProfile`, `a pending device code still
  comes first` (deviceCode set + deactivation → `NeedsDeviceCode`), `signed out ignores a stale deactivation`
  (SignedOut + deactivation → `SignedOut`), `no deactivation keeps today's routing` (the four existing cases).
- [ ] **Step 2: Run** `./gradlew :core:data:testDebugUnitTest --tests '*SessionRulesTest'` — Expected: FAIL (unresolved).
- [ ] **Step 3: Implement** `sessionFor` (move today's `combine` body into it) and the repository: a
  `MutableStateFlow<Deactivation?>` filled by calling `deactivation_status` in the existing `account.state` collector
  in `init` (after `deviceCheck`) and whenever any call fails with `AccountDeactivated`; cleared on sign-out and on
  successful `keepAccount`/`confirmKeepAccount`.
- [ ] **Step 4: Run** `./gradlew :core:data:testDebugUnitTest :ui:testDebugUnitTest` — Expected: PASS.
- [ ] **Step 5: Commit** the listed files: `git commit -m "App: deactivated session and keep-account calls"`.

### Task 5: App — reactivation screen and new delete wording

**Files:**
- Create: `ui/src/main/kotlin/com/talkora/ui/auth/ReactivationScreen.kt`
- Modify: `ui/src/main/kotlin/com/talkora/ui/ChatApp.kt`, `ui/src/main/kotlin/com/talkora/ui/auth/AuthViewModel.kt`,
  `ui/src/main/kotlin/com/talkora/ui/profile/ProfileScreens.kt`
- Test: `ui/src/test/kotlin/com/talkora/ui/auth/ReactivationTest.kt`

**Interfaces:**
- Consumes: `SessionState.Deactivated`, `keepAccount`, `confirmKeepAccount`, `resendKeepAccountCode`, `signOut` (Task 4).
- Produces: `AuthViewModel.keepAccount()`, `confirmKeepAccount(code: String)`, `resendKeepAccountCode(onDone: (Boolean) -> Unit)`.

- [ ] **Step 1: Write `ReactivationTest`** (with `InMemoryAuthRepository` deactivated): `keep with a fresh code sign-in
  reactivates at once` (session → Ready), `keep without one asks for a code` (session → Deactivated with codeSentTo =
  the email), `a wrong code shows the code error and stays`, `the right code reactivates`, `not now signs out`.
- [ ] **Step 2: Run** `./gradlew :ui:testDebugUnitTest --tests '*ReactivationTest'` — Expected: FAIL.
- [ ] **Step 3: Implement**: `ChatApp` routes `Deactivated` with `codeSentTo == null` to `ReactivationScreen`
  (Global Constraints copy; date `d MMM yyyy`, phone's zone) and with `codeSentTo != null` to the existing
  `VerifyEmailScreen` (title "Keep your account", message "Enter the 6-digit code we sent to <email>.", verifyLabel
  "Keep my account", leaveLabel "Not now", `resendFlow = "device"`). Delete-account confirmation uses the Global
  Constraints sentence with the date 15 days from today; add `Deactivated` to the `displaySession` key mapping.
- [ ] **Step 4: Run** `./gradlew testDebugUnitTest :app:assembleRelease` — Expected: BUILD SUCCESSFUL, 0 failed.
- [ ] **Step 5: Commit** the listed files: `git commit -m "App: reactivation screen and grace-period delete wording"`.

### Task 6: Go live (owner's yes required) and release 2.9.0

- [ ] **Step 1:** Ask the owner; then apply v84, v85, v86 to the live project in order; check: `private.deactivations`
  exists, cron `purge-deactivated` scheduled, `select private.purge_due(10)` returns 0 rows, `get_advisors` shows no new
  security finding.
- [ ] **Step 2:** Deploy `delete-account` (CLI with `--yes`, placeholder `SIGNUP_HOOK_SECRET` in that shell only, as
  before); `verify_jwt` as decided in Task 3.
- [ ] **Step 3:** Phone check on the owner's phone with the **Test Account only** (never the owner's account): delete
  it → its username shows bare on the owner's phone; sign in to it → reactivation screen → code → restored.
- [ ] **Step 4:** Bump `app/build.gradle.kts` to `versionCode = 92`, `versionName = "2.9.0"`; full tests + release build;
  secret scan; commit; push; GitHub Release `v2.9.0` with both APKs and plain notes.
