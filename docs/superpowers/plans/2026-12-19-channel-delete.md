# Channel Delete Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: superpowers:executing-plans (Native). Steps use checkbox syntax.

**Goal:** a channel's owner asks to delete it; it shows as deleted until a Relay admin approves or turns it down.

**Architecture:** one table `private.channel_deletions`; a channel is on hold while it has a pending row
(`private.channel_held`). Existing channel functions are patched to respect the hold. The app reads `held`/`owner` from
`get_channel_page`.

**Tech Stack:** Postgres (pgTAP), Deno edge function, Kotlin/Compose.

**Spec:** docs/superpowers/specs/2026-12-19-channel-delete-design.md

## Global Constraints

- Private functions `security definer set search_path = ''`; public ones `security invoker`; revoke from public, anon,
  authenticated, then grant. Patched live functions raise if nothing changed.
- Errors: `channel_deleted`, `not_owner`, `already_asked`, `not_found`, `already_decided`, `own_application`.

## Review Focus

- A countdown due on a held channel must not stop other channels' countdowns.
- The owner's account is gone while the request waits: an admin can still decide.
- Approving removes the chat from open apps, not only after a restart.
- A scheduled post for a held channel fails on its own, not the whole run.
- The channel is deleted while its page is open.

### Task 1: Server
**Files:** supabase/migrations/20261219100000_relay_v94_channel_delete.sql; supabase/tests/channel_delete_test.sql
**Produces:** `request_channel_deletion(conversation_id uuid, reason text)`, `cancel_channel_deletion(conversation_id uuid)`,
`relay_admin_channel_deletions()` → id, channel_id, title, user_id, username, display_name, avatar_path, followers, posts,
reason, created_at; `relay_admin_decide_channel_deletion(request_id uuid, approve boolean, reason text)`;
`get_channel_page` gains `held`, `owner`; `channel_files_to_remove(batch int)` → bucket, path (service_role).
- [ ] Write the pgTAP test; run it; expected FAIL (function does not exist)
- [ ] Write the migration; run it; expected PASS; run the full suite; expected only the baseline failures
- [ ] Commit

### Task 2: Cleanup
**Files:** supabase/functions/storage-cleanup/{cleanup.ts,index.ts,cleanup_test.ts}
**Produces:** `channelFiles(rows: {bucket, path}[]): { avatars: string[]; covers: string[] }`, only
`channels/<uuid>/<uuid>.webp`.
- [ ] Failing Deno test, implement, pass, commit

### Task 3: App
**Files:** core/contracts Channels.kt; core/data ChatRemote.kt, SupabaseChannelRepository.kt, Errors.kt; ui ChannelPage.kt,
ChannelScreens.kt, ConversationScreen.kt, ChatApp.kt, TalkoraFormatting.kt; tests ChannelDeletionTest (data),
ChannelPageViewModelTest, ChannelReviewViewModelTest (ui)
**Produces:** `ChannelPage.held`, `ChannelPage.owner`; `ChannelDeletion`; repository `requestDeletion(id, reason)`,
`cancelDeletion(id)`, `deletions()`, `decideDeletion(request, approve, reason)`.
- [ ] Failing tests: the page parses held/owner; asking reloads the page; a refused ask shows an error; deciding removes the card
- [ ] Implement; tests pass; `testDebugUnitTest assembleRelease` passes; commit

### Task 4: Relay AI
**Files:** supabase/functions/relay-ai/guide.ts, guide_test.ts
- [ ] Failing test for 'delete a channel': 'Delete channel', 'Keep channel'; add the line; pass; commit

## Closing

Full database suite, Deno, unit tests, release build, self-review, then live: v94, storage-cleanup, relay-ai; emulator check.
