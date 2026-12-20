# Relay official account — plan

> **Changed on 20 December 2026:** Verified is no longer paid. People get it by watching ads or inviting friends, or a
> Relay admin gives it. Stars, the wallet, eSewa, receipts, gifts and prices to join are closed (v99). Parts below that
> describe payments are history. See `docs/superpowers/specs/2026-12-20-verified-by-ads-design.md`.

Relay is the app's own account: announcements, support, FAQ answers and paid account verification, inside the
normal chat screen. This file is the plan and the record of how it is built.

## What exists and what Relay reuses

| Piece | Today | Relay uses it for |
|---|---|---|
| Accounts | `auth.users` + `public.profiles`, trigger `on_auth_user_created` | Relay is a real user row that can never sign in (no password, banned forever). New users get Relay in the same trigger. |
| Friends | `private.friends` (a < b), friends tab reads `get_friends` | Everyone is friends with Relay. Unfriending or blocking Relay is refused server-side. |
| Chats | `private.conversations` type `direct`, messages through security-definer functions only | Each person's Relay chat is an ordinary direct chat, so old app versions show it too. |
| Encryption | Signal protocol per device (`private.e2e_devices`). A direct chat with someone who has no keys falls back to plain messages (old and new apps). | Relay has no keys, so the Relay chat is **not end-to-end encrypted, by design and labelled in the chat**. Nothing else changes: other chats, groups and stories stay encrypted. The server can never read other chats. |
| Server-written messages | `notice` type (group changes, disappearing timer) | New type `relay` for Relay's messages, with a JSON payload (kind: auto / admin / announcement / system / verification). Old apps show its plain `text` fallback, because an unknown type shows as text. |
| Push | `push_outbox` + `push-dispatch` function | Relay messages push like any message, filtered by the person's Relay notification choices. |
| Scheduling | `pg_cron` jobs (`send_due` etc.) | Scheduled announcements, waiting-message updates, release checks. |
| Rate limits | `private.check_rate` | Relay commands, receipt uploads, tickets. |
| Reports | `private.reports` | Reports sent through Relay land there too. |
| Storage | Supabase Storage buckets `avatars`, `chat-media`. Chat media is deleted after delivery. | New bucket `relay-receipts` (private: owner uploads, admins read; never auto-deleted) and `relay-files` (eSewa QR, announcement images; signed-in users read, admins write). |

## Trust model

- Messages **to** Relay are readable by the server and by Relay admins. The Relay chat says so in a banner, and the
  privacy page says so. That is what makes automation and support possible without touching anyone's private chats.
- Messages **from** Relay are written only by security-definer functions. `sender_id = relay`, and no user, even an
  admin, can insert as Relay except through the admin functions, which record who wrote it.
- Authenticity: a message counts as official only if `type = 'relay'` **and** the sender is the Relay account. The app
  draws the official badge only from that server-set data, never from message text.
- Badges (`verified`, `official`) live in columns that only security-definer functions write. Users cannot update
  `profiles` directly; that was already the case.
- Impersonation: usernames and display names that read as "relay" (letters only, after folding look-alike characters)
  are refused for everyone but Relay. Reserved: relay, official, admin, support, moderator, system, and variants.

## Admin roles

- `private.relay_admins (user_id, role owner|admin, added_by, added_at)`. Every admin function begins with
  `private.require_relay_admin()`, which checks `auth.uid()` server-side. The app hides admin screens for others, but
  that is only convenience.
- The first owner is added once by a live SQL statement, never in a migration or the repo. Passwords stay in normal
  Supabase sign-in, set by the owner.

## Data (private schema, RLS on, reached only through functions)

- `relay_settings`: one row of JSON settings (fee, currency, requirements, eSewa QR path, payment note, waiting minutes,
  auto-reply texts, feature switches, GitHub repo and switch).
- `relay_threads`: one per user. Mode auto or admin, needs-attention flag, assigned admin, resolved time.
- `relay_verification_requests`: status `awaiting_payment` → `pending` → `approved` / `rejected` /
  `needs_more`. At most one open request per user (partial unique index).
- `relay_receipts`: storage path, file hash (Storage eTag), transaction id, amount, note. Unique on hash and on
  transaction id, so the same receipt can't be used twice.
- `relay_audit`: every admin action and every status change, append-only.
- `relay_faq` (+ categories): question, answer, keywords, published flag; searched with `pg_trgm` similarity plus
  keywords.
- `relay_announcements` + `relay_deliveries (announcement, user)` unique, so nothing is sent twice. Audience: all,
  verified, unverified, or listed users. Can be scheduled, pinned, archived or edited (edits update the delivered copies).
- `relay_tickets`: number, user, kind (help, report, bug, feedback), status, admin replies.
- `relay_release_events`: GitHub release id, unique, so a release is announced once.
- `relay_prefs`: per-user push choices for announcements, updates, tips.

## Automation (runs in the database, no outside service)

A trigger on a user's message in their Relay chat:
1. Thread in admin mode → mark it as needing attention; no auto-reply.
2. Commands and quick replies (`verify`, `status`, `help`, `ticket`, `report`, `feedback`) → the matching flow.
3. Otherwise search the FAQ. A confident match answers it, with a "Did that help?" and suggestions. No match → a
   ticket in the admin inbox and an honest "a person will reply" message.

There's no AI model: answers come only from admin-approved FAQ text, so Relay can't invent payment details, statuses
or policies.

## App

- Relay row in Friends and Chats, with the official badge and a special profile (no call buttons, can't be removed).
- Relay chat: banner (official account, not end-to-end encrypted), message cards for announcements, verification steps
  (fee, requirements, QR, Upload receipt), receipt preview and status, approval and rejection, with "Automatic reply" or
  "From the Relay team" labels.
- Verified badge next to names in profiles, chat headers, friends and chat lists.
- Admin area (Profile → Relay admin, shown only when the server says so): Overview, Verification, Inbox, Announcements,
  FAQ, Settings.

## Phases and releases

1. Inspection and this plan.
2. Relay identity, friend and chat for everyone, protection (server + app). Release.
3. Admin roles and the admin area shell.
4. Verification end to end, badges.
5. FAQ automation, tickets, takeover.
6. Announcements, scheduling, media, GitHub releases.
7. Polish. 8. Tests: database tests (SQL, run on the local stack), instrumented multi-user tests on the emulator,
   regression run of the existing messaging tests.
