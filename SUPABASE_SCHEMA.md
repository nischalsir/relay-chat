# Supabase Schema

Status: proposed. No migration exists. Replaces `FIREBASE_SCHEMA.md`.

Conventions: `text` with checks, `timestamptz`, every foreign key indexed, RLS on every table, explicit
grants. New tables are **not** exposed to the Data API without a grant
([source](https://supabase.com/changelog/45329-breaking-change-tables-not-exposed-to-data-and-graphql-api-automatically)).

## 1. Schemas

| Schema | Contents | Reachable by the app |
|---|---|---|
| `public` | Tables the app may read, and thin `SECURITY INVOKER` functions | Yes, under RLS |
| `private` | Privileged functions, push outbox, rate limits | Not exposed to the Data API |

The app **reads** tables under RLS and **writes** through functions. The public function calls a private
`SECURITY DEFINER` one, which checks `auth.uid()` itself and sets an empty `search_path`.

## 2. Tables

### `profiles`
`id uuid` PK -> `auth.users` (cascade), `username` (lowercase `^[a-z0-9_]{3,20}$`, unique, null until
claimed), `display_name` (1-50), `bio` (0-160), `avatar_path`, `created_at`, `updated_at`. No email.

### `user_settings`
`user_id` PK, `notify_messages`, `notify_calls`, `show_preview`, `share_last_seen`,
`share_read_receipts`.

### `last_seen`
`user_id` PK, `at`. Written by `touch_last_seen()`; not written when `share_last_seen` is off.

### `devices`
`fid text` PK, `user_id`, `model`, `app_version`, `notifications_enabled`, `updated_at`. Registering an FID
moves it to the current user, so a shared phone cannot receive the previous user's messages.

### `blocks`
PK (`blocker_id`, `blocked_id`), `created_at`; not self.

### `conversations`
`id uuid` PK, `type` (`direct` | `group`), `direct_key` (unique; `smallerUuid:largerUuid` for direct),
`title`, `photo_path`, `created_by`, `created_at`, `change_counter bigint`, `last_message_id`,
`last_message_at`.

### `conversation_members`
PK (`conversation_id`, `user_id`), `role`, `joined_at`, `last_delivered_seq`, `last_read_seq`,
`shared_read_seq`, `pinned`, `archived`, `muted_until`. Index (`user_id`, `conversation_id`).

`last_read_seq` drives the member's own unread count. `shared_read_seq` is what others see and does not
advance when read receipts are off. Others read receipts through `get_receipts`, so a member's private
columns (pinned, muted, `last_read_seq`) are visible only to them.

### `messages`
| Column | Notes |
|---|---|
| `id uuid` | PK, chosen by the client (time-ordered UUIDv7) |
| `conversation_id` | |
| `seq bigint` | Order within the conversation; unique with `conversation_id` |
| `change_seq bigint` | Raised on every change |
| `sender_id` | Null after account deletion |
| `type` | `text`, `image`, `video`, `file`, `voice`, `call`, `system`; last two server-only |
| `text` | 0-4000 |
| `media jsonb` | `path`, `thumb_path`, `mime_type`, `size_bytes`, `file_name`, `width`, `height`, `duration_ms`, `waveform` |
| `reply_to_id` | Same conversation |
| `forwarded`, `sent_at`, `edited_at`, `deleted_at` | |

Indexes: unique (`conversation_id`, `seq`), (`conversation_id`, `change_seq`), (`sender_id`), and a
partial index on media types for the gallery. No file bytes in the database.

### `message_reactions`
PK (`message_id`, `user_id`), `emoji`. A change raises the parent's `change_seq`.

### `hidden_messages`
PK (`user_id`, `message_id`): "delete for me".

### `calls`
`id`, `type`, `conversation_id`, `caller_id`, `callee_id`, `state`, `created_at`, `ring_expires_at`,
`answered_at`, `ended_at`, `end_reason`, `caller_fid`, `answered_fid`. Partial indexes on live calls for
busy checks.

### `call_signals`
`id bigint`, `call_id`, `from_user`, `kind` (`offer`, `answer`, `candidate`, `restart`), `payload jsonb`
(size-limited), `created_at`. Stored so a late or reconnecting device can catch up. Removed after a day.

### `reports`
Reporter, reported user, optional message, reason. Insert through a function; no reads.

### `private.push_outbox`
`id`, `kind`, `recipient_id`, `payload`, `dedupe_key` unique, `attempts`, `not_before`, `sent_at`.

### `private.rate_events`
`user_id`, `action`, `at`.

## 3. Functions the app calls

| Function | Purpose |
|---|---|
| `claim_username`, `update_profile`, `search_users` | Profile; search by prefix, min 3 characters |
| `open_direct_conversation` | Create or return; verified email and block checks |
| `get_inbox` | Chat list: last message, unread (capped at 100), own state |
| `send_message` | Membership, block, rate, size, path checks; repeat-safe |
| `edit_message`, `delete_message`, `set_reaction`, `hide_message` | 24 h edit window; delete clears content |
| `sync_messages(conversation, after_change_seq, limit)` | Catch-up |
| `page_messages(conversation, before_seq, limit)` | History, 50 at a time |
| `mark_delivered`, `mark_read`, `get_receipts` | Watermarks, forward only |
| `set_conversation_state` | Pin, archive, mute |
| `register_device`, `unregister_device`, `touch_last_seen` | Devices and presence |
| `start_call`, `accept_call`, `decline_call`, `end_call`, `send_signal` | Calls |
| `block_user`, `unblock_user`, `report_user` | Safety |
| `backup_set_pin`, `backup_info`, `backup_unlock`, `backup_upload`, `backup_file`, `backup_delete` | Chat backup (`private.backups`: salt, bcrypt of the PIN proof, server share, wrapped key, tries). `backup_unlock` returns the share only for the right proof; the 10th wrong try in a row deletes the backup. `backup_saved` is service-role only |

Unread = messages with `seq > last_read_seq` not sent by the user and not deleted. Sending does not mark
older messages read, so messages queued offline cannot produce a false read receipt.

## 4. Edge Functions

| Name | Caller | Purpose |
|---|---|---|
| `push-dispatch` | Database | Claim outbox rows (`for update skip locked`) and send to FCM |
| `ice-servers` | User | Short-lived TURN credentials for a live call |
| `forward-media` | User | Copy a file after checking both memberships |
| `delete-account` | User, recent sign-in | Remove files, revoke sessions, delete the user |
| `media-link` | User | 5-minute Cloudflare R2 links for chat files: `upload` (after `allow_upload`; the link is signed for the exact size and refuses to replace a file), `done` (checks the file arrived, then `upload_done`), `download` (after `allow_download`; or `legacy` for older files still in Supabase Storage; 410 once gone) |
| `chat-backup` | User | 10-minute R2 links for the encrypted chat backup (`backups/<user>/<id>`): `upload` (after `backup_upload`, signed for the exact size), `saved` (checks the file arrived, then `backup_saved` replaces the old one), `download` |
| `signup-check` | Auth hook (Before User Created) | Checks the Cloudflare Turnstile token in the sign-up's `user_metadata.turnstile` (action `signup`, hostname of the site); refuses with 400 `human_check_failed`, or 503 if Cloudflare can't be reached. Secrets `TURNSTILE_SECRET`, `SIGNUP_HOOK_SECRET` |
| `storage-cleanup` | Schedule | Delete queued files (`private.file_deletions`) from R2 or Supabase Storage, and uploads never sent after 24 h |

Supabase Storage files are deleted through the Storage API, never SQL, which would orphan them
([source](https://supabase.com/docs/guides/storage/management/delete-objects)). R2 keys are Edge Function
secrets (`R2_*`) only; the app never sees them.

## 5. Scheduled jobs (pg_cron)

Expire ringing calls (every 5 s), sweep the push outbox (every 30 s), prune devices unseen for 30 days,
old signals, rate events and sent pushes (daily), storage cleanup (daily). Cron supports per-second jobs
([source](https://supabase.com/docs/guides/cron)).

## 6. Realtime (private channels only; public access off)

| Topic | Receive | Client may send |
|---|---|---|
| `conversation:{id}` | Members | `typing` broadcast |
| `user:{id}` | That user | Nothing |
| `call:{id}` | Caller and callee | Nothing; signals go through `send_signal` |
| `presence:{id}` | That user and people sharing a conversation, unless blocked | That user tracks presence |

Triggers send hints with `realtime.send()`. Nothing is created in the locked `realtime` schema; policies on
`realtime.messages` are allowed. Presence is limited to 5 calls per client per 30 s and 100 channels per
connection, so the app subscribes only to people on screen.

## 7. Storage (private buckets)

| Bucket | Path | Limit |
|---|---|---|
| `avatars` | `{user}/{uuid}.webp` | 5 MB |
| `chat-media` | Files from before 0.15.0 only; read-only, emptied as they expire | |

Since 0.15.0 chat files (photos, videos, voice, documents, link preview pictures) are in the private Cloudflare R2
bucket `relay-media-apac` (Asia-Pacific; moved from `relay-chat-media` in eastern North America on 2026-12-03 (that bucket is deleted), which made
uploads from Nepal about 4 times faster), at `{conversation}/{user}/{message}/{file}`, 50 MB each. `private.uploads` records each
upload (`done` once its size is confirmed); where a file lives is decided by whether it has an uploads row.

A file leaves R2 once every receiving phone has it (`media_received`; recipients are recorded from the message's
envelopes at send time in `private.media_recipients`; plain messages count one phone per member), when the message
is unsent or deleted, or 30 days after sending (`expire_files`, daily). The small preview picture of a delivered photo
or video stays until 30 days or unsend, for the media gallery, forwarding, and phones added later. `messages.files_gone_at` marks it; phones
that never got it show Expired. Receipts lock the message row, so the last of several phones always retires it.
Original file names live in `media.file_name`, not the path.
