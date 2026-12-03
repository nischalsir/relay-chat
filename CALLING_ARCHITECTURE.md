# Calling Architecture

Status: built, see IMPLEMENTATION_STATUS.md. Section 10 is not met: no TURN account, not tested on two phones.

## 1. Options

| | A. Peer-to-peer WebRTC + managed TURN (recommended) | B. LiveKit Cloud | C. Peer-to-peer + own coturn |
|---|---|---|---|
| Media path | Direct; relayed when needed | Always through a server | Direct; relayed when needed |
| Suits 1:1 | Best | Works; more than needed | Best |
| Group calls later | Needs a new media server | Ready | Needs a new media server |
| Our effort | Signalling, reconnection, quality | Lowest | A, plus running servers |
| Published price | Cloudflare: 1,000 GB/month free, then $0.05/GB | Free plan: 5,000 WebRTC min and 50 GB/month | Server and bandwidth |

Price sources: [Cloudflare](https://developers.cloudflare.com/realtime/turn/faq/),
[LiveKit](https://livekit.com/pricing), seen through search on 2026-12-01. Confirm before signing up.

**Recommendation: A with Cloudflare Realtime TURN.** If group calls become a firm requirement before
Phase 7, choose B instead. **Opening any account needs the owner's approval.**

## 2. WebRTC library

| | `io.github.webrtc-sdk:android` | `io.getstream:stream-webrtc-android` |
|---|---|---|
| Latest | 150.7871.09 (2026-11-26) | 1.3.10 (2025-09-11) |
| 16 KB ELF alignment, 64-bit | Yes (`0x4000`, inspected) | Yes (`0x4000`, inspected) |
| Manifest minSdk | 21 | 21 |

**`webrtc-sdk`**, because WebRTC needs regular security updates (BSD 3-Clause). ELF alignment is
necessary but not sufficient: APK alignment and runtime are still to be tested on a 16 KB device image.

## 3. Roles

| Job | Component |
|---|---|
| Call record and state | Postgres `calls`, written only by database functions |
| Offer, answer, ICE candidates | `send_signal` stores them; a Realtime hint tells the peer to fetch. Sealed (0.18.0): the caller makes a key per call, locks it with the chat's Signal sessions for each of the callee's phones and sends it with the offer; every offer, answer and candidate is AES-GCM sealed with it, tied to the call, the kind and the sender. The server can neither read nor change setup, so it can't swap the DTLS fingerprints. Used when all of the callee's phones are level 3; a callee whose caller's phones all are refuses readable setup |
| Ringing | High-priority FCM |
| Audio and video | WebRTC, never the database |
| System integration, audio routing, Bluetooth | `core-telecom` |
| Staying alive in background | `phoneCall` foreground service + `CallStyle` notification |
| NAT traversal | STUN, then TURN over UDP, TCP and TLS 443 |

## 4. State machine

```
            start_call
               |
            RINGING --- decline_call --> DECLINED
            |  |  \---- caller ends ---> CANCELLED
            |  \------- 45 s task -----> MISSED
        accept_call
            |
        CONNECTING --- 30 s, no media -> FAILED
            |
          ACTIVE <---> RECONNECTING --- 30 s --> FAILED
            |
         end_call ----> ENDED
```

The server owns `RINGING`, the accepted state and the final states. `CONNECTING`, `ACTIVE` and `RECONNECTING` are
local, derived from WebRTC. Transitions lock the call row, so of several callee devices the
first to accept wins and the rest stop ringing. A callee already in a call yields `BUSY`.

If both people call each other at once, the second `start_call` returns the existing call.

A caller whose app dies while ringing is handled by the expiry job, which runs every 5 seconds. A peer that dies mid-call is
detected by the other side's ICE timeout, which calls `end_call`.

## 5. Flow

1. Caller grants microphone (and camera), then calls `start_call`. It checks membership, blocks, rate
   limit and busy state, creates the record with a 45-second expiry, and queues the push.
2. Caller gets ICE servers, creates the offer and writes it.
3. Callee device rings: Telecom, `CallStyle`, and full-screen if allowed.
4. Answer: the callee may need to grant permissions first. `accept_call` then runs, followed by the answer
   and trickled candidates.
5. Media flows. Either side ends; the server writes the final state and a `call` message to the chat.

## 6. TURN credentials

The `ice-servers` Edge Function checks that the caller is a participant of a live call, requests short-lived
credentials from Cloudflare with a key held as a function secret, and returns them with a 2-hour lifetime. The key never
reaches the app. Longer calls refresh before expiry.
[Docs](https://developers.cloudflare.com/calls/turn/generate-credentials)

## 7. Reconnection

On `DISCONNECTED`, wait 3 seconds, then restart ICE. The caller alone makes restart offers, which avoids
collisions; the callee may request one. A network change triggers a restart at once. After 30 seconds
without media the call ends as `FAILED`. Poor video drops resolution first, then video.

## 8. Controls

Mute, camera on/off, front/rear, speaker/earpiece/Bluetooth/wired, end, duration. Routes come from
Telecom endpoints. Duration counts from first media. The proximity sensor blanks the screen in earpiece
audio calls. Camera capture stops when the app is in the background unless Picture-in-Picture is active.

## 9. Permissions

`RECORD_AUDIO`, `CAMERA`, `POST_NOTIFICATIONS`, `MANAGE_OWN_CALLS`, `FOREGROUND_SERVICE`,
`FOREGROUND_SERVICE_PHONE_CALL`, `USE_FULL_SCREEN_INTENT`, `BLUETOOTH_CONNECT`. Whether microphone and
camera foreground-service types are also needed for background capture is confirmed in Phase 7.

## 10. Done means

Tested on two physical phones: same Wi-Fi; Wi-Fi to mobile data; **relay-only** (forced TURN); Wi-Fi
dropped mid-call; app closed and screen locked; two callee devices; a phone call interrupting; Bluetooth;
permissions denied; airplane mode; and a 30-minute call. Until then calling is not described as
production-ready.
