# Implementation Status

Updated 2026-12-02. **Live on Supabase cloud: text, photos, videos, documents, voice messages (pause, play once), stickers, view once, disappearing messages, requests, private names, notifications, calls (shown in the chat), pins, stars, search, app and chat lock. Release 0.9.0: adds locations, link previews, message info, scheduled messages, clear/delete chat, sound per chat, text size, floating video call, QR code and relay:// invite links. Release 0.10.0: GIFs, stickers and memes through KLIPY (needs a KLIPY key in local.properties as talkora.klipyKey), a photo picker with folders and a caption bar, a photo editor, a call bar across the top, tap-to-open incoming banner, audio calls that turn into video calls, swapping the big and small video, WhatsApp-style call entries. Release 0.10.1: voice bubble on one line with a smoothly moving dot, call history deletion (one, several, all; chat entries stay), delete for me / for everyone when several messages are picked.**

States: Not started / In progress / Built, untested / Tested / Blocked.

| Phase | State | Needs |
|---|---|---|
| 1. Inspection and architecture | v2 (Supabase) drafted | Approved by owner 2026-12-01 |
| 2. Supabase configuration and authentication | Live and tested, including deletion. Email confirmation is OFF until SMTP is set up (owner decision) | Mailjet secret key |
| 3. Profiles and conversations | Live and tested | |
| 4. Real-time messaging | Live and tested, with unsend | |
| 5. Photo, video and voice | Photos and videos (Standard or HD), documents (unchanged, named), stickers, view once, voice messages (AAC, waveform, 1x/1.5x/2x): tested. Sending continues after leaving the app (foreground service, ends when done): tested on emulator | |
| 6. Notifications | Real FCM delivery to a closed app tested on an emulator (message, unsend, call). Reply and Mark as read: built, untested. Not yet tested on Xiaomi | Check on the phone |
| 7. Calls | Built. Two real WebRTC clients on one emulator: sound, picture, restart, busy, missed, audio to video. Cloudflare TURN relay live (secrets set 2026-12-02): the cloud hands out relay logins during a call only, and a relay-only call carries sound both ways (RelayTest). **Tested between two phones on different networks (owner's real calls with family, confirmed 2026-12-09)** | Two phones |
| 8. Security, testing, optimisation | Not started | Distribution decision |
| 9. Production preparation | Not started | Custom SMTP, plan decision |

### 2026-12-10: packs, updates and new perks (code in the chatapp folder, not yet built into an APK)

| Feature | Who | State |
|---|---|---|
| Content packs (stickers, wallpapers, chat themes) and event app icons | Everyone; packs can be Verified only | Server live (relay_v36). Profile → Packs, Relay admin → Packs |
| Festival switches: Christmas, New Year, Nepali New Year, Dashain | Relay admin | Server live (relay_v49). 12 packs, 41 pictures uploaded, unpublished. Switching on publishes the festival's packs, sends its greeting in the Relay chat (once a year) and sets its event icon |
| In-app updates: download, signature check, Android install screen | Everyone | Built. Profile → App updates, plus the card on the chats list. Works from the release after the first build that has it |
| Story highlights | Everyone (friends see them) | App built; server live (relay_v50) |
| Profile song | Everyone | App built; server live (relay_v50). Same song search and clip picker as notes and stories |
| Message reminders ("Remind me" on a message) | Everyone | Built, on the phone only |
| Chat folders | Everyone | Already built (up to 6) |
| Verified-only packs | Verified | Built (pack switch in admin) |
| Edit messages for 1 hour (free: 15 minutes) | Verified | App built; server live (relay_v50) |
| Own notification sound from the phone | Verified | Built, on the phone only |
| Name styles (gradient name) | Verified | App built; server live (relay_v50) |

| Festival bundles: one card and one Download per festival on the Packs page; Appearance groups themes and wallpapers by festival; later parts of a downloaded bundle arrive by themselves | Everyone | Built. Bundle names come from the server (relay_v51, live) |
| Festival greetings: on each festival's day Relay greets everyone in their Relay chat by first name (`{name}` in any greeting or announcement), puts the festival's packs up and shows its icon for three days. 17 festivals; Christmas and New Year repeat yearly, moon festivals take this year's day in Relay admin → Festivals | Everyone | Built (0.26.0); server live (relay_v53). Days set through Holi and Nepali New Year 2084; Buddha Jayanti, Janai Purnima, Janmashtami, Teej, Dashain, Tihar, Nepal Sambat and Chhath wait for the 2084 calendar |
| Relay admin redesign: section pills with counts, Overview with what needs you first, grouped lists with status pills, Festivals tab (day, auto, yearly, preview, send me a test), Packs grouped by festival with compact rows | Admins | Built (0.26.0) |
| Faster messages: the chat a notification is for catches up first, one failing chat no longer stalls the rest, the notification waits up to 8 s for its message, and voice notes and photos (Wi-Fi: videos and files up to 40 MB) from the last 3 days download as they arrive | Everyone | Built (0.26.1, ships in 0.28.0) |
| Media through the Cloudflare Worker `relay-media` (R2 relay-media-apac): one request to upload or download, falling back to the old signed links if the Worker can't be reached | Everyone | Built (0.28.0); Worker and relay_v54 live |
| Opus voice notes (OGG, 48 kHz, 32 kbps) on Android 10+, AAC elsewhere | Everyone | Built (0.28.0) |
| Push through the Worker straight to FCM | Everyone | Built; off until the Firebase service account is set on the Worker and `push_worker_url` in the vault |
| Call screens redesigned: colour from the caller's photo, ringing waves, frosted control deck and wide End bar for voice; full-bleed video with controls that step aside, corner picture that snaps to any corner, reactions tray, clear screen-sharing card with Stop; new incoming banner and in-app call bar | Everyone | Built (0.28.0); checked on the emulator |
| Settings redesigned: four shortcuts under the profile (Edit, My code, Starred, Invite), a Relay Verified card, rows grouped into Account / Chats / App / Invites cards with a coloured tile per icon and values on the right; every settings screen picks up the same rows, long-press sheets keep plain icons | Everyone | Built (0.28.0); checked on the emulator |
| Message bar and attach panel: a floating pill with sticker, paperclip and camera, a round send/mic button, and a photo panel that slides up in place of the keyboard, swipes up to full height, numbers picks and sends with a caption; no strip behind the bar, and the voice recorder floats the same way | Everyone | Built (0.28.0); checked on the owner's phone |
| Notifications: Relay's own picture on its messages, pictures as rounded squares, the ∞ logo as the small icon | Everyone | Built (0.28.0); checked on the owner's phone |
| New releases arrive as an "App updates" push (not a Relay chat message) that opens the Updates page; skipped when the phone is already on it or update alerts are off | Everyone on 0.28.0 or later | Built (0.28.0); relay_v55 and push-dispatch v7 live; test push to the owner only |
| Design pass: one title size and round header buttons on all tabs, pill-shaped buttons in the Relay chat and Stories, the app's own fields in the receipt and highlight forms, smaller theme swatches and Verified-card button text, a handset icon for devices, coloured tiles on the Verified perks, and no text under the status bar when the profile or contact page scrolls | Everyone | Built (0.28.0); checked on the owner's phone |
| Chat themes colour the whole chat: top bar, message bar, the other person's bubbles, date chips; links readable on bubbles; faint edge on own bubbles over wallpapers | Everyone | Built |
| Festival packs version 2: Christmas, New Year and Nepali New Year now 12-14 stickers, 6 wallpapers, 6 chat themes each | Relay team | Live (2026-12-10). Christmas is published |

None of these have been tried on a phone yet.

Phase 2 was "Firebase configuration" in the brief. Phases 2-5 can be built and tested on a local Supabase
stack; local email goes to a test inbox.

## Accounts detail

| Feature | State |
|---|---|
| Register, email code, sign in, reset, change password, sign out (here / everywhere) | Tested, local |
| Username, profile edit, search, block, report a person, settings | Tested, local |
| Start offline while signed in; encrypted session on device | Tested |
| Photo processing (512 px WebP, metadata removed) | Tested on emulator |
| Photo upload | Built; access rules tested, the upload call itself is not |
| Photo display | Built, not checked on a screen |
| Delete account | Tested, local and cloud |
| Device list, FCM registration | Phase 6 |

Voice messages refuse everything and their controls are hidden (`Features`).

Chat themes, backgrounds and own stickers are kept on the device and removed on sign-out. Private names are on the
server and readable only by their owner. View once blocks screenshots on Android but cannot stop a second camera, and
the server deletes the file on its 15-minute schedule (access ends at once).

Calls use AudioManager, not core-telecom as CALLING_ARCHITECTURE.md planned: a phone call mutes the microphone through
audio focus, but Talkora calls are not in the system call log. Call history is read online and not stored.

## Cloud checklist

`supabase link`, then `supabase db push --remote` after review. Auth settings to match `supabase/config.jsonc`:
confirm email on; password minimum 10; token expiry 1800; secure password change on; **SMS confirmation on even
though SMS is off** (otherwise sign-up reveals which emails have accounts, found by test); templates from
`supabase/templates` (needs custom SMTP on Free). Expose only `public`. Keep default rate limits; the high ones in
the config are for local tests. Re-run the tests that matter against the cloud project.

## Phase 1 detail

Done: inspection; official Firebase, Android and Supabase checks; WebRTC ELF alignment inspection; Git
repository; redesign for Supabase.

Not done: Supabase, Firebase and WebRTC libraries have not been compiled. Policies are specified, not
written. Antigravity has not reviewed the contracts. The name Talkora was checked only by a web search and
by Play listing lookups for `com.talkora.com` and `com.talkora`; no trademark check was made.

## Git

Branch `main`: baseline. `phase-1/supabase-architecture`: redesign. `phase-2/scaffold`: Android project.
`ui/first-screens`: Antigravity. No remote is configured.
Commits use the GitHub no-reply address, set for this repository only.

## Test log

2026-12-03, release 0.18.0 (groups, stories, safety numbers, sealed call setup, react from notifications):

| Check | Result |
|---|---|
| Groups | New chat or the chat menu > New group: up to 32 friends, named. Sender names on messages, member count in the header, no call buttons. Group info: admins rename, add, remove, make admins; anyone leaves (the oldest member becomes admin if none is left). Someone who left keeps older messages, gets nothing after, can't write. Notices told with names; notifications carry the group name. Every message is encrypted for every phone of every member; only phones on 0.18.0+ (e2e level 4) can be added. The group's name is stored readable |
| Stories | Circles over the chat list. Photo, video or text, seen by friends for 24 hours (server expiry). Hidden "story" chat per person, kept in step with friendships (unfriend or block removes them). Only the owner posts, encrypted, to phones on e2e level 5; no pushes. Viewer: auto-advance, tap for next/back, hold to pause; your own: Seen by, add, delete. Not in the chat list, requests or unread count |
| Safety numbers | Chat details > Encryption: a 60-digit number and QR code, scan to compare, mark verified. A bar in the chat when a friend's number changes (new phone or reinstall) |
| Sealed call setup | Call offers/answers/ICE are AES-GCM sealed with a key sent through Signal to each of the callee's phones; the callee refuses readable setup once the caller's phones seal calls. Older phones (level < 3) still call the old way |
| Notifications | React action (6 emoji) next to Reply. Video caption when sharing a video to chats |
| Database | Room v10 (group fields, member names) |
| Fixed | An edit to an old message could be lost on a phone that signed in after it was sent: catching up opened the edit, told the server, then dropped it because that page wasn't loaded. Changes to unloaded history now wait for that page (`longHistoryPagesAndOldEditsStayCorrect` fails without the fix, 3/3 with it) |
| Tests | pgTAP 775/775 (`groups_test.sql` 43, `stories_test.sql` 23); unit tests 100/100; device: core:data 48/48 (one document download hit a network drop once, passed 2/2 alone), calling 15/15, notifications 1/1. Preview build checked on the emulator: story row, add menu, text story, viewer, New group |
| Not yet | Groups and stories between two real phones on the live server |

2026-12-03, release 0.17.1 (deleted chat opened again from Friends): the chat had no name ("?") and sending said "Item could not be found". Cause: the friends list kept handing out the deleted chat's id, so the app opened a chat it no longer had, and opening a chat never cleared `removed` on the server. Server (live, works for 0.17.0 too once its friends list refreshes): `get_friends` leaves out a chat you deleted, and `open_direct_conversation` brings it back (old messages stay hidden). App: Friends opens a known chat only if it is on the phone, otherwise through openDirect; openDirect never opens a chat the phone doesn't have. Tests: `round9_test.sql` (pgTAP 709/709), `OpenDeletedChatTest` (2); all unit tests pass. Not checked by hand on a phone yet.

2026-12-03, release 0.17.0 (chat backup, sign-up bot check):

| Check | Result |
|---|---|
| Chat backup | Settings > Chat backup: on with a 6-digit PIN (asked twice; 111111, 123456 and the like refused), Back up now, Change PIN (backup kept), Turn off (deleted). Daily on Wi-Fi while charging (WorkManager). Messages only: no photos/videos/files, no disappearing, view-once, unsent or deleted messages. A new phone sees "Restore your messages" on the chat list; restored words stand in for messages it can't open (`restored` table, Room v9, used by `SyncEngine.keepOpened`) |
| Backup crypto | Phone key D encrypts the file (AES-GCM, gzip JSON). D is wrapped with PBKDF2(PIN, 200k) + a random server share that `backup_unlock` returns only for the right proof (bcrypt). 10 wrong PINs in a row delete the backup. Weakness, on the privacy page: someone with full database access can try all PINs |
| Sign-up check | Create account shows Cloudflare Turnstile (`/verify` on the site, in a WebView); the `signup-check` Auth hook (Before User Created) checks the token with Cloudflare and refuses sign-ups without one. Sign-in is not affected. **Apps 0.16.0 and older can no longer create accounts** |
| Tests | pgTAP 702/702 (`backup_test.sql`); Deno: `signup-check` 6, `chat-backup` paths 1; Kotlin: `BackupCryptoTest` 6, `BackupContentsTest` 4, `BackupTextTest` 4, `CheckStepTest` 3; all unit tests pass. RPC shapes checked against local Supabase (found and fixed: Postgres base64 has line breaks). Screens checked in the preview build on the emulator; Turnstile widget checked on the live page |
| Not yet | Backup upload/restore through R2 and the sign-up check end to end, on the real server, after deploy |

2026-12-03, release 0.16.0 (update alerts, download page): the chat list shows "Relay X is out" with Update / Later when GitHub has a newer release (checked at most every 6 hours; Later hides it for a day; Update opens the APK for this phone, 64-bit or 32-bit). Download page and privacy policy live at https://relay-chat-1fg.pages.dev (`web/`). Old US bucket `relay-chat-media` emptied and deleted; the R2 key now covers only `relay-media-apac`. Tests: `AppUpdateRulesTest` (10), `UpdateSummaryTest` (2), all unit tests pass; card and Later checked by eye in the preview build on the emulator.

2026-12-03, server only (no app update): chat files moved to an Asia-Pacific R2 bucket, `relay-media-apac`. From Nepal, 2 MB: upload 3.5 s → 0.85 s, download 1.0 s → 0.56 s, each request 333 → 258 ms. Live files copied across; the old bucket is kept for now as a backup.

2026-12-02, release 0.15.1 (tap to download, round progress):

| Check | Result |
|---|---|
| Unit | All pass; new `MediaTapTest` and `FetchedWhenWantedTest` |
| Change | Received photos and videos show a softened preview with a round download button and size; sending and downloading show a filling ring with the percentage. Photos, videos and voice now report their real state, so Expired shows on them too (before, only documents) |
| Not yet | Not checked by hand between two phones before release |

2026-12-02, release 0.15.0 (chat files on Cloudflare R2, deleted from the server once delivered):

| Check | Result |
|---|---|
| pgTAP | 643 pass. `r2_media_test.sql`: upload rules and retries, size check, a phone added later, every phone must have it, unsend after gone, 30-day expiry, unused uploads cleaned, old Supabase files, a sender who deleted their account. `supabase/race/receipts_race_test.sh`: two receipts at once still retire the file |
| Edge Functions | 18 Deno tests (signed links, size and no-overwrite signed in, cleanup split) |
| R2, live | Signed PUT with a bigger body: 403; replacing a finished file: 412 |
| Unit | All pass (R2Files, file folders and first-start move, Expired wording) |
| Device tests | DeviceTest 5 + MessagingTest 39 on the emulator, local stack with the real R2 bucket. New `aDeliveredPhotoLeavesTheServerButStaysOnThePhone`. This run found that opening a photo also deleted its preview, which broke forwarding and the media gallery: fixed on the server (`20261202170000_keep_previews.sql`) |
| Live | Both migrations and `media-link`, `storage-cleanup` deployed; `media-link` refuses a request without sign-in (401). 0.15.0 installed on the owner's phone over 0.14.0 |
| Not yet | `starsPinsAndSearch` fails about 1 run in 3 (search right after unsend; no files involved). Not tested between two real phones |

2026-12-02, release 0.14.0 (friends; recorder, view-once voice, hold to film, drafts):

| Check | Result |
|---|---|
| pgTAP | 581 pass. `people_test.sql` now covers friends: strangers cannot open a chat or call (`not_friends`); asking, asking twice, cancelling, saying no (silent), accepting, removing (the chat stays readable but nothing can be sent, called or typed), asking back makes friends, blocking ends friendship and requests, an older app accepting a message request makes friends, friend notifications. Other files make their test people friends |
| Device tests | DeviceTest 5 + MessagingTest 38 pass (new: `friendsFirstThenTheChat` with live updates both ways, `removedFriendsKeepTheChatButCannotWrite`); CallTest 12 (a stranger cannot call: `NotFriends`) |
| Push function | 7 Deno tests; friend notifications are high priority |
| Emulator, by hand | Friends tab with a red dot for a request; accept; tap a friend opens the chat; Add friend by username updates live from Requested to Message; remove friend shows "not friends" with Add friend in the chat. New recorder panel; leaving while recording keeps a voice draft that comes back ready to send; text draft; chat list shows "Draft:". View-once voice plays in its bubble and becomes "Opened". Holding the shutter in photo mode films until let go. Edit sits in the message action bar. No crashes |
| Server change | Existing two-way chats became friendships; waiting message requests became friend requests |
| Not yet | Not tested between two real phones; drafts are kept on the phone only |

2026-12-02, release 0.13.0 (WhatsApp-style message menu, delete chat, camera to several chats):

| Check | Result |
|---|---|
| Emulator, by hand | Long-press picks a message: top bar with reply, star, delete, forward and ⋮ (info, edit, pin, copy, report, add sticker); quick reactions float above it, + opens more; tapping a reaction shows who reacted and removes one's own. Chat list long-press: Delete chat (with confirmation) removes the chat, not the contact. In-chat camera: photo opens with crop, emoji, text, draw, HD, caption and view once at hand, sent with caption. Chat-list camera: photo, edit and caption, then picked two chats; both received it with the caption. No crashes |
| Unit | 31 pass |
| Not yet | A video from the chat-list camera goes without a caption |

2026-12-02, release 0.12.0 (end-to-end encryption, steps 2 and 3; encrypted sending on):

| Check | Result |
|---|---|
| pgTAP | 568 pass; `e2e_test.sql` 67: encrypted files only by location and only real uploads of the same message, view once through `open_once`, preview picture, encrypted edits (sender only, within a day), waiting envelopes per phone, encrypted scheduling with no words on the server and release on time. `round9_test.sql` now counts only its own scheduled messages |
| Device tests | DeviceTest 5 + MessagingTest 38 pass with encrypted sending on for every test; `encryptedFilesGifsAndPlaces`: a document byte for byte with the server copy scrambled and nameless, photo with caption, view once, GIF, place, forwarding re-encrypted, preview picture; `encryptedTextBetweenPhones`: edits, on-phone search, scheduling, a phone joining later gets history (edited) |
| CallTest / unit | 12 / 31 pass |
| Found and fixed by running everything encrypted | messages briefly showing as waiting (now opened before they are stored); chat list text for encrypted photos, stickers, voice, memes and requests; GIF addresses and link previews checked on the phone since the server can't; a reply re-quoting a message unsent in the same sync; a reply to a document quoting its name; history depth for a chat first seen on a new phone |
| Not yet | Safety numbers and key-change notices (step 4), PIN backup (step 5), refusing readable messages and removing old copies (step 6), call setup (step 7). Not tested between two real phones |

2026-12-02, release 0.11.0 (end-to-end encryption, step 1):

| Check | Result |
|---|---|
| pgTAP | 546 pass, including `e2e_test.sql` (45): keys only for people sharing a chat, one-time keys handed out once then the last-resort Kyber key, every phone must get an envelope, a phone reads only its own envelope, envelopes deleted after delivery and on unsend, ask-again answered only by the sending phone, at most ten phones, unused phones dropped after 30 days, no edits of encrypted messages on the server |
| Device tests | DeviceTest 5 + MessagingTest 37 pass, new `encryptedTextBetweenPhones`: encrypted both ways with real libsignal, no text on the server, chat list and reply quotes from the phone's copy, a second phone signing in later asks and gets the older messages re-sent, new messages reach both phones, messages from the second phone are read everywhere |
| Unit | 31 pass |
| Cloud, emulator | Signing in registers the phone: identity key, signed and Kyber last-resort keys, 100 one-time EC and 100 Kyber keys |
| Not yet | Sending encrypted is off in the app (`E2e.sending`) until media, editing and on-phone search work encrypted (steps 2 and 3); receiving works. Not installed on the owner's phone yet (not reachable) |

2026-12-02, TURN relay:

| Check | Result |
|---|---|
| Cloud | `ice-servers` refuses without a live call (403); during a call both people get Cloudflare TURN servers with a short-lived login (`relay: true`) |
| RelayTest (emulator, real Cloudflare TURN, relay-only) | Pass: only relay addresses offered, connected, sound both ways |

2026-12-02, release 0.10.1:

| Check | Result |
|---|---|
| pgTAP | 499 pass, including `call_history_test.sql`: one call, several, all; again does nothing; the other person and a third person keep theirs; another person's call cannot be removed; chat call entries stay; a call still going on is not removed; at most 500 at once; anon refused |
| Unit | 31 pass |
| By hand on emulator, against the cloud | Voice bubble: 1x, pause and waveform on one line, length and time with ticks on one line below; screen recording of playback shows the dot moving 0 to 2 pixels every frame at 15 frames a second, without stops; long press on the waveform opens the menu; Calls tab: long press, tap a second, delete two, then Clear call history; chat call entries still there; one own message deleted for everyone; a call entry and the other person's message deleted for me (only that choice offered); in selection mode a call entry is picked instead of calling back (bug found and fixed) |

2026-12-02, release 0.10.0:

| Check | Result |
|---|---|
| pgTAP | 482 pass, including `gifs_test.sql`: only https KLIPY addresses (look-alike hosts, odd characters, http refused), known kinds, real sizes, the GIF fallback address checked too, notification type gif/sticker, forwarding, retries, outsiders and anon refused, unsend clears it |
| Device tests | MessagingTest `gifsStickersAndMemes` passes (sent, received, listed as GIF/Sticker/Meme, forwarded, other addresses refused) |
| CallTest | 12 pass, new: an audio call turns into a video call, the picture arrives, the other camera stays off until they turn it on, the camera is not opened during an audio call |
| Unit | 31 pass, new: KLIPY replies parsed (medium size sent, small shown, GIF for phones before Android 9, ads left out, memes still) |
| By hand on emulator, against the cloud | Attach sheet opens half way, pulls up to full screen with Recents, HD, numbered picks and the caption bar; editor: draw, words, emoji (moved), rotate, then sent with a caption next to an unedited photo; GIF tab says it is not set up without a key; outgoing call minimised shows the top bar and "Voice call · Ringing" in the chat list; tapping the bar opens the call; tapping the incoming banner opens the full call; call entries |
| Not tested | Real KLIPY results (no key yet); switching to video and swapping pictures by hand (needs two phones; the engine part is covered by CallTest); first-time-only view once explanation |

2026-12-02, release 0.9.0:

| Check | Result |
|---|---|
| pgTAP | 459 pass, including `round9_test.sql`: location bounds, preview only for an https link in the text and only its own picture, message info for the sender only, scheduling rules, a due message sent as its sender, a scheduled message to someone who has since blocked kept and marked, clear and delete for one person only, a new message bringing a deleted chat back |
| Device tests | DeviceTest 5 + MessagingTest 35 pass (new: place, preview with picture downloadable by the other person, info times, schedule and cancel, clear and delete) |
| CallTest / unit | 11 / all pass |
| By hand on emulator, against the cloud | Preview of https://example.com while typing and in the bubble; location from the phone with address; long-press send to schedule, sent by the server at the chosen minute; message info; QR code decodes to relay://add/<username>; opening that link opens the chat; largest text size; clear and delete |
| Not tested | Floating video call (needs two phones on a video call); scanning with a real camera; per-chat sound on a real notification |

2026-12-02, release 0.8.0:

| Check | Result |
|---|---|
| pgTAP | 427 pass, including `disappearing_test.sql` (choices, notice, no push, expiry, outsiders) and voice heard once |
| Device tests (`core:data`) | DeviceTest 5 + MessagingTest 34 pass. New: disappearing setting and expiry stamp, recording pause not counted, voice heard once |
| CallTest / unit tests | 11 / all pass |
| By hand on emulator, against the cloud | New layout in light and dark; time and ticks inside bubbles; voice bubble and recorder with pause; disappearing menu and notice; with the app away for 75 s the message still arrived by notification and was confirmed delivered in 4 s |
| Battery | Live connection and the 30 s safety sync run only while the app is on screen (and for 60 s after, or during a call); in the background only pushes wake it |
| Not tested | Two real phones; Xiaomi; playing a draft while recording is paused (not built) |

2026-12-02, release 0.7.0:

| Check | Result |
|---|---|
| pgTAP (`supabase test db`) | 408 pass, including `more_test.sql`: voice, search (case, `%`, unsent, deleted-for-me, outsiders), stars private to each person, pins shared and cleared on unsend, call entries with duration and no extra push |
| Device tests, emulator (`core:data`) | DeviceTest 5 + MessagingTest 33 pass. New: voice recorded, sent, received with waveform and loaded for playback (no sound in a background test, checked by hand instead); stars, pins, search. Fixed a race where "older messages" briefly read as none |
| CallTest | 11 pass |
| Unit tests | 27 pass |
| By hand on emulator, against the cloud | Mic button, record, preview, send, play with sound; search jumps to the message; star and starred list; pin bar; missed call appears with call-back; chat lock hides the chat and its notification text; app lock asks on return, not after a file picker; one unlock opens both; video keeps sending after Home |
| Not tested | Real fingerprint (emulator used a PIN); two real phones; Xiaomi background limits on the sending service |

2026-12-01, scaffold (Gradle 9.9.3, AGP 9.5.3, Kotlin 2.4.21, JDK 25):

| Check | Result |
|---|---|
| `:core:testing:testDebugUnitTest` | 5 tests, 0 failures. These test the sample-data doubles, not a backend |
| `:app:assembleDebug`, `assembleUiPreview`, `assembleRelease` (unsigned, not minified) | Success |
| Sample data in APK | Absent from debug and release; present in uiPreview |
| uiPreview launch, API 35 emulator (read-only session) | Starts without a crash and shows the placeholder |
| Temporary ViewModel injecting all 12 interfaces (removed) | uiPreview builds; debug fails with a missing binding, as intended |

2026-12-01, accounts (Supabase CLI 3.4.0, Postgres 17, supabase-kt 3.9.0):

| Check | Result |
|---|---|
| `supabase test db` | 70 tests pass. Four deliberate security breaks were each caught |
| `supabase db advisors` | No issues |
| `:core:data:testDebugUnitTest` against local Supabase | 13 tests pass |
| `:core:data:connectedDebugAndroidTest`, API 35 emulator | 5 tests pass |
| debug, release, uiPreview builds | Success; no secret key in any APK; sample data only in uiPreview |
| Create cloud project | Refused by Supabase: 2 active Free projects. Nothing created |

Local ports are 55320-55329 because Windows reserves 54240-54339 here. Integration tests read
`TALKORA_TEST_URL`, `TALKORA_TEST_KEY` and `TALKORA_TEST_MAIL`, and are skipped without them.

2026-12-01, messaging, cloud and release 0.2.0:

| Check | Result |
|---|---|
| pgTAP | 188 pass; 11 deliberate breaks across both suites each caught; 36 parallel sends kept order |
| Accounts, JVM against local Supabase | 15 pass |
| Device tests, API 35 emulator, local Supabase | 19 pass |
| UI unit tests | 4 pass |
| Cloud attack script (throwaway accounts, deleted) | 35 checks pass |
| Release app against cloud, emulator | Register, chat both ways, read, unsend both ways, permission grant |
| Owner's phone (Android 16) | Installed and opens. Chatting on it not tested |

Known gaps: no push; realtime "public access" is still on in the dashboard (our topics are private); no pruning jobs yet;
waiting messages send only while the app runs; message reports record the person, not the message. The VyapaarSync
project was deleted by the owner. The release key is `C:/Users/nisch/.talkora/talkora-release.jks`: back it up.
