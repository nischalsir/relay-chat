# Antigravity: start here

The Android project builds. You own `:ui`; Claude owns everything else.

## Rules

1. Edit only `ui/src/**`. Ask for anything else (Gradle, manifest, `:app`, `:core:*`, `supabase/`) in
   `REQUESTS.md` (create it; one line each). Dependencies for `:ui` are added by Claude on request.
2. Do not run `gradle init`, create another project, or edit the mockup.
3. Keep `fun ChatApp(startTarget: StartTarget?, onTargetConsumed: () -> Unit)` in
   `ui/src/main/kotlin/com/talkora/ui/ChatApp.kt`. Replace its body.
4. Get data only from the interfaces in `core/contracts` (`com.talkora.core.contracts`), injected into
   `@HiltViewModel` classes. Read `API_CONTRACTS.md`; the Kotlin files win if they differ.
5. No Supabase, Firebase, Room or WebRTC imports, and no invented data in `:ui`.
6. Work in this folder on branch `ui/first-screens` (already checked out). Commit only `ui/` and `REQUESTS.md`.
   Claude works in a separate worktree, so do not switch branches, rebase or push.

## Build and run

Set `JAVA_HOME` to `C:\Program Files\Android\Android Studio\jbr`, then:

| Command | Result |
|---|---|
| `gradlew :app:assembleUiPreview` | App on sample data. **Use this one** |
| `gradlew :app:installUiPreview` | Same, installed as `com.talkora.com.preview` |
| `gradlew :ui:testDebugUnitTest` | UI tests |

`:app:assembleDebug` fails with a Hilt "missing binding" error once a ViewModel injects a repository. That is
expected until Claude's real implementations arrive, and shows no sample data leaks into the real app.

## Sample data (uiPreview only)

| To see | Do |
|---|---|
| Signed in | Any email and password |
| Wrong password | Password `wrong` |
| Verification and profile setup | An email containing `new`, or register; code `000000` |
| Username taken | `asha` |
| Failed message and retry | Chat with Ben T. |
| Voice, image, missed call, deleted message | Chat with Asha R. |
| Long name, 99+, paging | Chat with "Carla..." |
| Online / hidden presence | Asha / Dev K. (search `dev`) |
| Outgoing call | Call anyone; connects after about 3 seconds |

Not simulated: real audio, video, files, photos, notifications and incoming calls. `MediaRef` images show
nothing until Claude's Coil fetcher arrives, so design a placeholder.

## Order

1. Theme and components from the mockup (it shows iPhone frames; leave those out).
2. Chats list. 3. Conversation. 4. Sign-in, register, code entry, profile setup.
5. Search and new chat, profile, settings. 6. Media viewer, voice recorder. 7. Calls and call history.

`API_CONTRACTS.md` section 9 lists every required screen and what to hide.
