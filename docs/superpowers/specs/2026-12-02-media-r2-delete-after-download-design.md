# Chat files on Cloudflare R2, deleted from the server once delivered

Status: final draft for the owner's approval, 2026-12-02. Branch `media/r2-delete-after-download`.

## 1. Intent

Relay is a free app for friends. The owner pays nothing and wants it to stay that way. Today every photo,
video, voice note and document stays in Supabase Storage forever, and every download counts against the
Supabase Free plan's monthly egress allowance (about 5 GB), after which the project is restricted.

The owner wants WhatsApp's behaviour: a sent photo waits on the server only until the other person has it;
after that it lives only on the phones. Unsend still removes it everywhere.

**Success:** the storage bucket holds only files nobody has fetched yet (well under R2's 10 GB free), and
downloads cost nothing however many there are.

**Goals**
- Chat files go to a private Cloudflare R2 bucket instead of Supabase Storage.
- The server copy is deleted once every phone that should receive it has downloaded it, or 30 days after
  sending, whichever comes first.
- Files a phone has downloaded stay on that phone for good (until unsend, delete or uninstall).
- Unsend keeps working: server copy gone, receiver's app copy gone.
- The app says clearly when a file is no longer available ("Photo expired, ask {name} to send it again").

**Non-goals**
- Profile photos (`avatars` bucket) stay in Supabase Storage: small, permanent, shown to many.
- No backup or restore of chat files to a new phone (WhatsApp uses Google Drive for that; not now).
- No change to end-to-end encryption: R2 holds the same encrypted bytes Supabase holds today.
- No auto-download settings; tap-to-download behaves as now.

**Anti-goals (a failure even if it works)**
- A phone loses a downloaded photo because Android cleared the app's cache.
- An R2 key inside the APK, or in the public GitHub repo.
- Anyone who is not in the chat can upload to, or download from, a chat's files.
- Any part of this needing a paid plan.

## 2. Approaches

Picked by the owner in conversation:

| | A. Delete once downloaded, 30-day cap (**picked**) | B. Keep 30 days, then delete | C. Phone-to-phone, no server |
|---|---|---|---|
| Server holds | Only undelivered files | A month of everything | Nothing |
| New phone / second phone | Old files gone once delivered elsewhere | Can fetch the last month | Only while the sender is online |
| Work | Download receipts per phone | One daily job | New transfer system, unreliable |

Storage, also picked by the owner: **Cloudflare R2** over keeping Supabase Storage. R2 never charges for
downloads; Supabase Free caps them. Cost: uploads and downloads go through signed links from an Edge
Function, and the access rules move from Storage policies into that function. Cloudflare may ask for a
card on file to turn R2 on; it charges nothing within the free amounts.

## 3. Current state (what this builds on)

- Files: `chat-media` bucket, path `{conversation}/{sender}/{message}/{file}`, Storage policies
  `can_read_media` / `can_add_media` (migration `20261201154510_media.sql`).
- Encrypted messages (`send_encrypted`, `20261202092735_e2e_media.sql`) store `media.path`, `thumb_path`,
  `once` and `preview.image_path`; `check_encrypted_file` checks the object exists in `storage.objects`.
  Plain media (`check_media`) also reads the size and type from `storage.objects`.
- Recipients of an encrypted message are its rows in `private.message_envelopes` (one per user and phone,
  including the sender's other phones).
- Unsend and view once queue paths in `private.file_deletions`; `files_to_remove` (`round9`) also scans
  `storage.objects` for uploads no message uses after a day. `storage-cleanup` (Edge Function, on a
  schedule) deletes all of them through the Storage API.
- App: `MediaOutbox` uploads with supabase-kt Storage; `StoredFiles` downloads with
  `downloadAuthenticated`, decrypts, and keeps files under **`context.cacheDir`** (Android may clear it).
  Avatars (`StoredAvatars`) share that folder. Main files up to 12 MB are fetched ahead on their own
  (`fetchAhead`), and view-once files are prefetched.
  `SyncEngine` already deletes the local copy when a message is unsent or hidden.
- Forwarding (`MediaOutbox.copyFor`) uses the local copy, but fetches it from the server through
  `StoredFiles.get` when the phone does not have it.
- Cloudflare is already used for TURN: keys are Edge Function secrets (`ice-servers`).

## 4. Design

### 4.1 R2 bucket and keys
- One private bucket, `relay-chat-media`, no public access, no custom domain.
- One R2 API token limited to that bucket (object read and write). Stored only as Supabase Edge Function
  secrets: `R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_BUCKET`.
- Object key = the same path as today: `{conversation}/{sender}/{message}/{file}`.

### 4.2 `media-link` Edge Function (signed in user)
Signs short-lived (5 minute) S3 links for R2 with `aws4fetch`. Two requests:

- **upload** `{path, size, mime}` → database function `private.allow_upload` checks what `can_add_media`
  checks today (member, may reach the chat, path in the caller's own folder) plus the size limits
  , records the path in a new table `private.uploads (path, user_id, size, at, done)`, and the function
  returns a PUT link whose signature covers `content-length`, so the phone cannot upload a bigger file.
  Size cap: one flat 50 MB for every encrypted file, so the server still learns nothing about what a file
  is (as today, `application/octet-stream`); the phone keeps enforcing the per-kind limits (image 10 MB).
  Plain media keep today's per-kind checks, with the type the phone declares.
- **done** `{path}` → the function checks the object really is in R2 (HEAD, size matches) and marks the
  upload `done`. This keeps today's guarantee that a message only points at a file that was uploaded.
- **download** `{path}` → `private.allow_download` checks what `can_read_media` checks today (member, and
  a message still shows that file, or it is the caller's own upload), and returns a GET link.
  If the file was already deleted (see 4.4) it answers `410 gone`, without contacting R2.

### 4.3 Sending
- `check_encrypted_file` and `check_media` require a `done` row in `private.uploads` instead of a row in
  `storage.objects`.
- Files are uploaded before the message is sent, as now. For R2, a recorded upload no message uses
  within 24 hours is queued for deletion from `private.uploads` (the `storage.objects` scan cannot see
  R2; it stays only for the old Supabase files).
- New messages' media carry `"store": "r2"`.

### 4.4 Deleting once delivered
- New RPC `media_received(message_id, device_id)`: the phone calls it after it has downloaded and
  decrypted the **main** file (not the thumbnail) and moved it to permanent storage. Automatic
  fetch-ahead counts too, so most photos leave the server soon after the friend's phone syncs. The
  view-once prefetch never sends a receipt (view once keeps its own rule). Stored in
  `private.media_receipts (message_id, user_id, device_id, at)`.
- Who must receive it:
  - encrypted message: every `(user, device)` in its `message_envelopes`;
  - plain message: every member except the sender, any phone.
- When the last one arrives, all of the message's files (`path`, `thumb_path`, `preview.image_path`)
  are queued in `file_deletions` and the message's `files_gone_at` is set. (Envelopes are deleted once
  delivered, so the list of receiving phones is recorded at send time in `private.media_recipients`.)
- Daily job: any message older than 30 days whose files are not gone gets the same treatment.
- View once keeps its own rule (deleted after it is opened).
- `file_deletions` gains a `store` column (`r2` or `supabase`). `storage-cleanup` deletes R2 paths with
  S3 `DeleteObjects` (up to 200 per batch) and Supabase paths through the Storage API as now. A missing
  object counts as deleted.
- A phone learns a file is gone when `media-link` answers `410 gone`; it remembers that and shows
  "Expired". The message card does not change.

### 4.5 Phone: keeping files
- Chat files (and their thumbnails) move from `cacheDir/stored` to `filesDir/media`, which Android
  never clears; `StoredFiles` picks the folder by bucket, so avatars stay in `cacheDir`. Chat files
  already in the cache are moved once, on the first start of the new version.
- Uploads: `MediaOutbox` and `E2e.upload` ask `media-link` for a PUT link, then upload with progress
  (OkHttp/Ktor, same progress callback). The sender's phone keeps its own copy, as now.
- Downloads: `StoredFiles.download` asks `media-link` for a GET link and streams it, then calls
  `media_received` for main files. Thumbnails download automatically as now.
- A file the phone already has never needs the server again. When the server answers `gone`,
  `StoredFiles` reports `Expired` (not a failure), and forwarding such a file returns an error the UI
  explains instead of trying the server.

### 4.6 UI (`:ui`, `:core:contracts`)
- `TransferState` gains `Expired`. The bubble shows the thumbnail (if kept) with "Expired" instead of
  the download button; tapping explains: "This photo is no longer on the server. Ask {name} to send it
  again." Same wording for video, voice note and document.
- Forward, save and share are hidden for a file the phone does not have and cannot fetch any more.
- Unsend wording is unchanged.

### 4.7 Old files and old app versions
Decided by the owner: **everyone updates.** There is no second upload path for old phones.
- From this release the server accepts new chat files only through R2 (`private.uploads`). A phone on 0.14
  or older can no longer send files, and shows new files from updated friends as failed downloads. Text,
  calls and old files keep working on it.
- Existing files in Supabase `chat-media` are not copied. Media without `"store": "r2"` are still
  downloaded from Supabase Storage, so old photos keep opening. The 30-day rule and unsend apply to them
  too, so after 30 days Supabase `chat-media` is empty; the Supabase download fallback can then go.
- The release notes tell friends to update.

## 5. What is decided, and what is left

**Decided by the owner:** approach A; R2; photos and videos at minimum; frontend changes are in scope;
everyone updates (no old-phone upload path); ship as a GitHub release with the APK.

**Claude's calls (correct any):**
- Voice notes, documents, stickers and link-preview pictures follow the same rule, because they are in the
  same bucket and the reason (free storage) applies to them equally.
- 30-day cap, matching WhatsApp.
- A file counts as delivered only when every receiving phone has it, so a second phone is not left out.
- Profile photos stay in Supabase.
- One flat 50 MB server cap for encrypted files (the server must not learn the kind); the phone keeps
  the per-kind limits.
- The phone confirms an upload (`done`) before the message is sent.

**Left to the builder:** the S3 signing library details, the exact table and function names, batch sizes,
the shape of the one-time file move, and test layout.

## 6. Setup the owner (or Claude, once signed in) must do

1. Turn on R2 in the Cloudflare dashboard (may ask for a card; free amounts are not charged).
2. Create the bucket and a bucket-limited API token (Claude can do this through the Cloudflare MCP once
   signed in).
3. Set the four `R2_*` secrets on the Supabase project.

## 7. Testing

- Database tests: upload allowed only for members and within size; download refused for non-members and
  after `gone`; receipts from all envelope devices queue the files; a missing device does not; 30-day job.
- Edge Function tests: signed PUT refuses a bigger file; GET link works; `410` after gone.
- Android instrumented test against the cloud project: send photo and video, receiver downloads, server
  copy deleted, receiver still opens it offline; unsend removes both; old 0.14-style file still opens.
- Release build signed, installed on the emulator, both directions.
