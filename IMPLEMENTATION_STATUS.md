# Implementation Status

Updated 2026-12-01. **No application code exists. Nothing is implemented, deployed or tested.**

States: Not started / In progress / Built, untested / Tested / Blocked.

| Phase | State | Needs |
|---|---|---|
| 1. Inspection and architecture | v2 (Supabase) drafted, awaiting approval | Owner approval |
| 2. Supabase configuration and authentication | Not started | Docker running, CLI decision, folder location |
| 3. Profiles and conversations | Not started | Phase 2 |
| 4. Real-time messaging | Not started | Phase 3 |
| 5. Photo, video and voice | Not started | Phase 4 |
| 6. Notifications | Not started | Firebase project, FCM service account, hosted Supabase |
| 7. Calls | Not started | TURN account, two physical phones |
| 8. Security, testing, optimisation | Not started | Distribution decision |
| 9. Production preparation | Not started | Custom SMTP, plan decision |

Phase 2 was "Firebase configuration" in the brief. Phases 2-5 can be built and tested on a local Supabase
stack; local email goes to a test inbox.

## Phase 1 detail

Done: inspection; official Firebase, Android and Supabase checks; WebRTC ELF alignment inspection; Git
repository; redesign for Supabase.

Not done: nothing compiled, so library versions are unproven together. Policies are specified, not
written. Antigravity has not reviewed the contracts. The name Talkora was checked only by a web search and
by Play listing lookups for `com.talkora.com` and `com.talkora`; no trademark check was made.

## Git

Branch `main`: baseline. Branch `phase-1/supabase-architecture`: this redesign. No remote is configured.
Commits use the GitHub no-reply address, set for this repository only.

## Test log

None yet.
