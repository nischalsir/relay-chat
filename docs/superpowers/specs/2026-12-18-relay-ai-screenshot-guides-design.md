# Relay AI answers with step-by-step screenshots

## Why
The owner wants Relay AI to show how to do things, not only say it: a reply about a task comes with the
screens to tap, in order, like a help article. Approved in conversation on 2026-12-18 ("ok").

## What a person sees
- They ask Relay AI how to do something ("how do I start a channel").
- The reply's words come first, then a row of numbered phone screenshots with a one-line caption under each
  ("1. Chats ⋯ → Channels"). Tapping one opens the screenshots full screen, swipeable, captions under them.
- Questions with no matching guide get words only, as today. Apps older than the release that adds this show
  the words only.

## Goals
- About 15 guides covering the tasks people ask about most: start a channel, delete account, keep account,
  video message, group call, buy Stars, withdraw Stars, get Verified, chat backup, add a friend, app lock,
  hidden locked chats, story highlight, QR card, change username.
- The model chooses which guide fits; it can only choose from the fixed list, so it can never show a wrong
  or invented picture.

## Non-goals / anti-goals
- No screenshot may show the owner's account, friends, chats, email or phone number. They come from a
  separate demo account on an emulator.
- No new storage bucket and no public files: screenshots live in the private `relay-files` bucket under
  `guides/<guide-id>/<n>.png`, readable by signed-in users like announcement pictures.
- Not generated per user and not live: a fixed set, re-captured when screens change.

## Approaches
1. **The model names a guide id; the server attaches its steps (chosen).** The guide list (id, title, steps
   with picture path and caption) lives in the relay-ai function. The model ends its reply with
   `[guide: <id>]` when one fits; the function removes that line, checks the id is in the list, and sends the
   steps with the reply. Accurate (the model understands the question) and safe (closed list).
2. Keyword matching in the function. Cheaper but brittle with Nepali or Romanized Nepali questions.
3. The model writes picture paths itself. Rejected: it could invent paths.

## How it's built
- Database: `relay_ai_reply` gets an optional `p_steps jsonb` (default `[]`), stored in the message payload as
  `steps` (at most 8). The old 5-argument signature is replaced, not overloaded.
- Function: `guide.ts` gets `GUIDES` (id → title, steps); the system prompt lists the ids and titles and the
  `[guide: id]` rule; `pickGuide(reply)` strips the marker and returns the steps. Tested in Deno.
- App: `OfficialMessage.steps: List<GuideStep(image: MediaRef, caption: String)>` parsed from `steps`
  (`relay-files/<path>`); Relay chat draws the numbered strip under an AI reply and a full-screen pager.
  Parsing tested in `RelayMessagesTest`.
- Screenshots: release build on the `streamix_phone` emulator, signed in to the demo account; status bar
  cropped, scaled to 720 px wide PNG, uploaded to `relay-files/guides/...`.
- Ships in 2.9.0 (not yet released).

## Left to the builder
Thumbnail size and pager styling (follow the existing announcement card look); exact captions.
