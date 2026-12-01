# Auth and Profiles Implementation Plan

> **For agentic workers:** use superpowers:executing-plans. Steps use checkbox (`- [ ]`) syntax.

**Goal:** Real registration, sign-in, reset, profiles, search, blocking and settings on local Supabase.

**Architecture:** Tables are read under RLS and written through `public` invoker functions that call
`private` definer functions. `:core:data` implements the contracts with supabase-kt and is bound in `:app`
for debug and release only.

**Tech Stack:** Postgres 17, pgTAP, supabase-kt 3.9.0, Ktor 3.6.2 (OkHttp), Kotlin 2.4.21, Hilt 2.60.1.

**Spec:** `ARCHITECTURE.md`, `SUPABASE_SCHEMA.md`, `SUPABASE_SECURITY.md`, `API_CONTRACTS.md`.

**Execution:** native, in `C:\dev\talkora-backend` on `phase-2/auth-profiles`. The owner approved the design
and asked to begin on 2026-12-01.

## Global Constraints

- Publishable key only in the app. `anon` gets no table or function access.
- Passwords at least 10 characters; email confirmation on; 6-digit codes; token expiry 1800 s.
- Username `^[a-z0-9_]{3,20}$`; display name 1-50; bio 0-160; search prefix at least 3.
- Limits: `search_users` 30/min; `claim_username` 5/day.
- Definer functions live in `private`, set `search_path = ''`, and check `auth.uid()`.
- Server errors are fixed codes in the exception message, such as `username_taken`.
- Antigravity's folder and branch are not touched.

## Review Focus

1. Reset code verified but new password rejected: the user must not end up signed in. (Task 3)
2. Username in capitals or with spaces: normalised or rejected, never two variants of one name. (Task 1)
3. Search prefix containing `%` or `_`: matched literally, not as a wildcard. (Task 1)
4. Unconfirmed account holding a token: refused by every function. (Task 1)
5. No network at start with a saved session: stays signed in rather than falling to sign-in. (Task 3)

### Task 1: Database

**Files:** create with `supabase migration new accounts`; test `supabase/tests/accounts_test.sql`.

**Produces:** `claim_username(text)`, `update_profile(text, text)`, `set_avatar(text)`, `get_profile(uuid)`,
`search_users(text)`, `block_user(uuid)`, `unblock_user(uuid)`, `get_blocked()`, `report_user(uuid, text)`,
`update_settings(bool x5)`; tables `profiles`, `user_settings`, `blocks`; bucket `avatars`.

- [ ] Write pgTAP tests: allow and deny for each table and function, plus Review Focus 2, 3 and 4.
- [ ] Run `supabase test db`; expect failure (functions missing).
- [ ] Write the migration; `supabase db reset`; tests pass; `supabase db advisors` clean.
- [ ] Commit.

### Task 2: Auth configuration

**Files:** `supabase/config.jsonc`, `supabase/templates/confirmation.html`, `recovery.html`.

- [ ] Set the constrained values; templates show `{{ .Token }}` and no link.
- [ ] Verify by script: sign up, read the code from the local mailbox, confirm, sign in; a 9-character password
      and a wrong code are rejected.
- [ ] Commit.

### Task 3: `:core:data` auth, profile, settings

**Files:** `core/data/build.gradle.kts`, `SupabaseModule.kt`, `Errors.kt`, `SecureStore.kt`,
`SupabaseAuthRepository.kt`, `SupabaseProfileRepository.kt`, `SupabaseSettingsRepository.kt`; JVM integration
tests against the local stack; Android test for `SecureStore`.

**Consumes:** Task 1 functions; contracts v0.3. **Produces:** contract implementations bound by Hilt.

- [ ] Write the integration tests (register to Ready; wrong password; reset; Review Focus 1 and 5; search;
      block; settings); see them fail.
- [ ] Implement; tests pass. Bind in `:app` debug and release. Build all variants.
- [ ] Commit.

### Task 4: Account deletion and photos

**Files:** `supabase/functions/delete-account`, `setPhoto` in the profile repository.

- [ ] Deletion test: old sign-in refused; recent one removes user and files, and the old token stops working.
- [ ] Photo test on an emulator: picks an image, stores a WebP of at most 512 px, replaces the old path.
- [ ] Commit.
