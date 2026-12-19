# Deleting a channel

**Why:** a channel's owner has no way to close it. The owner of Relay wants a delete option that a Relay admin approves;
until then the channel is on hold.

**Approved:** option A ("go with A", 18 December 2026).

## Approaches

- **A. Shown as deleted while it waits (picked).** The channel stays in followers' chats marked as deleted; its posts stay
  readable and nothing new can be posted. If the admin turns it down it goes back to normal, with nothing vanishing and
  coming back.
- **B. It disappears while it waits.** Cleaner for followers, but it would reappear if turned down.

## What people see

- **Owner** (the person who started the channel, still its admin): Edit page → Delete channel → a confirmation with an
  optional reason (up to 300). While it waits: "Relay is checking your request to delete this channel" and Keep channel,
  which cancels it.
- **Followers:** the chat list shows "<name> · Deleted"; the chat shows "This channel was deleted" above the posts. They can
  read and unfollow, not react. Nobody can post, edit, pin, change the page, or follow, and search doesn't find it.
- **Relay admins with Channels:** the request in Admin → Channels: the name, who asks, followers, posts, the reason.
  Delete for good, or Turn down (reason optional). Not their own request. It counts in the Channels badge.
- **Relay chat** tells the owner: request received, deleted, or turned down with the reason.

## Rules

- One open request per channel; 5 requests a day per person.
- Approved: the channel, its posts and followers are deleted at once and it leaves everyone's chats. The photo, cover and
  post files are swept by the cleanup job within about a day.
- A countdown that runs out while on hold doesn't post, and doesn't post late if the channel comes back.
- Apps before this build see "· Deleted" in the name and can't post; they have no banner or button.

## Left out

Waiting requests don't expire. Followers get no message when a channel is deleted.
