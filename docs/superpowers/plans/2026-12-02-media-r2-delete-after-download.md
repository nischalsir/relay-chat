# Chat files on R2, deleted once delivered: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** New chat files go to a private Cloudflare R2 bucket through signed links, and leave the server once every receiving phone has them (or after 30 days); phones keep them permanently and show "Expired" when a file is gone.

**Architecture:** A `media-link` Edge Function signs short-lived R2 links after database checks (`allow_upload`, `upload_done`, `allow_download`). The database records uploads and per-phone receipts and queues files for deletion (`file_deletions.store`). The app uploads/downloads through those links, keeps chat files in `filesDir`, and reports receipts.

**Tech Stack:** Postgres/pgTAP (Supabase), Deno Edge Functions with `npm:aws4fetch`, Kotlin/Android (supabase-kt, OkHttp), Jetpack Compose.

**Spec:** `docs/superpowers/specs/2026-12-02-media-r2-delete-after-download-design.md`

## Global Constraints

- R2 bucket `relay-chat-media`, private. Secrets only as Edge Function secrets: `R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_BUCKET`. Never in the APK, `local.properties` committed files, or git.
- Object key = today's path `{conversation}/{sender}/{message}/{file}`.
- Signed links live 5 minutes (300 s).
- Server cap per file: 50 MB (52428800 bytes), flat for encrypted files. Plain media keep per-kind checks (image 10 MB, thumbnail < 512 KB).
- 30 days after `sent_at`, undelivered files are deleted.
- Avatars stay in Supabase Storage and in `cacheDir`.
- Everyone updates: the server accepts new chat files only through `private.uploads`. Media without an `uploads` row are downloaded from Supabase `chat-media` (old files).
- User-facing copy: bubble label `Expired`; tap explanation `This {photo|video|voice message|file} is no longer on the server. Ask {name} to send it again.`
- Every SQL function follows the repo pattern: `private.x` holds the logic (`security definer set search_path = ''`), `public.x` is a `security invoker` wrapper; revoke from `public, anon, authenticated`, grant to whoever needs it.
- Work on branch `media/r2-delete-after-download` (worktree `C:\dev\talkora-r2`). Another session commits to `main`; rebase before release.

## Review Focus

1. Upload retried after a dropped connection: `allow_upload` and `upload_done` called twice for the same path succeed (Task 2, Task 3).
2. A phone added after the message was sent is not in its envelopes: it never blocks deletion, and gets `gone` → `Expired` (Task 2, Task 5).
3. Unsend after the files are already gone: no error, no double queue; the receiver's local copy is still removed (Task 2).
4. Download interrupted halfway: no receipt is sent, the server keeps the file, a retry works (Task 5).
5. Upgrade from 0.14 with chat files in `cacheDir/stored`: they still show as downloaded, without re-downloading (Task 5).

---

### Task 1: R2 bucket, token and secrets (setup, no code)

**Files:** none (`IMPLEMENTATION_STATUS.md` note in Task 7).

- [ ] **Step 1:** With the Cloudflare MCP (or `npx wrangler r2 bucket create relay-chat-media`), create bucket `relay-chat-media`. Verify it is listed and has no public access / r2.dev URL.
- [ ] **Step 2:** The owner creates an R2 API token in the dashboard: R2 → Manage API tokens → *Object Read & Write*, limited to `relay-chat-media`. (Ask the owner; Claude does not see the secret.)
- [ ] **Step 3:** The owner runs, in the repo (`! ` prefix in Claude Code):
  `npx supabase secrets set R2_ACCOUNT_ID=… R2_ACCESS_KEY_ID=… R2_SECRET_ACCESS_KEY=… R2_BUCKET=relay-chat-media`
  Verify: `npx supabase secrets list` shows the four names.

### Task 2: Database: uploads, downloads, receipts, expiry, cleanup queue

**Files:**
- Create: `supabase/migrations/20261202150000_r2_media.sql`
- Create: `supabase/tests/r2_media_test.sql`
- Modify: `supabase/tests/media_test.sql`, `supabase/tests/e2e_test.sql` (replace `insert into storage.objects ('chat-media', …)` set-ups with `allow_upload` + `upload_done`; keep their assertions)

**Interfaces (produces):**
- Tables: `private.uploads (path text primary key, user_id uuid not null, size bigint not null, mime text not null, at timestamptz default now(), done boolean default false)`; `private.media_receipts (message_id uuid references private.messages on delete cascade, user_id uuid, device_id int not null default 0, at timestamptz default now(), primary key (message_id, user_id, device_id))` (0 = plain message, any phone); `private.messages.files_gone_at timestamptz`; `private.file_deletions.store text not null default 'supabase' check (store in ('supabase','r2'))`.
- `public.allow_upload(path text, size bigint, mime text) returns void`: caller is authenticated. Same rules as today's `private.can_add_media` (own folder, member, may reach) and `size between 1 and 52428800`, else `invalid_media` / `too_large`. Inserts into `uploads`; a repeat by the same user is a no-op.
- `public.upload_done(path text, size bigint) returns void`: **service_role only**. Marks done when `size` equals the recorded size; otherwise deletes the row and raises `invalid_media`.
- `public.allow_download(path text) returns text`: authenticated. `'r2'` if an `uploads` row exists, `'supabase'` if not; raises `not_found` when `private.can_read_media(path)` is false; raises `gone` when the message's `files_gone_at` is set or the path is in `file_deletions`.
- `public.media_received(path text, device_id int default null) returns void`: authenticated. Finds the message whose `media->>'path' = path` and the caller can read; ignores thumbnails, preview pictures and `media->>'once' = 'true'`. Records a receipt (`coalesce(device_id, 0)`), then `private.settle_files(message)`.
- `private.settle_files(message uuid)`: retires the files when every required receipt exists. Required: encrypted → every `(user_id, device_id)` in `private.message_envelopes` for the message *at send time* (envelopes are deleted after delivery, so record the list: add `private.media_recipients (message_id, user_id, device_id)` filled by `send_encrypted` for messages with files); plain → every member except the sender, any device.
- `private.retire_files(message uuid)`: queues `path`, `thumb_path`, `preview->>'image_path'` into `file_deletions` with `store = case when exists (uploads row) then 'r2' else 'supabase' end`, `on conflict do nothing`; sets `files_gone_at = now()`. Does not touch `media` or `change_seq`.
- `private.expire_files()`: `retire_files` for messages with media, `files_gone_at is null`, `sent_at < now() - interval '30 days'`. Cron `select cron.schedule('expire-files', '37 3 * * *', 'select private.expire_files()')`.
- `public.files_to_remove(batch int) returns table (path text, store text)` (drop and recreate both wrappers): `file_deletions` rows; R2 `uploads` rows older than 1 day that no message uses; the old `storage.objects` scan for `chat-media` (store `supabase`). `public.files_removed(paths text[])` also deletes matching `uploads` rows.
- Replace: `private.check_encrypted_file` and `private.check_media` require `exists (select 1 from private.uploads u where u.path = … and u.user_id = uid and u.done)`; `check_media` reads size/mime from `uploads` instead of `storage.objects.metadata`. `drop_unsent_media` and `open_once` queue through `retire_files` (or set `store` the same way). Take the latest definitions from `20261202092735_e2e_media.sql`, `20261202015926_voice_pins.sql`, `20261201154510_media.sql`, `20261201185910_view_once.sql`, `20261202033904_round9.sql` and change only these parts.
- Drop the `add chat media` insert policy on `storage.objects` (old phones can no longer upload).

- [ ] **Step 1: Write `r2_media_test.sql`** (pgTAP, copy the set-up of `media_test.sql`: users a, b, c; a and b share a chat; b has two phones). Tests:
  - `allow_upload` by a member into their own folder lives; into b's folder, by c, at root, and `size = 52428801` throw (`invalid_media`, `too_large`); calling it twice lives (**Review Focus 1**).
  - `upload_done` as `authenticated` throws `42501`; as service_role with a wrong size throws `invalid_media` and removes the row; correct size twice lives.
  - `send_encrypted` with a path not `done` throws `invalid_media`; with a done path succeeds and fills `media_recipients` for b's two phones and a's other phones.
  - `allow_download`: c → `not_found`; b → `'r2'`; a path with no uploads row in a readable message → `'supabase'`.
  - `media_received` from b phone 1 → files not queued; from b phone 2 → `file_deletions` has path and thumb with `store = 'r2'`, `files_gone_at` set, `allow_download` → `gone`.
  - A receipt from a phone not in `media_recipients` (phone 3, registered after sending) does not count and does not throw (**Review Focus 2**).
  - `media_received` with a thumbnail path or for a view-once message records nothing.
  - Unsend after retire: lives, `file_deletions` count for that message unchanged (**Review Focus 3**).
  - `expire_files()` with `sent_at` moved back 31 days queues; 29 days does not.
  - `files_to_remove` returns an unused R2 upload older than a day with `store = 'r2'`; `files_removed` deletes its `uploads` row.
- [ ] **Step 2: Run** `npx supabase test db` (local stack; `npx supabase start` first). Expected: `r2_media_test.sql` fails (functions missing).
- [ ] **Step 3: Write the migration** to the interfaces above.
- [ ] **Step 4: Update `media_test.sql` and `e2e_test.sql` set-ups**, then run `npx supabase db reset && npx supabase test db`. Expected: all files pass (previous total 581 plus the new tests).
- [ ] **Step 5: Commit** `git add supabase && git commit -m "Server: chat files recorded for R2, deleted once every phone has them or after 30 days"`

### Task 3: `media-link` Edge Function

**Files:**
- Create: `supabase/functions/media-link/index.ts`, `supabase/functions/media-link/r2.ts`, `supabase/functions/media-link/r2_test.ts`

**Interfaces:**
- Consumes: `allow_upload`, `upload_done`, `allow_download` (Task 2).
- Produces: `POST /functions/v1/media-link`, user auth (same `withSupabase({ auth: 'user' })` pattern as `ice-servers`). Body and answers:
  - `{ "action": "upload", "path", "size" }` → `200 { "url" }` (signed PUT, 300 s). Calls `allow_upload(path, size, 'application/octet-stream' or body.mime)`.
  - `{ "action": "done", "path" }` → HEAD the object with the signing client; `upload_done(path, contentLength)` via a service-role client; `200 { "ok": true }`; `404 { "error": "not_uploaded" }` if HEAD is 404.
  - `{ "action": "download", "path" }` → `allow_download`; `'r2'` → `200 { "url" }` (signed GET, 300 s); `'supabase'` → `200 { "legacy": true }`; `gone` → `410 { "error": "gone" }`; `not_found` → `403`.
  - Database errors `invalid_media`/`too_large` → `400 { "error": <code> }`. Missing R2 secrets → `503 { "error": "storage_not_configured" }`.
- `r2.ts`: `export function objectUrl(account: string, bucket: string, path: string): string` (`https://{account}.r2.cloudflarestorage.com/{bucket}/{path}`, each path segment URI-encoded); `export async function signedUrl(client: AwsClient, url: string, method: 'GET' | 'PUT', seconds: number): Promise<string>` (`aws: { signQuery: true }`, `X-Amz-Expires`); `export function validPath(path: unknown): path is string` (the same regex as `private.media_conversation`).

- [ ] **Step 1: Write `r2_test.ts`** (Deno): `objectUrl` encodes segments; `signedUrl` for PUT contains `X-Amz-Expires=300`, `X-Amz-Signature=` and `X-Amz-Credential=` with region `auto` and service `s3`; `validPath` accepts a 3-UUID path with `thumb.jpg` and rejects `../x`, missing segments and 81-character names.
- [ ] **Step 2: Run** `deno test supabase/functions/media-link/`. Expected: FAIL (module missing).
- [ ] **Step 3: Implement `r2.ts` and `index.ts`.** `AwsClient({ accessKeyId, secretAccessKey, service: 's3', region: 'auto' })` from `npm:aws4fetch@1`.
- [ ] **Step 4: Run** `deno test supabase/functions/media-link/` → PASS; `deno check supabase/functions/media-link/index.ts` → no errors.
- [ ] **Step 5: Commit** `git commit -m "media-link: short-lived R2 links after the database says yes"`

### Task 4: `storage-cleanup` deletes from R2 too

**Files:** Modify `supabase/functions/storage-cleanup/index.ts`; Create `supabase/functions/storage-cleanup/cleanup.ts`, `cleanup_test.ts`.

**Interfaces:** Consumes `files_to_remove(batch) → {path, store}[]`, `files_removed(paths)`, `objectUrl`/`AwsClient` from `../media-link/r2.ts`. Produces `export function split(rows: {path: string, store: string}[]): { r2: string[], supabase: string[] }`.

- [ ] **Step 1: Test** `split` groups by store and ignores unknown stores.
- [ ] **Step 2: Run** `deno test supabase/functions/storage-cleanup/` → FAIL.
- [ ] **Step 3: Implement.** R2 paths: `DELETE` each object (at most 10 at once); 204 and 404 count as removed. Supabase paths: `db.storage.from('chat-media').remove` as now. Call `files_removed` with every removed path. If R2 secrets are missing, leave R2 rows queued.
- [ ] **Step 4: Run** `deno test supabase/functions/` → all PASS.
- [ ] **Step 5: Commit** `git commit -m "Cleanup removes R2 files as well as old Supabase files"`

### Task 5: App data layer: R2 transfers, permanent files, receipts, expiry

**Files:**
- Create: `core/data/src/main/kotlin/com/talkora/core/data/R2Files.kt`
- Modify: `core/data/src/main/kotlin/com/talkora/core/data/StoredImages.kt` (`StoredFiles`), `MediaOutbox.kt`, `e2e/E2eRemote.kt` (`upload`), `DataModule.kt`, `core/contracts/src/main/kotlin/com/talkora/core/contracts/Messaging.kt` (`TransferState`), `core/testing/.../InMemoryMediaAndCalls.kt` if it matches on `TransferState`
- Test: `core/data/src/test/kotlin/com/talkora/core/data/R2FilesTest.kt`, `core/data/src/test/kotlin/com/talkora/core/data/StoredFilesFolderTest.kt`; extend `core/data/src/androidTest/kotlin/com/talkora/core/data/MessagingTest.kt`

**Interfaces:**
- Produces in contracts: `data object Expired : TransferState`.
- `internal class R2Files(private val client: SupabaseClient, private val http: OkHttpClient)`:
  - `suspend fun upload(path: String, file: File, progress: (Float) -> Unit)`: `media-link` upload → PUT with a progress-reporting `RequestBody` (`application/octet-stream`) → `media-link` done. A 400 `invalid_media` on upload for a path already done counts as success.
  - `suspend fun open(path: String): Opened` where `sealed interface Opened { data class Url(val url: String); data object Legacy; data object Gone }`.
  - `suspend fun received(path: String, device: Int?)`: `rpc("media_received")`; failures are swallowed and logged (retried on the next download of anything).
- `StoredFiles`: chat files (`chat-media/…`) live in `File(context.filesDir, "media")`; other paths stay in `cacheDir/stored`. `kept(path)` checks the new folder, then the old `cacheDir/stored/<sha>`; if found there it is moved (rename, else copy+delete) (**Review Focus 5**). `download(path)`: `Opened.Url` → stream with OkHttp; `Legacy` → today's `downloadAuthenticated`; `Gone` → write marker `<sha>.gone` and throw `MediaGone`. After a successful decrypt and rename of a `chat-media` file, call `r2.received(path, keys?.local()?.deviceId)`. New `fun gone(path: String): Boolean`. `clear()` also clears the new folder.
- `MediaOutbox.transfer(path)`: `Ready` if kept, `Expired` if `files.gone(path)`, else as now. `copyFor` throws `MediaFailure(AppError.NotFound)` when either file is gone. `MediaOutbox.upload` and `E2eRemote.upload` call `R2Files.upload`.
- `StoredMediaRepository.observeTransfer` returns `Expired` the same way.

- [ ] **Step 1: Write JVM tests.** `R2FilesTest` (OkHttp `MockWebServer`, add `testImplementation(libs.okhttp.mockwebserver)` to `core/data/build.gradle.kts` and the version catalog): the progress body reports a last value of `1f` and sends the file's exact bytes; a 410 answer to open maps to `Opened.Gone`; `{legacy:true}` maps to `Legacy`. `StoredFilesFolderTest`: a `chat-media/…` path resolves under the files folder and `avatars/…` under the cache folder; a file placed at the old cache location is reported kept and is moved.
- [ ] **Step 2: Run** `./gradlew :core:data:testDebugUnitTest --tests '*R2FilesTest*' --tests '*StoredFilesFolderTest*'` → FAIL.
- [ ] **Step 3: Implement** to the interfaces. Give `StoredFiles` the two folders as constructor parameters (`filesRoot: File = context.filesDir`) so the folder test needs no Android context.
- [ ] **Step 4: Run** `./gradlew :core:data:testDebugUnitTest` → PASS (all).
- [ ] **Step 5: Extend `MessagingTest`** (instrumented, cloud project, after Tasks 2-4 are deployed in Task 7 Step 1): a sends a photo and a video; b downloads both → files open with the right bytes; `allow_download` for a's path now answers `gone`; b opens them again with the network off (kept). An interrupted download (cancel the coroutine halfway) sends no receipt and a retry succeeds (**Review Focus 4**). Unsend → b's copy removed. A third phone of b registered after sending sees `Expired` (**Review Focus 2**).
- [ ] **Step 6: Commit** `git commit -m "App: files through R2 links, kept for good on the phone, receipts, Expired"`

### Task 6: UI: Expired

**Files:** Modify `ui/src/main/kotlin/com/talkora/ui/conversation/MessageBubbles.kt` (every `when` on `TransferState`, lines ~478-761), `ConversationScreen.kt` / `MessageActionSheets.kt` (forward, save, share entries), strings where the module keeps them. Test: `ui/src/test/…` next to the existing conversation tests.

**Interfaces:** Consumes `TransferState.Expired` (Task 5). Produces nothing new.

- [ ] **Step 1: Test** (existing UI test style in `ui/src/test`): a photo message with `transfer = Expired` shows the text `Expired` and no download button; tapping it shows `This photo is no longer on the server. Ask Sam to send it again.`; the message menu for it has no Forward, Save or Share. Same label for a video and a voice message.
- [ ] **Step 2: Run** `./gradlew :ui:testDebugUnitTest` → FAIL.
- [ ] **Step 3: Implement.** Expired shows the thumbnail if the phone has it, else the current placeholder, with a muted "Expired" badge where the download icon is; the voice bubble shows "Expired" instead of play.
- [ ] **Step 4: Run** `./gradlew :ui:testDebugUnitTest :app:assembleDebug` → PASS / BUILD SUCCESSFUL.
- [ ] **Step 5: Commit** `git commit -m "Expired photos, videos and voice messages say so and offer no forward"`

### Task 7: Deploy, verify, release 0.15.0

**Files:** Modify `app/build.gradle.kts` (`versionCode`, `versionName`), `IMPLEMENTATION_STATUS.md`, `SUPABASE_SCHEMA.md` (storage section), `README.md` only if it describes storage.

- [ ] **Step 1: Deploy.** `npx supabase db push` (review the listed migration first), `npx supabase functions deploy media-link storage-cleanup`. Verify: `curl` `media-link` without a token → 401; the app's debug build on the emulator sends a photo and the object appears in R2 (Cloudflare MCP / `wrangler r2 object list`).
- [ ] **Step 2: Run the full suites.** `npx supabase test db` (local), `deno test supabase/functions/`, `./gradlew testDebugUnitTest`, `./gradlew :core:data:connectedDebugAndroidTest` (MessagingTest against cloud). All must pass; record counts in `IMPLEMENTATION_STATUS.md`.
- [ ] **Step 3: Rebase** on `origin/main` / local `main` (the other session's work). Take the next free version: if `main` is still `0.14.0`/20 use `0.15.0`/21, else the next one. Re-run Step 2's Gradle suites if the rebase brought changes.
- [ ] **Step 4: Release build.** `./gradlew :app:assembleRelease` (signed with `C:/Users/nisch/.talkora/talkora-release.jks`); install on the emulator; two accounts: photo and video both ways, download, server copy gone, unsend.
- [ ] **Step 5: Secret scan** of the diff (`git diff main --stat`, grep for `R2_`, `secret`, `token`, keys): only names, no values.
- [ ] **Step 6: Merge to `main`, push** `origin main`, `gh release create v0.15.0 Relay-0.15.0.apk` with notes: "Photos, videos and voice messages now leave the server once your friend has them, and stay on your phone. Files nobody downloads expire after 30 days. Everyone needs this update to send or receive new photos." 
- [ ] **Step 7:** Remove the worktree (`git worktree remove ../talkora-r2`).
