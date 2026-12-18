# Channel page (project 2 of 3)

## Intent

A channel today is a chat where only its admins post: a letter avatar, a name and a description. The owner wants
channels to feel like a page people run, like a Facebook Page, while staying a feed of posts: a cover, a photo, an
announcement, a countdown to the next event, and an admin who can edit all of it from the channel mode opened through the
account switcher (project 1).

## Decisions (made with the owner)

- **Posts first** (owner chose B). Opening a channel shows the posts with a **page header** on top: cover, photo, name,
  follower count, the countdown and the announcement. The header shrinks to the normal top bar as you scroll into the
  posts. Tapping the name opens the full **page** (cover, photo, about, follow / unfollow, mute, theme).
- **Announcement** is the channel's pinned post, shown on the header as a highlighted card. Admins can write one from
  Edit page: that posts it and pins it in one step. Pinning a post by long-press keeps working as today.
- **Countdown**: an admin sets a title and a date and time. The header shows it ticking ("Book fair · 2d 04h 12m").
  When it runs out it shows "Happening now" for 24 hours, then disappears. *My call, owner can change:* when it runs out
  the channel posts one message, "⏳ <title> is starting now", from the admin who set it, so followers get the usual
  channel notification (muted followers don't). One countdown per channel; setting a new one replaces it; it can be
  removed.
- **Edit page** (admins only): cover, photo, name, about, countdown, announcement.
- **Channel mode**: picking a channel in the switcher opens it as today, and its top bar title becomes "<name> ⌄", which
  opens the switcher. Admins see an **Edit page** button on the header.

## Goals

- Channel photo and cover, stored in the existing `avatars` and `covers` buckets under `channels/<channel id>/`.
  Only that channel's admins can upload there; any signed-in user can view them (as with profile photos).
- The chat list and search show the channel photo instead of a letter avatar. The inbox sends the photo in the existing
  `other_avatar_path` field for channels; the app currently ignores that field for channels, so old apps are unaffected.
- Renaming a channel: 1 to 50 characters, like applying.
- `get_channel` returns the photo, cover, countdown and announcement; the server enforces that only admins change them.
- A minute job posts the "starting now" message for countdowns that have run out, once.

## Non-goals

- Several admins per channel, analytics, scheduled posts, channel usernames or links.
- Any change to applying for a channel (project 3).
- Groups don't get photos in this project.

## Anti-goals

- Followers must stay invisible to each other (no follower list).
- Old app versions must keep working: no change to existing function signatures or the inbox card type.
- No end-to-end promise: channel posts stay readable by the server, as today.

## Approaches considered

1. **Posts with a page header (chosen).** Keeps the feed one tap away; the page is a header plus the existing info screen.
2. Page first, posts behind a button: more like Facebook, but an extra tap to the thing people open channels for.
3. A separate page screen with tabs (Posts / About): the most work, and duplicates the conversation screen.

## Left to the builder

- Exact header layout and collapse animation, image crop sizes (photo square, cover 3:1, WebP like profile covers).
- Countdown format below a day ("04h 12m"), and above (“2d 04h”).
