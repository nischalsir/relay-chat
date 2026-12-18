# Account switcher and admin mode (project 1 of 3)

## Intent

The owner runs Relay from the same sign-in they chat with. Today the admin tools are one crowded 12-tab screen behind a row
in Settings, and channel owners have no clear "home" for their channel. They want one sign-in with several **modes**, like
Facebook pages: **My account**, each **Channel** you run, and **Relay admin**. The account is the same; the screens change.
Someone with no channel and no admin role sees nothing new.

Project 2 (channel mode: a page with cover, photo, announcement, countdown, editing) and project 3 (stricter channel
application: ID card, reasons) come after this and are out of scope here.

## Goals

- The existing ⌄ next to your name in Settings opens a switcher with a new **Switch to** section:
  - **My account** (ticked when current)
  - one row per channel you are an admin of (channel name, "Channel · N followers")
  - **Relay admin** (only for Relay admins)
  - below it, unchanged: other accounts saved on this phone, and Add account.
  - People with no channel and no admin role get the sheet exactly as today.
- **Admin mode** is a full-screen space of its own, with its own bottom bar: **Home · Requests · Content · Team**.
  - Its top bar reads "Relay admin ⌄"; tapping it opens the same switcher, so you can go back to My account or to a channel.
  - System Back in admin mode returns to My account (the Settings tab).
  - **Home**: today's Overview (counts to act on, people numbers, recent announcements); each count jumps to its place.
  - **Requests**: Verification · Stars · Inbox · Tickets · Channels, as chips with waiting counts.
  - **Content**: Announcements · Festivals · Packs · FAQ.
  - **Team**: the Relay team with each person's permissions (owners only), plus Relay settings and the AI key.
- **Permissions**: an owner chooses, per admin, which sections they can use: Stars, Verification, Inbox, Tickets,
  Channels, Announcements, Festivals, Packs, FAQ, Settings. The server enforces it, not just the app.
  - Owners can always do everything; managing the team stays owner-only (as today).
  - Existing admins keep everything (no change until an owner edits them).
  - Adding someone: pick sections with checkboxes, all ticked by default.
  - An admin only sees the tabs, chips and Home counts for sections they have.
- **Channel rows** in the switcher open that channel as it works today. Project 2 turns this into channel mode.

## Non-goals

- No channel page, photos, announcements or countdowns (project 2).
- No change to applying for a channel (project 3).
- No new admin tools beyond the regrouping and permissions; each section's own screen keeps working as it does.

## Anti-goals

- A normal user seeing any new row, arrow or screen.
- Permissions that only hide buttons: an admin without "Inbox" must get refused by the server too.
- Breaking older app versions: their admin calls must keep working unchanged.

## Constraints

- Backend pattern: private-schema functions with public wrappers, `set search_path = ''`; live changes only after the
  owner says yes; local tests first.
- Today: `private.relay_admins(user_id, role 'owner'|'admin')`, `private.require_relay_admin(owner_only)` used by about
  50 admin functions; the app learns "admin" from `relayInfo.admin`.
- There is no call that lists "channels I am an admin of"; `ChannelRepository.myRequest()` only gives my latest application.

## Approaches

1. **Server-enforced permissions** (picked). Add `sections text[]` to `relay_admins` (null = everything) and
   `private.require_relay_admin_for(section)`; each admin function checks its own section. New calls for listing and
   setting an admin's sections; existing calls keep their signatures. Costs: every admin function gets patched (mechanical,
   covered by one DB test per section).
2. App-only permissions: hide tabs the admin lacks, server unchanged. Cheap, but any admin could still call every admin
   function, so it fails the anti-goal. Dropped.

For the modes:

1. **Admin as its own full-screen space** (picked), opened from the switcher, with its own bottom bar. The rest of the app
   stays as it is underneath; Back returns to it. Project 2 adds a channel space the same way.
2. Swapping the main app's bottom bar in place depending on a global mode. More invasive (every tab, calls, notifications
   would need to know the mode) for the same look. Dropped.

## Calls made by the designer (owner can override)

- The app opens in **My account** after a restart; modes are not remembered. Calls and notifications always land there.
- The old "Relay admin" row in Settings goes away; the switcher replaces it.
- Home hides count tiles for sections the admin can't use; the server returns null for those counts.
- Section names in the permission picker are the same words as the chips.

## Left to the builder

Exact function names, layout details, which existing admin function maps to which section (listed in the plan), and
test structure.
