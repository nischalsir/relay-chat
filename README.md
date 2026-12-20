<h1 align="center">Relay</h1>

<p align="center">
  A private chat app for Android, made for friends.<br>
  End-to-end encrypted messages, voice and video calls, groups, stories and notes.
</p>

<p align="center">
  <a href="https://github.com/nischalsir/relay-chat/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/nischalsir/relay-chat?label=download&color=1f3a68"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3ddc84">
  <a href="LICENSE"><img alt="AGPL-3.0" src="https://img.shields.io/badge/licence-AGPL--3.0-blue"></a>
</p>

## Install

1. On your Android phone, open the [latest release](https://github.com/nischalsir/relay-chat/releases/latest) or the download page at [relay-chat-1fg.pages.dev](https://relay-chat-1fg.pages.dev).
2. Download `Relay-<version>-arm64.apk`, which works on almost every phone from the last several years. If it won't install, your phone is older, so use `Relay-<version>-arm32.apk`.
3. Open the downloaded file. If Android asks, allow your browser or file manager to **install unknown apps**.
4. Open Relay and make an account. Then add your friends in the **Friends** tab by username, QR code or profile link. Once they accept, you can chat and call.

**Updating:** Relay tells you when a new version is out. Tap **Update**, or install the newer APK over the old one. Your chats stay.

Relay needs Android 8.0 or newer.

## What's in it

**Chats**
- Text, photos and videos (several at once, with captions and HD), documents, locations, contacts and polls
- Voice messages you can pause while recording, play at different speeds, send as play-once, or turn into text on your phone (Android 13+)
- GIFs, stickers and memes (search powered by KLIPY), your own stickers, and a photo editor (crop, rotate, draw, text, emoji)
- Replies, reactions (double-tap for ❤️), editing for 15 minutes, unsend, forwarding, pinned and starred messages, and search inside a chat
- Disappearing messages, view-once media, scheduled messages, link previews, drafts and one-tap translation
- Chat folders, message requests, locked and hidden chats, and chat themes and wallpapers

**Groups**
- Up to 32 people, with admins, @mentions and end-to-end encryption

**Calls**
- Audio and video calls, switching an audio call to video, a floating video window, screen sharing and in-call reactions
- Call history you can clear

**Stories and notes**
- 24-hour stories with photos, videos or text, plus a full editor: text, fonts, drawing, stickers, @mentions, location, time, trimming and music
- Music for stories and notes: search songs, pick any part of a full song, choose a 5 to 30 second clip, and add an album-art song card
- Short notes on the Chats page, with a song, a background colour or a GIF
- Close Friends, a list of who viewed your story, likes and replies

**You and your account**
- Up to 5 accounts on one phone, passkey sign-in, a list of your signed-in devices, and app lock with fingerprint, face or PIN
- Chat backup locked with a 6-digit PIN, so you can read your old messages on a new phone
- Profile with a cover photo, social links and a shareable profile link
- Block screenshots, set the text size and pick a notification sound for each chat

**Relay account and Verified**
- The official **Relay** account is in everyone's friends list. It shares app news and answers to common questions, and it has Relay AI for help with the app.
- **Relay Verified** adds a blue badge, a profile ring colour, unlimited Relay AI and other extras. It is free: watch short ads in Settings > Free Verified, or invite a friend and you both get 3 days. It can't be bought.

## Privacy, honestly

- **Messages are end-to-end encrypted** with the Signal protocol (libsignal). This covers chats and groups: texts, media, voice messages, documents, stickers, GIFs, locations, polls, edits and scheduled messages. Stories are encrypted too. Only the phones in the chat can read them. Relay's server stores scrambled envelopes and scrambled files, without names, types or captions.
- Each phone has its own keys. You can compare **safety numbers** with a friend (Chat details > Encryption), and Relay tells you when a friend's number changes.
- **The Relay official chat is the exception.** It is not end-to-end encrypted, so Relay's server and the Relay team can read it. It says so with a banner. Messages you send to Relay AI go to an AI service to get an answer.
- What the server still knows: who talks to whom and when, how big messages are, and reactions and read receipts.
- Photos, videos and voice messages leave the server once your friend downloads them. Files nobody downloads expire after 30 days.
- Calls are encrypted end to end by WebRTC. When a direct connection isn't possible, they pass through a Cloudflare relay, which cannot read them.
- Only your friends can message you, call you or see when you're online.

## Building it yourself

The app uses Kotlin and Jetpack Compose. The server runs on Supabase: `supabase/` holds the database migrations, tests and edge functions. The download page lives in `web/`.

Put these in `local.properties` (never commit it): `talkora.supabaseUrl`, `talkora.supabaseKey` (the publishable key), `talkora.fcmAppId`, `talkora.fcmApiKey`, `talkora.fcmProject`, `talkora.fcmSender`, and optionally `talkora.klipyKey`. Then run:

```sh
./gradlew :app:assembleDebug
```

Progress and test results are in [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

## Licence

Relay is free software under the [GNU Affero General Public License v3](LICENSE). It uses Signal's [libsignal](https://github.com/signalapp/libsignal), which has the same licence.
