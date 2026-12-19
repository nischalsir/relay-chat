# Stars to Join Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: superpowers:executing-plans (Native). Steps use checkbox syntax.

**Goal:** a channel or group owner sets a price in Stars; people pay it once to get in.

**Architecture:** the price sits on `private.conversations.join_stars`; payments in `private.join_payments`; people an admin
adds to a paid group wait in `private.group_invites`. One server function, `join_with_stars`, checks the price, moves the
Stars and adds the person in one transaction.

**Tech Stack:** Postgres (pgTAP), Kotlin/Compose.

**Spec:** docs/superpowers/specs/2026-12-19-stars-to-join-design.md

## Global Constraints

- Price 0 (free) to 10,000. Refund window 24 hours. Wallet rows are locked in user-id order, after the conversation row.
- Private functions `security definer set search_path = ''`; public ones `security invoker`; revoke, then grant to authenticated.
- Errors: `stars_needed`, `price_changed`, `owner_away`, `refund_short`, plus existing `insufficient_stars`, `slow_down`,
  `channel_full`, `group_full`, `not_owner`, `invalid_amount`, `channel_deleted`.

## Review Focus

- The same join sent twice, at once or after a lost answer: one payment.
- The price changes between seeing it and tapping Join: nothing is taken.
- A paid channel's pinned announcement must not be readable before joining.
- Everyone an admin adds is only invited: the group must not get an empty "something changed" event.
- Bonus Stars paid for joining stay bonus Stars, through a refund too.

### Task 1: Server
**Files:** supabase/migrations/20261219150000_relay_v95_stars_to_join.sql; supabase/tests/stars_to_join_test.sql
**Produces:** `set_join_stars(conversation_id uuid, stars int)`; `join_with_stars(conversation_id uuid, expected int, tx_id uuid)`
→ jsonb `{balance, paid}`; `get_join_settings(conversation_id uuid)` → jsonb `{price, owner, invites:[{id,username,name,avatar}]}`;
`my_group_invites()` → conversation_id, title, members, price, invited_by, created_at;
`remove_group_invite(conversation_id uuid, user_id uuid)` (myself, or an admin for anyone);
`search_channels_v3(words text)` = v2 plus `price`; `get_channel_page` gains `price` (mine to pay) and `join_stars` (as set);
`relay_admin_channel_deletions` gains `paid`.
- [ ] Failing pgTAP test, migration, pass, full suite shows only the baseline failures, commit

### Task 2: Data layer
**Files:** core/contracts Channels.kt, Groups.kt, Wallet.kt; core/data ChatRemote.kt, SupabaseChannelRepository.kt,
SupabaseGroupRepository.kt, SupabaseWalletRepository.kt, Errors.kt; test StarsToJoinTest.kt
**Produces:** `ChannelInfo.price: Int`, `ChannelPage.joinStars: Int`, `ChannelDeletion.paid: Int`;
`GroupInvite(id, title, members, price, invitedBy)`; `JoinSettings(price, owner, invited: List<Profile>)`;
`ChannelRepository.setJoinStars(id, stars)`, `join(id, price, txId)`; `GroupRepository.joinSettings(id)`,
`setJoinStars(id, stars)`, `invites()`, `join(id, price, txId)`, `removeInvite(id, user?)`;
`StarTxKind.JOIN_PAID, JOIN_EARNED, JOIN_REFUND`.
- [ ] Failing tests, implement, pass, commit

### Task 3: Screens
**Files:** new ui chats/JoinWithStars.kt (dialog, price row, invite cards, GroupInvitesViewModel); ChannelScreens.kt,
ChannelPage.kt, GroupScreens.kt, ChatApp.kt, WalletScreen.kt, TalkoraFormatting.kt; tests JoinWithStarsTest.kt
- [ ] Failing tests: one tx id per attempt, kept across a retry; `price_changed` reloads and shows the new price; declining
  removes the card; price text "Free" / "1 Star" / "50 Stars"
- [ ] Implement, all tests and release build pass, commit

### Task 4: Relay AI
**Files:** supabase/functions/relay-ai/guide.ts, guide_test.ts
- [ ] 'charge stars to join': 'Stars to join', 'Edit page', 'Group info', '24 hours'; pass; commit

## Closing

Full database suite, Deno, unit tests, release build, self-review; ask before going live; emulator and phone check.
