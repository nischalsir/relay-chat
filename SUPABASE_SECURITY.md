# Supabase Security

Status: proposed. No policy is written or deployed. Replaces `FIREBASE_SECURITY.md`.

## 1. Principles

1. Deny by default. Every allow has a test and a matching deny test.
2. Reads by RLS; writes by functions that check `auth.uid()`, membership and limits.
3. The app holds only the **publishable** key. Secret keys stay in Edge Functions. Legacy `anon` and
   `service_role` keys are deprecated from early 2027, so they are not used.
   [Source](https://supabase.com/docs/guides/api/api-keys)
4. Notifications are sent only by the server.

## 2. Database access

`anon` gets nothing. `authenticated` gets:

| Table | Select | Write |
|---|---|---|
| `profiles` | Own row, people sharing a conversation; search through a function | Functions |
| `user_settings`, `devices`, `blocks`, `hidden_messages` | Own rows | Functions |
| `last_seen` | Own, and people sharing a conversation unless blocked | Functions |
| `conversations` | Members | Functions |
| `conversation_members` | Own row; others' membership through functions | Functions |
| `messages`, `message_reactions` | Members | Functions |
| `calls`, `call_signals` | Caller and callee | Functions |
| `reports`, `private.*` | None | Functions |

Rules for writing it:

- Policies use `to authenticated` **and** an ownership or membership test, with `(select auth.uid())`.
- Membership tests use one `private.is_member()` helper, which avoids recursive RLS.
- Never authorize from `user_metadata`; users can edit it.
- Views use `security_invoker = true`.
- `SECURITY DEFINER` functions live only in `private`, set `search_path = ''`, check the caller, and have
  `EXECUTE` revoked from `public` and granted deliberately.

## 3. Realtime

Private channels only, with "Allow public access" off. Permissions are cached until the token refreshes, so
broadcasts carry IDs rather than content (see ARCHITECTURE.md section 6).

A member can forge a `typing` event in their own conversation. Harmless in one-to-one; revisit for groups.

## 4. Storage

- `chat-media` read: members of the conversation in the path.
- `chat-media` create: members, only in their own user folder, with bucket size and type limits.
- No update or delete policies for clients.
- `avatars`: signed-in read, owner create.

Declared file types are not proof of content. Received files open only in Android viewers.

## 5. Authentication

- Email and password, email confirmation on, minimum 10 characters.
- Confirmation and reset use **6-digit codes typed in the app**, which avoids link hijacking and needing a
  web domain. This needs a customised email template, which on the Free plan needs custom SMTP.
  [Source](https://supabase.com/changelog/46599-changes-to-email-template-customisation-on-free-tier)
- Reset does not reveal whether an email is registered. Sign-up hides it too (tested), provided SMS confirmation is on.
- Tokens are stored in the app's private storage, encrypted with an Android Keystore key, and excluded from
  backup.
- Sign-out is `local` by default; "sign out everywhere" uses `global`. An access token already issued
  stays valid until it expires, so expiry is set to 30 minutes.
- Deleting a user does not end existing tokens, so `delete-account` revokes sessions first.
- `open_direct_conversation`, `send_message` and `start_call` require a confirmed email.

## 6. Abuse limits (enforced in the database, proposed)

| Action | Limit per user |
|---|---|
| `send_message` | 20 / 10 s |
| `search_users` | 30 / min |
| `open_direct_conversation`, new person | 20 / hour |
| `start_call` | 10 / min |
| `ice-servers` | 20 / hour |
| `claim_username` | 5 / day |

Unlike direct Firestore writes, these really block the request. Supabase Auth adds its own limits by IP.
Uploads have no per-user rate limit; bucket limits and daily cleanup bound the cost.

**No App Check.** Firebase App Check does not protect Supabase. The publishable key can be extracted from
any app, so RLS is the boundary. Play Integrity could be verified in Edge Functions later if needed.

## 7. Server secrets

| Secret | Where |
|---|---|
| Supabase secret key | Provided to Edge Functions |
| FCM service account | Edge Function secret |
| TURN key | Edge Function secret |
| Push hook secret | Vault and Edge Function secret |

**FCM service account.** A dedicated account with only the Firebase Cloud Messaging API Admin role, not
the default Firebase Admin SDK account. Creating this key needs the owner's approval. It never enters
the app or Git.

**The database must not call Edge Functions with the main secret key:** pg_net writes request headers to a
table that any role able to log in to the database can read while queued
([source](https://supabase.com/docs/guides/functions/schedule-functions)). A separate random hook secret is
used, which can only trigger `push-dispatch` or `cleanup-storage`.

`google-services.json` holds identifiers, not secrets, but is kept out of Git; restrict its API key by
package and signing certificate.

## 8. Errors and logs

Functions return fixed codes. Logs never contain message text, emails, FIDs, SDP or TURN credentials.

## 9. Encryption: what is and is not true

- In transit and at rest: yes, by the platform.
- **Messages and files are not end-to-end encrypted.** Anyone with admin access to the Supabase project can
  read them. Notification previews also pass through Google.
- Call media is encrypted between devices with DTLS-SRTP, including through TURN, but key fingerprints travel
  through our server. Do not describe calls as verified end-to-end encrypted.

If end-to-end encryption is wanted, it is a separate design on an established protocol. Decide before
launch.

## 10. Release checks

`supabase db advisors` clean; pgTAP deny tests pass; no secret in Git history; APK scanned for secret keys;
public Realtime access off; buckets private; custom SMTP working.
