# Account deletion with a 15-day grace period — design

Date: 2026-12-17. Status: agreed in conversation (approach A); written for the owner to approve.

## Intent

Today "Delete account" erases the account at once. The owner wants Instagram's behaviour: deleting first
**deactivates** the account for 15 days, and signing in during that time shows a **reactivation screen** where an
emailed code brings everything back. After 15 days the account is erased exactly as today.

Why (my reading, not contradicted): protect people from deleting by mistake or in a bad moment.

## Goals

- Deleting deactivates now and erases on day 15.
- While deactivated, everyone else sees the account as **username only**: no display name, photo, bio, cover,
  social links or profile song. (Owner's words: "shows like deactivated account username shows like username only.")
- Signing in to a deactivated account (password, new-phone code, or passkey) lands on a reactivation screen, never in
  the app. **Keep my account** → 6-digit code by email → enter it → account fully restored and signed in.
- Enforced on the server: a deactivated account can do nothing but ask its status and reactivate, even from a modified
  or old app.

## Non-goals

- No "Deactivated" label in chats or anywhere else (the owner chose plain A, not "A with the chat note").
- No change to what day-15 erasure deletes; it is today's deletion, run later.
- No separate "deactivate without deleting" option in Settings.

## Anti-goals (a failure even if it works)

- The old name or photo still visible to friends during the 15 days.
- A deactivated account still able to send, call, gift, or appear in search.
- Reactivation possible without the emailed code (or an equally fresh code sign-in).
- Data lost on reactivation.

## Approaches considered

- **A. Hide the profile at its source (chosen).** On deactivation the server copies the showable profile fields into a
  locked holding table and blanks them on the profile, leaving the username as both name and handle. All ~45 server
  functions that show other people's names and photos then show username only with no change to each. Reactivation
  copies the fields back.
- **B. Mark the account and teach each function to mask it.** About four times the work; any missed function leaks the
  name or photo; every future function must remember the rule. Rejected.

## Design

### Database (one migration, `relay_v84_account_grace_period`)

- `private.deactivations(user_id uuid primary key references auth.users on delete cascade, requested_at timestamptz,
  purge_at timestamptz, held jsonb)`. No client access (RLS on, no policies).
- `held` keeps: `display_name, bio, avatar_path, cover_path, social_links, profile_song, card_public, name_style,
  verified_at, verified_until`. On deactivation those columns are set to: `display_name = username`, the rest null /
  defaults (`card_public = false`). Username and accent stay. (My call: the verified badge is hidden too, since the
  owner asked for "username only"; reactivation restores it, with the paid period's end date unchanged.)
- Scheduled messages friends already queued to the person (`send_due`) still go out; my call, as they are erased with
  the account on day 15 anyway.
- `private.deactivate(uid)` (service role only): insert the row with `purge_at = now() + interval '15 days'`, move the
  fields, delete the user's push tokens, and send the same "friends changed" broadcast hint a friendship change sends
  to each friend, so their phones refetch and drop the cached name and photo.
- `private.require_user()` raises `account_deactivated` when the caller has a deactivations row. This is the single
  gate: every user RPC already calls it.
- Two RPCs that skip that gate (public wrappers as usual):
  - `deactivation_status()` → `{ deactivated: bool, purge_at }` for the caller.
  - `reactivate()` → requires a JWT `amr` entry of method `otp` (or `email`) no older than 10 minutes, the same rule
    `delete-account` uses for deletion; restores `held`, deletes the row, sends the friends hint. Error
    `requires_code` otherwise.
- Other people acting on a deactivated account get `account_deactivated`: `open_direct_conversation`, the direct
  `send_*` paths, `add_friend`, `start_call`, `send_star_gift`, `send_star_gift_v2`. Group chats keep working; the
  person shows as their username there.
- `search_users` and `match_contacts` leave deactivated accounts out. The username stays reserved (the profile row
  remains).

### Server function `delete-account`

- User request (same fresh-sign-in rule as today): call `private.deactivate`, sign the user out everywhere, return
  `{ ok: true, purgeAt }`. No auth deletion, no storage purge at this point.
- Purge mode: a request carrying the cron secret (the `STORAGE_CLEANUP_SECRET` pattern, falling back to
  `PUSH_HOOK_SECRET`) erases every account whose `purge_at` has passed, using today's code path (auth user delete,
  then the four storage buckets). Idempotent; a failed account is retried the next day.
- A daily pg_cron job `purge-deactivated` (03:27) calls purge mode through pg_net.

### App

- After any successful sign-in (password, new-phone code, passkey) and on app start with a saved session, the app asks
  `deactivation_status()`. Any server error `account_deactivated` also routes there.
- Reactivation screen (style of the existing sign-in screens):

  ```
          Your account is scheduled
              for deletion
   It will be deleted on 2 Jan 2027.
   Keep it to get everything back.

        [ Keep my account ]
              Not now
  ```

  - **Keep my account**: if this sign-in already used an emailed code in the last 10 minutes (new-phone check or code
    sign-in), reactivate straight away. Otherwise email a 6-digit code (the existing new-phone code sender) and show
    the existing code-entry screen; on success call `reactivate()` and open the app.
  - **Not now**: sign out; the deletion stays on.
- Delete-account confirmation text: "Your account will be deactivated now and deleted on <date>. Sign in before then
  to keep it." After confirming, the app signs out as today.

### Release

Server first (migration, function, cron), then app version 2.9.0 through GitHub as usual.

## Constraints

- Live database and Cloudflare/Supabase changes are applied only after the owner says yes.
- Releases go to GitHub with the APK; secret scan before each push.
- Tests: SQL behaviour through the existing device-level messaging tests against the test project, Deno tests for the
  function, unit tests for the app's routing.

## Known limits (accepted)

- Phones on 2.8.x have no reactivation screen: signing in to a deactivated account there shows errors until they
  update. Deleting from 2.8.x already gets the new grace period.
- Photos cached on a friend's phone may show until that phone receives the friends hint and refetches.
- Signing up again with the same email during the 15 days is refused the same way as any existing account
  ("sign in instead").

## Left to the builder

- Exact list of direct-target functions to guard, after reading each `send_*`.
- Where the status check sits in the sign-in flow code, and screen copy polish.
- Test layout.
