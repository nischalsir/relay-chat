# Relay

A private chat app for Android: messages, photos, videos, voice messages, GIFs, audio and video calls.

## Install

1. Open the [latest release](https://github.com/nischalsir/relay-chat/releases/latest) on your Android phone.
2. Under **Assets**, tap `Relay-<version>-arm64.apk` to download it. That fits almost every phone from the last several years. If it won't install, your phone is older: use `Relay-<version>-arm32.apk` instead.
3. Open the downloaded file. If Android asks, allow your browser or file manager to **install unknown apps**.
4. Open Relay, make an account, and search for your friends by their username.

Updating: install the newer APK over the old one. Your chats stay.

Relay needs Android 8.0 or newer.

## What it does

- Text, photos and videos (several at once, with captions), documents, locations and contacts
- Voice messages with pause while recording, play speeds and play-once
- GIFs, stickers and memes (search powered by KLIPY), your own stickers, and a photo editor (crop, rotate, draw, text, emoji)
- Audio and video calls, switching an audio call to video, floating video window
- Replies, reactions, editing, unsend, forwarding, pinned and starred messages, search in a chat
- Disappearing messages, view-once photos, videos and voice messages, scheduled messages, link previews, message info
- Chat lock and app lock with your fingerprint, face or PIN
- Call history you can clear, chat themes and backgrounds, text size, notification sound per chat, QR code to add friends

## Privacy, honestly

- Messages and media travel encrypted (HTTPS) and are stored on Relay's server. **They are not yet end-to-end encrypted**: whoever runs the server could read them.
- End-to-end encryption with the Signal protocol is being built. Since version 0.11 every phone has its own Signal keys and can read end-to-end encrypted messages; sending them switches on in a coming version, once photos, editing and search work encrypted too.
- Calls are encrypted end to end by WebRTC; when a direct connection is not possible they pass through a Cloudflare relay, which cannot read them.
- Only people you have accepted can call you or see when you are online.

## Building it yourself

The app is Kotlin and Jetpack Compose; the server is Supabase (`supabase/` holds the database migrations, tests and functions).

Put these in `local.properties` (never commit it): `talkora.supabaseUrl`, `talkora.supabaseKey` (the publishable key), `talkora.fcmAppId`, `talkora.fcmApiKey`, `talkora.fcmProject`, `talkora.fcmSender`, and optionally `talkora.klipyKey`. Then run `./gradlew :app:assembleDebug`.

Progress and test results are in [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

## Licence

Relay is free software under the [GNU Affero General Public License v3](LICENSE), because it uses Signal's [libsignal](https://github.com/signalapp/libsignal), which is licensed the same way.
