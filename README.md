# Relay

A private chat app for Android: messages, photos, videos, voice messages, GIFs, audio and video calls.

## Install

1. Open the [latest release](https://github.com/nischalsir/relay-chat/releases/latest) on your Android phone.
2. Under **Assets**, tap `Relay-<version>-arm64.apk` to download it. That fits almost every phone from the last several years. If it won't install, your phone is older: use `Relay-<version>-arm32.apk` instead.
3. Open the downloaded file. If Android asks, allow your browser or file manager to **install unknown apps**.
4. Open Relay, make an account, and add your friends in the **Friends** tab by their username or QR code. Once they accept, you can chat and call.

Updating: install the newer APK over the old one. Your chats stay.

Relay needs Android 8.0 or newer.

## What it does

- Friends: add people by username or QR code; chats and calls are only between friends
- Text, photos and videos (several at once, with captions), documents, locations and contacts
- Voice messages with pause while recording, play speeds and play-once; unsent words and voice messages stay as drafts
- GIFs, stickers and memes (search powered by KLIPY), your own stickers, and a photo editor (crop, rotate, draw, text, emoji)
- Audio and video calls, switching an audio call to video, floating video window
- Replies, reactions, editing, unsend, forwarding, pinned and starred messages, search in a chat
- Disappearing messages, view-once photos, videos and voice messages, scheduled messages, link previews, message info
- Chat lock and app lock with your fingerprint, face or PIN
- Call history you can clear, chat themes and backgrounds, text size, notification sound per chat, QR code to add friends

## Privacy, honestly

- **Messages are end-to-end encrypted** with the Signal protocol (libsignal) from version 0.12: texts, photos, videos, voice messages, documents, stickers, GIFs, locations, link previews, edits and scheduled messages. Only the phones in the chat can read them; Relay's server stores scrambled envelopes and scrambled files, without names, types or captions.
- Each phone has its own keys. A message goes encrypted only when every phone in the chat runs 0.12 or newer; until the other person updates, it goes the old way (encrypted on the way, but readable on the server).
- What the server still knows: who talks to whom and when, how big messages are, reactions and read receipts.
- Search runs on your phone. Messages from before encryption stay readable on the server for now.
- Calls are encrypted end to end by WebRTC; when a direct connection is not possible they pass through a Cloudflare relay, which cannot read them.
- Only your friends can message you, call you or see when you are online.

## Building it yourself

The app is Kotlin and Jetpack Compose; the server is Supabase (`supabase/` holds the database migrations, tests and functions).

Put these in `local.properties` (never commit it): `talkora.supabaseUrl`, `talkora.supabaseKey` (the publishable key), `talkora.fcmAppId`, `talkora.fcmApiKey`, `talkora.fcmProject`, `talkora.fcmSender`, and optionally `talkora.klipyKey`. Then run `./gradlew :app:assembleDebug`.

Progress and test results are in [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

## Licence

Relay is free software under the [GNU Affero General Public License v3](LICENSE), because it uses Signal's [libsignal](https://github.com/signalapp/libsignal), which is licensed the same way.
