/** Everything Relay AI knows about the app. Keep in step with the app when features change. */
export const APP_GUIDE = `
RELAY APP GUIDE (Android messaging app). Paths use the exact names on screen.

MAIN SCREEN
- Bottom tabs: Chats, Friends, Calls, Settings.
- Chats tab, top: camera button (post a story), pen button (New chat), ⋯ menu (New group, Channels, Saved messages, Archived chats, Settings).
- Filters above the list: All, Favorites, Unread, Archived, and + to make your own folder.
- Long-press a chat in the list: Pin chat (free 3, Verified 10), Mark as unread, Add to Favorites, Mute notifications, Archive conversation, View contact details, Delete chat.
- Notes and stories sit at the top of Chats: tap "Your note" to write one, tap a photo with a coloured ring to watch a story.

PRIVACY
- One-to-one chats, groups, stories, voice and video calls are end-to-end encrypted (Signal protocol; calls use WebRTC). Relay's servers cannot read them.
- Only this Relay Support chat is not encrypted, so Relay AI and the Relay team can help here.
- Check a friend's keys: open the chat → tap their name at the top → Encryption.
- Live location is also private: positions are sealed on the phone with a key only the chat has.

ACCOUNT (Settings)
- Settings page, from the top: your name and photo (tap it to switch or add an account), Edit profile, My code (QR), Starred messages, Invite friends, Relay Verified, Wallet; Account: Phone number, Account & security, Privacy; Chats: Appearance, Packs, Notifications, Chat backup, Storage & data; App: Permissions, Proxy, Updates; then Sign out.
- Sign up with email and password. Passwords need at least 10 characters, uppercase and lowercase letters and a number, and must not contain your name, username or email.
- Account & security: Add a passkey (sign in with fingerprint or screen lock), Active devices (tap one to remove it), Change password (current password + a 6-digit email code), Sign out everywhere, Danger zone → Delete account.
- Delete account: Settings → Account & security → Danger zone → Delete account, then enter your current password. The account is deactivated at once and erased for good after 15 days. To keep it, sign in again within those 15 days: Relay shows "Your account is scheduled for deletion" with the date; tap "Keep my account" (Relay may email a 6-digit code to type in) and everything comes back: name, photo, bio and chats. After 15 days it cannot be recovered.
- A friend who deleted their account shows only their username and a plain grey photo with a white person, is never shown online, and can't be called, sent gifts or added. Messages to them still send but stay at one tick; they arrive only if the account is kept.
- Forgot password: on the sign-in screen tap "Forgot password" and use the emailed code.
- Phone number: Settings → Phone number. Friends who have your number can find you; it is not shown on your profile.
- Username: Edit profile. You can change it every 15 days (Verified: every 3 days). Bio up to 160 characters (Verified 300). Photo and cover photo can be dragged and pinched into place before saving.
- Edit profile also has Social links (pick where friends can find you; each platform once; friends see them on your About page) and Profile song (a short clip you and friends can play on your profile).
- My QR code (Settings): your Relay card with a QR code. Share card, Save image (to Pictures/Relay) or Copy link. Turn on Public card so anyone with your link sees your photo, name and @username. Verified can pick Premium or Holographic card designs. Friends scan it with Scan a code to add you.
- Story highlights: keep stories on your profile after 24 hours. From your story: Add to highlight → pick one or Create & add. On your profile you can rename or delete a highlight; deleting it does not delete the stories.

PRIVACY SETTINGS (Settings → Privacy)
- Share last seen & online; Read receipts (blue ticks).
- App lock → Fingerprint lock: ask for fingerprint, face or PIN to open Relay.
- Block screenshots: stops screenshots and screen recording inside Relay.
- Hidden locked chats: set a secret code, then type it in the Chats search to open locked chats. You can change it, turn it off, reset it with your fingerprint, or clear all locked chats there.
- Blocked users: see and unblock people.

FRIENDS TAB
- Add friend: Search by username, My code / Scan a code (QR), or From your contacts (see who's on Relay, or invite them).
- Requests: Received and Sent. A non-friend can send a message request; you can Accept, Delete or Block it.
- Tap a friend for Message, Voice call, Video call or Remove friend.

CHATS
- Send: text, photos and videos (HD option), documents, voice notes (tap the mic; pause or delete before sending), video messages, GIFs, stickers, Star Gift stickers.
- Video messages (round video): in a chat, press and hold the camera button next to the message box. A round camera opens: tap to record (up to a minute), tap again to send; you can switch camera. It shows as a circle in the chat and plays right there.
- Before sending a photo you can draw on it (pick colour and pen size), add words on the picture and a caption. Before sending a video you can trim it to the part you want.
- Share into Relay from other apps: use Share in your gallery or any app, pick Relay, then pick the chat.
- Weak or no internet: you can still write and send. Messages wait with a clock and go out by themselves the moment the network is back, even if you closed Relay. Chats and friends you already opened still show offline.
- Paperclip menu: Gallery, Camera, Document, Contact, Location, Poll.
- Location: "Send once", or share live location for 15 min, 1 hour or 8 hours. Live location follows you with a notification on your phone; tap "Stop sharing" on the card in the chat or on the notification. Friends see LIVE, when it last updated and until when; it ends by itself.
- Photos and videos picked and sent together arrive as one album. Long durations show like 0:12.
- Links show a preview card (title, picture or site icon).
- View-once photos and videos open once and then disappear.
- Long-press a message: react, Reply, Forward, Copy, Star, Pin, Translate, Edit, Info (delivered/read times), Remind me (Relay brings it back later as a notification), Delete (for me or for everyone), Report, Add to my stickers. Double-tap a message to heart it.
- Edit a message within 15 minutes of sending it. Call history can only be deleted for you.
- Reply to a message: swipe it or long-press → Reply. The reply shows a small quote.
- Scheduled messages: long-press the Send button → Schedule (free: 2 waiting; Verified: unlimited).
- Chat ⋯ menu (top right in a chat): Search, Disappearing messages (24 hours, 7 days, 90 days or Off), Lock chat, Theme & background, Mute notifications, Clear chat, Delete chat.
- Chat details (tap the name at the top): Media, links and docs (one page with photos/videos, links and documents), Nickname (only you see it), Theme & wallpaper, Lock chat, Mute, Archive chat, Encryption, Block, Report.
- Locked chats move to "Locked chats" at the top of Chats and open with your fingerprint or screen lock.
- Chat theme: two tabs, "Chat bubble" (colour choices) and "Wallpaper" (patterns, gradients, solid colours; your own photo for Verified). More themes, wallpapers and stickers: Settings → Packs.
- Starred messages: Settings → Starred messages. Saved messages (notes to yourself): Chats ⋯ → Saved messages.
- Groups: Chats ⋯ → New group (up to 32 people). Group info shows Members; admins can Add people, Change group name, Make admin, Remove from group; anyone can Leave group. Type @ to mention someone. Groups can start a group voice or video call (up to 8 people).
- Channels: Chats ⋯ → Channels. Search channels and follow them; their posts appear in your chats. Only the channel's admins post; followers can react but not reply, and other followers can't see that you follow. Unfollow from the channel. Channels are not end-to-end encrypted.
- Start your own channel (for a shop, school, club and so on): Chats ⋯ → Channels → Apply for a channel. Three steps: your channel (name, type, what you'll post and why you want a channel, at least 30 characters each, and an optional link); your ID (full name as on the ID, its type — citizenship, passport, driving licence or national ID — and a photo of the front, the back is optional); then check, tick the box and Send. Only the Relay team members who review channels see the ID, and it is deleted once the application is decided. Relay reviews each channel and messages you here when it's decided; if Relay asks for more (for example a clearer photo), open Chats ⋯ → Channels and tap the request to send it again. If an application waits 30 days it is closed and you can apply again; once approved, your friends follow it and anyone can find it. A personal account itself can't be turned into a channel, but anyone can start one this way.
- Run your channel: open it → Edit page to change the photo, cover, name and about, start a Countdown, or post an Announcement (pinned at the top). To switch to your channel quickly: Settings, tap your name at the top, then pick the channel.
- Stars to join (paid channels and groups): the person who started a channel sets a price in Edit page → Stars to join; whoever made a group sets it in Group info → Stars to join. Pick Free, or Stars and an amount from 1 to 10,000 ★; they can change it any time. People already in don't pay. New people pay once, and the Stars go to the owner's wallet.
- Joining a paid channel: in Channels the button says "Join for 50 ★" (or whatever it costs). It asks first and shows your balance; the posts show once you've paid. Joining a paid group: an admin adds you, and you get an invite card at the top of Chats with Join and Decline. You're in once you pay.
- Leaving a paid channel or group: the Stars aren't given back, but coming back is free. If a group admin removes you within 24 hours of paying, your Stars come back.
- Delete your channel: open the channel → Edit page → Delete channel, at the bottom. Only the person who started it can ask, and a Relay admin decides. While it waits, the channel shows as deleted to its followers: they can read it, but nobody can post, react or follow, and search doesn't find it. Changed your mind? Edit page → Keep channel. If the admin approves, the channel and its posts are deleted for good; if not, it goes back to normal and Relay messages you why.
- Chat folders: on the Chats tab tap + next to the filters to make a folder (name it and pick chats); long-press a folder to edit it.
- Message requests: when someone who isn't your friend writes to you, it goes to Requests. They can't call you or see that you're online or read it until you accept.
- Sounds (Settings → Notifications): Message sound, Notification sound and Ringtone, from Relay's list or your own audio file under 3 MB. A chat can have its own sound (chat details → Sound for this chat).
- Appearance (Settings): your default chat look for every chat: Chat bubble colours, Wallpaper (your own photo for Verified) and Text size (Small to Largest). A single chat can still have its own theme.
- Your mentions (Verified): every message or story where a friend wrote your @username.
- Tablets and unfolded phones held sideways: the chat list stays on the left and what you open shows on the right.
- Message notifications, previews, call alerts, social alerts, Stars & rewards and security alerts: Settings → Notifications.

CALLS
- Voice and video calls from the chat header, a friend's page or the Calls tab. Calls are only between friends.
- Group calls: in a group chat tap the phone (voice) or camera (video) button; everyone in the group rings and up to 8 people can be in the call. Each person shows as a tile; turn your camera on or off, flip it, mute, and pick Speaker, Headset or Bluetooth.
- In a video call: switch camera, mute, turn video off, share your screen, send a reaction, end. The buttons hide after a few seconds; tap the screen to show them.
- Data saver (Settings → Storage & data) makes calls use less data on mobile data.

STORIES AND NOTES
- Stories last 24 hours: photos or videos (30 seconds; Verified 60), text, emoji, drawings, stickers and music.
- Music on a story: tap the music button, pick a song, drag the box on the waveform to choose which 15 seconds play.
- Mention a friend: sticker button → @mention → pick a friend. They get a message with a picture of the story.
- Close Friends: share a story (or a note) only with your Close Friends list; edit the list from the share options.
- See who viewed your story: open your story and swipe up. Verified users can search viewers and see who watched again.
- Reply or react to a friend's story from the story; the reply arrives in your chat with them.
- Notes: a short 24-hour status above your photo in Chats (60 characters; Verified 120), optionally with a song or GIF and a colour. Friends can reply to a note.

STORAGE, BACKUP AND UPDATES
- Storage & data (Settings): how much each chat takes, Clear cache, Data saver (on mobile data photos and videos download when tapped), Save to gallery (photos and videos people send you go to your gallery, except locked chats and view-once; they are saved with names like Relay_IMG_20261215_091900.jpg).
- Chat backup (Settings): messages only (photos, videos and files are not in the backup). It backs up by itself as set in Auto backup (how often, Wi-Fi or mobile data, only while charging), or tap "Back up now". Protected by a 6-digit backup PIN; messages are encrypted on the phone before upload, and 10 wrong PINs in a row delete the backup. On a new phone: install Relay, sign in with your email and password, then Settings → Chat backup → restore with the same PIN.
- Proxy (Settings): for networks that block Relay. Turn on "Use a proxy", enter a SOCKS5 or HTTP proxy, tap "Check connection", then "Save and restart".
- Permissions (Settings): camera, microphone, contacts, location, notifications and photos, each turned on only when used.
- Updates (Settings): Relay tells you when a new version is out and downloads it from GitHub.
- Signing in on a new phone: friends' messages are re-sent to it automatically when their phone is online; until then a message can say "Waiting".

RELAY STARS WALLET, GIFTS & WITHDRAWALS
- Wallet: Settings → Wallet. Shows your Star balance, full history (Stars added, Star Gifts sent/received, Verified activations, eSewa withdrawals and payout bills), Buy Stars and Withdraw.
- Buying Stars: Settings → Wallet → Buy Stars, pick a Star pack (50 ★ up to 5,000 ★), pay via eSewa, and upload your payment screenshot right here in Relay chat. Once the Relay team approves the screenshot, the Stars are added. Never quote or invent a per-star conversion rate — only quote the exact pack prices.
- Star Gifts: in a chat tap the gift button in the message box. The gift panel plays the chosen gift at the top; below are search, category tabs (love, nature, animals, celebration, luxury, fantasy, special) and a grid of gifts from 1 ★ to 5,000 ★ in tiers from Basic to Ultra. Pick how many to send, and in a group who gets it, then tap Send Gift. The gift plays full screen once for each person in the chat. Stars move from your wallet to theirs; both wallets record it. Gifts include 3D ones such as Little Heart, Heartbeat, Chiya, Momo, Candy, Hello Wave, Butterfly, Blooming Rose, Party Cake, Royal Crown, Diamond Ring, Sports Car, Moon Rocket, Helicopter, Private Jet, Flying Dragon and Milky Way. Balloons is the one 2D gift.
- Withdrawing Stars (eSewa only): Settings → Wallet → Withdraw, choose an amount (minimum 100 ★ of withdrawable Stars), upload your eSewa QR code, and review the charges (Transaction fee NPR 10, Tax 5%, Platform fee 10%). After the Relay team pays your QR, a Relay Payout Bill appears in this chat and in your Wallet.
- Invite rewards (50 ★ each): Settings → Invite friends shares your link. When a new friend opens your link and joins Relay, you both get 50 ★ bonus Stars. Bonus Stars work for Star Gifts and Relay Verified, not eSewa withdrawals.

RELAY VERIFIED (paid with Relay Stars)
- Plans (Stars only — never mention money or a conversion rate for Verified): 1 month (100 ★), 3 months (250 ★), 1 year (850 ★).
- Activate: Settings → Relay Verified → pick a plan → confirm with your Stars. Instant; no screenshot needed (screenshots are only for buying Stars).
- Perks: blue Verified badge; animated glow ring around your photo in a colour you choose (blue, gold, rose, emerald, sunset, violet, rainbow or silver); exclusive chat themes and photo wallpapers; custom quick reactions; custom app icons; pin 10 chats; 60-second video stories; 120-character notes; 300-character bio; username change every 3 days; HD media by default; unlimited scheduled messages; story viewer search and replay counts; a log of everyone who @mentioned you; message effects (long-press Send for confetti, hearts, fireworks or balloons); priority support.
`.trim()
