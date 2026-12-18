# Stricter channel application (project 3)

## Why

Anyone can ask for a channel today with just a name and an optional line about it. Relay wants a real,
identifiable person behind every channel, and a clear reason and purpose, so fake and spam channels don't
get through. The owner asked for an ID card, why they want a channel, and what it is for.

## Today

- Chats ⋯ → Channels → "Start a channel": name + optional "What you'll post" → Apply.
- One open application per person, 3 a day. Relay replies in the Relay chat.
- Admin → Channels (needs the `channels` admin section): username, friend count, name, about → Approve, or
  Reject with a reason.
- Existing private buckets: `relay-receipts` (payment screenshots), `relay-files`. A storage-cleanup job
  runs every 15 minutes and removes queued files, but only from `chat-media` and R2.

## Goals

- The application asks for: channel name, type, what they will post, why they want a channel, an optional
  link, and their ID (name on it, type, front photo, optional back photo), plus a consent tick.
- The reviewer sees all of it, with the ID photos, the name on the ID next to the profile name, and can
  Approve, Reject (with reason) or **Ask for more** (with what is needed).
- **ID photos are deleted when the application is decided** (owner chose A). Relay keeps only the name on
  the ID, its type, who checked it and when.

## Non-goals

- No automatic ID reading, face matching or selfie.
- Channels that already exist don't re-apply.
- Relay verification (the blue tick) is unchanged.

## Anti-goals (a failure even if it works)

- An ID photo anyone but a channel-reviewing Relay admin can open — including other admins without the
  `channels` section, other users, and the applicant after sending.
- An ID photo that outlives its application (decided, abandoned, account deleted, upload never used).

## The application (app)

"Start a channel" becomes three steps on one screen flow:

1. **Your channel** — Name (1–50). Type: Shop / business, School / college, Club / community, Creator,
   News / info, Other. "What will you post?" (30–300, required). "Why do you want a channel?" (30–300,
   required). Website or page link (optional, http/https, ≤ 200).
2. **Your ID** — Full name as on the ID (2–80). ID type: Citizenship, Passport, Driving licence, National
   ID. Front photo (required), back photo (optional). Photos come from the gallery or camera, are encoded
   to WebP (long side ≤ 1600 px so text stays readable) and shown as a preview from the phone.
3. **Check and send** — a summary and a tick: "This is my real ID. Relay uses it only to review this
   application and deletes it once decided." Send is enabled only when ticked.

States on the Channels screen: waiting for review; **Relay asked for more** (shows the reason; the person
can change anything and send new photos — "Send again"); approved (open your channel); not approved
(reason, and they can apply again).

## Review (admin)

Each application card shows: applicant (photo, name, @username, friends, and how old the account is if the server has it), channel name, type,
what they'll post, why, link, ID type, name on ID next to profile name, ID photos (tap to view full screen).
Buttons: Approve · Ask for more (reason required) · Reject (reason optional). On approve the channel is
made as today, with "what they'll post" as its description.

Rule (my call): **an admin can't decide their own application** (`own_application`). The owner can still
make channels for themselves through live SQL, as for other admin set-up.

## Server

- `channel_requests` gains: `kind`, `why`, `link`, `id_name`, `id_type`, `id_front`, `id_back`,
  `consent_at`, `asked_more_at`; status adds `needs_more` (open = pending or needs_more; one open
  per person).
- New private bucket `relay-ids` (5 MB, jpeg/png/webp). Path `<user id>/<uuid>.webp`.
  - Insert: only into your own folder (`<your id>/…`). Unused uploads are swept after a day, and the
    3-a-day limit on applying caps abuse.
  - Select: only Relay admins allowed the `channels` section, and only for a file that an open
    application points at. The applicant can't read it back.
  - No update or delete policies (deletion goes through the cleanup job).
- `apply_channel_v2(...)` checks every field and that each photo is an object in `relay-ids` owned by
  the caller, in their folder, right type and size, and not used by another application. Rate limit
  stays 3 a day.
- `resubmit_channel(...)` (same fields) for `needs_more`: replaced photos are queued for deletion.
- `relay_admin_decide_channel` gains a third outcome (ask for more) through a new
  `relay_admin_channel_more(request, why)`; approve and reject **clear the photo columns and queue both
  files for deletion** in the same transaction. Relay chat messages as today, plus one for "asked for more".
- Deletion: `file_deletions.store` adds `relay-ids`; `files_to_remove` also lists `relay-ids` objects
  older than a day that no open application points at (covers deleted accounts and unused uploads); the
  storage-cleanup function removes `relay-ids` paths from that bucket. Files go within 15 minutes.
- Applications open for 30 days are closed by the daily job as rejected ("It waited too long — please
  apply again"), which deletes the photos the same way.
- The old `apply_channel(name, about)` now raises `update_required`; the new app says "Update Relay to
  apply for a channel".
- The admin list function returns the new fields; ID photo paths are returned only while the application
  is open.

## Relay AI

Its app knowledge and the "Start your own channel" guide steps change to the new form; the guide's step
pictures are retaken on the emulator with the Test Account using a made-up sample ID (never a real one),
with everything personal blurred.

## Testing

- pgTAP: field checks, photo ownership/folder/size/type/reuse, storage policies (applicant, other user,
  admin without `channels`, admin with it, after decision), ask-for-more and resubmit, own-application
  refusal, photos queued on approve/reject/expiry, sweep of unreferenced files, old function refused.
- Unit tests for the form checks and the view models.
- Emulator: apply with a sample ID, see "waiting", see the admin card with photos. Deciding needs a second
  admin, so the decision flow is covered by the database tests.

## Left to the builder

Layout details of the three steps and the review card; where the shared photo-picker code lives.
