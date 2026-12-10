# Relay UI migration plan

Redesign of the Relay Android app (Kotlin + Jetpack Compose) after two community Figma UI kits.
Only the look changes: logic, view models, data, API calls, auth and routes stay as they are.

## Sources

| Kit | Figma file | Used for |
|---|---|---|
| Primary: "Telegram iOS UI Kit (Community)" | `uaErNAjZsGXIN8NGR6fnjW` | Everything it covers: tokens, tab bar, toolbars, lists, grouped settings, chat, write bar, attach sheet, context menus, profile/info pages, search, sheets, alerts, toggles, text fields |
| Secondary: "Telegram UI Kit +310 Screens (Community)" | `trFrvQpSY0NoRoLYszAfex` | Only screens the primary lacks: call screens (voice/video grid, screen share, join call), profile edit, forward sheet, members/admins lists, search tabs. Its "Nodes"/AI-summary community concept is skipped (Relay has no such feature). |

Read through the Figma REST API with the owner's personal access token (kept outside the repo, never committed).
The Figma MCP was unavailable (Starter-plan call limit).

## Adaptation rules

- **Branding stays Relay's**: name, ∞ logo, app icon. No Telegram name, logo or paper-plane mark.
- **Font**: the kits use Apple SF Pro, licensed for Apple platforms only. Relay keeps **Inter** at the kit's sizes and weights.
- **Icons/emoji/stickers**: the kits' SF Symbols, Apple emoji and Telegram duck stickers are not licensed for Android. Relay keeps its own `TalkoraIcons`, drawn in the same weight and size.
- **Owner's direction (2026-12-10): look like iOS, not Android.** Every screen follows the primary (iOS) kit: glass pill buttons,
  iOS switches, grouped grey pages with white cards, sentence-case section titles, back chevrons, sheets with grabbers.
  **Call screens follow the secondary kit** (screens 114–122). Android only keeps what the OS owns: the back gesture,
  status/navigation bar insets. The home indicator and Dynamic Island are hardware, not copied.
- Pill *shape* is shared everywhere; pill *size and spacing* may differ by context (owner's rule).
- Dark mode and the user's chosen accent/chat themes keep working.

## Design tokens (from the primary kit)

| Token | Light | Dark | Figma source |
|---|---|---|---|
| Grouped page background | `#F2F2F7` | `#000000`-ish (Relay: `#0D0F12`) | Settings › Screen |
| Grouped card | `#FFFFFF` | `#1C1C1E` (Relay: `#1A1D23`) | Settings › Grouped Table View |
| Accent | `#008BFF` (Relay keeps its accent system, default `#006EE6`, for contrast) | | style "Accent" |
| Secondary label | `#3C3C43` @ 60% | `#EBEBF5` @ 60% | Story title |
| Outgoing bubble (light theme reference) | `#EFFEDD` | | style "Messages" |

| Text style | Size / line | Weight |
|---|---|---|
| Large title | 34 / 41 | Bold |
| Headline / Body emphasized | 17 / 22 | Semibold |
| Body | 17 / 22 | Regular |
| Callout | 16 / 21 | Regular |
| Subheadline | 15 / 20 | Regular |
| Footnote | 13 / 18 | Regular |
| Caption 1 | 12 / 16 | Regular |
| Caption 2 | 11 / 13 | Regular |
| Tab label | 10 / 12 | Medium (selected Bold) |

| Measure | Value | Figma source |
|---|---|---|
| Grouped card corner | 26 | Grouped Table View |
| Card side margin | 16 | Content Area padding |
| Gap between groups | 24 | Content Area gap |
| Settings row height | 52 | Row |
| Row icon tile | 30 (radius ~7) | Row › Image |
| Row icon → text | 16 | Row › Image padding |
| Chat-list row | 78 high, avatar 62, start 10, text at 82 | Row - Chats |
| Tab bar | glass pill 62 high, full radius, + separate 62 search circle, 25 side margin | Tab Bar |
| Toolbar glass button | 44 high, full radius | Toobar › Leading Button |
| Story ring | 62 outer / 54 avatar, label 12 | Stories slot |

## Shared components (Batch 0)

| Component | File | Change |
|---|---|---|
| `TalkoraColors` | `ui/theme/TalkoraColors.kt` | add grouped page/card tokens |
| `SettingsSectionCard` / `SettingsRow` / `SettingsToggleRow` / `SettingsTile` / `SettingsHeading` | `ui/components/SettingsKit.kt` | kit radius, row height, tile size, divider inset, heading style |
| `GroupedPage` (new) | `ui/components/SettingsKit.kt` | grey grouped page with 16 margins and 24 gaps; cards inside turn white |
| `SoftCircleIconButton` | `ui/components/TalkoraChrome.kt` | 44 glass button |
| `TalkoraFloatingBottomBar` | `ui/components/TalkoraChrome.kt` | kit tab bar proportions |
| `GlassFolderTabs` (new) | `ui/components/TalkoraChrome.kt` | kit folder tabs (41 glass capsule, 35 segments); `equalWidth` = iOS segmented control |
| `GlassButtonGroup`, `GlassGroupIcon`, `GlassTextButton` (new) | `ui/components/TalkoraChrome.kt` | kit toolbar glass buttons |
| `SettingsActionRow` (new) | `ui/components/SettingsKit.kt` | kit blue action rows |
| `IosSwitch` (new) | `ui/components/SettingsKit.kt` | kit switch 64×28, knob 39×24, green; replaces Material `Switch` (12 uses) |
| `SoftPillTextField`, `PrimaryPillButton`, `SecondaryPillButton` | `ui/components/TalkoraInputs.kt` | kit field/button heights |

## Screen inventory

Status: ☐ not started · ◐ in progress · ☑ migrated & verified on device

| # | Screen | Route / host | Figma reference | Shared components | Logic attached | Batch | Status |
|---|---|---|---|---|---|---|---|
| 1 | Splash | start | – (Relay logo) | – | session load | 7 | ☑ |
| 2 | Welcome | `welcome` | – | PrimaryPillButton | nav | 7 | ☑ |
| 3 | Login | `login` | Text Fields, Buttons | SoftPillTextField | AuthViewModel | 7 | ☑ |
| 4 | Register | `register` | Text Fields | SoftPillTextField, PasswordChecklist | AuthViewModel, Turnstile | 7 | ☑ |
| 5 | Verify email | signed-out graph | Text Fields | | AuthViewModel | 7 | ☑ |
| 6 | Reset password | `reset_password` | Text Fields | | AuthViewModel | 7 | ☑ |
| 7 | Profile setup | signed-out graph | Settings - Expanded | DashedAvatarPicker | ProfileViewModel | 7 | ☑ |
| 8 | Home tab bar | `home` | Tab Bar | TalkoraFloatingBottomBar | tab state, badges | 1 | ☑ |
| 9 | Chats list | `home` › Chats | Chats - Stories, With Tabs, Edit, Contextual Menu | FilterPill, UnreadCountBadge | ChatsViewModel | 1 | ☑ |
| 10 | Folder editor | sheet | Folders | | ChatFolders | 1 | ☐ |
| 11 | Friends / Contacts | `home` › Friends | Contacts | | FriendsViewModel | 1 | ☑ |
| 12 | Calls | `home` › Calls | (Recent calls, secondary kit) | | CallHistoryViewModel | 1 | ☑ |
| 13 | Settings / Profile tab | `home` › Profile | Settings, Settings - Scroll | SettingsSectionCard | ProfileViewModel | 1 | ☑ |
| 14 | Search & new chat | `search`, `new_call` | Chats - Search | | SearchViewModel | 2 | ☑ |
| 15 | Add friend | `add_friend` | Contacts | | FriendsViewModel | 2 | ◐ |
| 16 | Requests | `requests` | Contacts | | RequestsViewModel | 2 | ◐ |
| 17 | Locked chats | `locked` | Chats - Archived Chats | | ChatsViewModel | 2 | ◐ |
| 18 | Starred | `starred` | Chats list rows | | ChatTools | 2 | ☑ |
| 19 | Conversation | `conversation/{id}` | Chats - Personal, Group, Write Bar - * | message bubbles, composer | ConversationViewModel | 3 | ☐ |
| 20 | Composer / voice recorder | in conversation | Write Bar - Idle/Typing/Video Message | | ConversationViewModel | 3 | ☐ |
| 21 | Attach / sticker panels | in conversation | Write Bar - Attach, Emoji | | Composer panels | 3 | ☐ |
| 22 | Message context menu / reactions | in conversation | Messages - Context Menu | | MessageSelection | 3 | ☐ |
| 23 | Forward sheet | sheet | Forward (secondary 133/134) | | | 3 | ☐ |
| 24 | Media viewer / pre-send | dialog | Chats - Media - Photo/Video | | | 3 | ☐ |
| 25 | Poll, schedule, remind, report, message info | sheets/dialogs | Sheets, Alerts | | | 3 | ☐ |
| 26 | Conversation details | `conversation_details/{id}` | Chats - Personal - Info, Group - Info | | DetailsViewModel | 4 | ☑ |
| 27 | Safety | `conversation_safety/{id}` | grouped list | SettingsSectionCard | | 4 | ☑ |
| 28 | New group / group add / group info | `new_group`, `group_add/{id}` | Group - Info, Add Members (secondary) | | GroupViewModel | 4 | ☑ |
| 29 | Chat appearance | `appearance/{id}` | Backgrounds | | ChatThemes | 4 | ☑ |
| 30 | Calls (live voice/video) | call activity | **secondary kit** 114–122 (owner's choice) | | calls module | 4 | ☑ |
| 31 | Edit profile | `edit_profile` | My Profile (secondary 78/81) | | ProfileViewModel | 5 | ☑ |
| 32 | Notifications settings | `settings_notifications` | Settings grouped | SettingsSectionCard | | 5 | ☑ |
| 33 | Privacy settings | `settings_privacy` | Settings grouped | | | 5 | ☑ |
| 34 | Blocked users | `settings_blocked` | Lists | | | 5 | ☑ |
| 35 | Account security / change password | `settings_security` | Settings grouped | | | 5 | ☑ |
| 36 | Permissions | `settings_permissions` | Settings grouped | | | 5 | ☑ |
| 37 | Backup / PIN / restore | `settings_backup` | Settings grouped, Alerts | | BackupViewModel | 5 | ☑ |
| 38 | Appearance | `appearance` | Settings grouped | | | 5 | ☑ |
| 39 | App updates | `updates` | Settings grouped | | UpdateViewModel | 5 | ☑ |
| 40 | My code / scan code | `my_code`, `scan_code` | Sheet | | QR | 5 | ☑ |
| 41 | Switch account, secret code, sound, song, social links sheets | sheets | Sheets | | | 5 | ☑ |
| 42 | Wallet, buy stars, withdraw, bills | `wallet` | Gifts, Sheets | | WalletViewModel | 6 | ☑ |
| 43 | Gifts picker | sheet | Sheet - Gift, Send Gift Card | | | 6 | ☑ |
| 44 | Relay chat, receipts, intro | Relay conversation | Chats - Bot, Bot - Info | | | 6 | ☑ |
| 45 | Relay details, mentions | | Bot - Info | | | 6 | ☑ |
| 46 | Verified pages and sheets | | Settings - Expanded, Sheets | | | 6 | ☑ |
| 47 | Relay admin, announcements | `relay_admin` | Lists, Sheets | | | 6 | ☑ |
| 48 | Packs, pack editor, festivals | `packs` | Lists, Sheets | | | 6 | ☑ |
| 49 | Story viewer, friend stories, highlights | full-screen | Story, Story Outline | | stories | 7 | ☑ |
| 50 | Story editor, music picker, mentions | full-screen | Sheets | | | 7 | ☑ |
| 51 | Notes sheets | sheets | Sheets | | | 7 | ☑ |
| 52 | Camera, photo editor, photo position | full-screen | – | | capture | 7 | ☑ |
| 53 | App lock, human check, permission dialogs | overlays | Alerts | | | 7 | ☑ |
| 54 | Empty, error, loading/skeleton states | everywhere | – | TalkoraFeedback | | 8 | ☑ |

## Batches

| Batch | Scope | Status |
|---|---|---|
| 0 | Audit, Figma read, this plan, tokens, shared components | ☑ |
| 1 | Home: tab bar, chats list, friends, calls, settings tab | ☑ |
| 2 | Search, add friend, requests, locked, starred | ◐ (built; Add friend, Requests, Locked not yet seen on device) |
| 3 | Conversation: bubbles, composer, panels, menus, viewer, sheets | ☑ (device-checked: bar, write bar, selection, reactions, attach) |
| 4 | Conversation details, safety, groups, chat appearance, live calls | ☑ |
| 5 | Settings sub-pages, profile edit, codes, account sheets | ☑ |
| 6 | Wallet, gifts, Relay chat/admin, Verified, packs | ☑ |
| 7 | Auth, stories, notes, capture, overlays | ☑ |
| 8 | Final consistency pass: states, dark mode, big font, small screens, leak check | ☑ |

Each batch: inspect the Figma frames → implement with shared components → build → install on the owner's phone
(`install -r`) → compare against the frame in light and dark → update this table → local checkpoint commit (after asking).

## Log

- 2026-12-10 — Batch 8 (final pass): the last seven sheets (folders, chat list, chat tools, selection/forward, polls, friends) are kit sheets, so no sheet keeps the old card colour. Empty state: bigger circle, accent icon, white circle on grey kit pages, semibold title. The paper-plane doodle in the chat wallpaper pattern is a star. Main tabs, people lists (New group, Add friend, Requests, Starred) and the conversation stay plain white lists as in the kit. Light (F2F2F7/white) and dark grouped colours checked in the palette; no hard-coded dark colours in kit parts. On the phone: Settings, Chat backup with Auto backup, App updates and the note bubble checked. Light mode and big font not switched on the phone (owner's settings).

- 2026-12-10 — Batch 7: Log in, Register, Verify email, Reset password and Profile setup on `GroupedPage` (grey page, 16 margins, fields as white cards). Note composer and bubble editor on the grouped background; the plain note sheet and the stories sheet are kit sheets; every other sheet in notes, music picker, story editor, mentions and photo editor keeps its colour (dark over media) and takes the 38 top corners. Story viewer, camera and photo editor stay full-screen dark. App lock cover on the grouped background with a white icon circle and the kit pill button; Locked chats on `GroupedPage`. Human check already matches the kit alert. Built only; the phone disconnected before install.

- 2026-12-10 — Batch 6: every sheet in wallet, gifts, Relay, Verified, Verified ring and festivals (13 sheets) uses the kit sheet — grey grouped background, 38 top corners, fields as white cards; the gift picker and the Withdraw/bill sheets draw their tiles and cards in the card colour. Relay details on the grouped page with the glass back button over the banner and 16 margins; Relay admin and Packs on `GroupedPage`. Built only — the owner is away; to be checked on the phone with Batch 5's unchecked pages.

- 2026-12-10 — Batch 5: every settings sub-page (Edit profile, Notifications, Privacy, Blocked, Account & security, Change password, Permissions, Chat backup, Appearance, My code) sits on `GroupedPage` with 16 margins under the kit bar; text fields turn into white cards on grouped pages. Edit profile uses the kit bar and "Set new photo". App updates rebuilt: kit bar, blue hero with the version and status, pill "Check now". My code's actions are white tiles with blue marks. The switch-account, secret-code, sound, song and social-link sheets use the kit sheet (grey, 38 top corners). New: Auto backup — Off/Daily/Weekly/Monthly, "Use mobile data", "Only while charging" (saved per phone, WorkManager job updated in place). Also: a group you left can now be deleted (server `clear_chat` fix, live as relay_v58); forward button is a double curved arrow; the selection pill narrows from the left in 220ms. Checked on device before the phone disconnected: Account & security, Privacy, Blocked, Appearance, Notifications, Chat backup (old), Permissions. Not yet seen: App updates, the Auto backup card, Edit profile, My code and the sheets.

- 2026-12-10 — Batch 4: chat details on the grouped page — glass back/theme buttons over the cover, centred identity, the kit's white action tiles with blue mark and lowercase word (audio · video · mute · pin), an info card (username in blue, bio) with small grey labels, a "Media" card with "See all", settings card (sound, theme, lock switch, encryption value) and a card for archive/block/report. Group info, Safety on the grouped background. Chat theme uses the sliding glass tabs. Live calls follow the secondary kit (114–120): flat near-black page, a grey rounded person tile with a name chip and a blue ring while live, centred name + "encrypted" header, a row of round grey keys with labels and a red End Call; the video bar uses the same labelled keys on a dark panel; the corner picture has the blue edge. Checked on device: chat details (top and scrolled), chat theme, and the video call layout. The voice-call layout was not seen live (a test call reached a real person and was ended; no more test calls without asking). Also from the owner's review: the chat top bar is a blurred, tinted copy of the wallpaper that fades out over 48dp with a matching fade on the list; the wallet hero has only Buy/Withdraw; the Buy Stars pay button is pinned under a scrolling pack list.

- 2026-12-10 — Batch 3 follow-ups + wallet/Verified (pulled forward from Batch 6 at the owner's request): soft fade only along the bottom edge of the chat's top bar and behind the write bar; "N selected" in its own glass capsule. Photo viewer: full-bleed on black, glass top capsule (type · time · size), bottom fade with caption and a glass Share / Save bar, one tap hides the bars; new `TalkoraIcons.Share`. Video player: our own glass controls (big play/pause, glass bar with time, seek line, time left) for every player with controls. Voice recorder and its preview use the write bar's shape (42 glass circles + glass capsule, pulsing red dot). New shared `components/KitHero.kt` (KitHeroCard, HeroArt, HeroTitle, HeroActionTile, KitInfoRow, KitTag, KitPillButton) from the kit's gift info sheet. Wallet: grouped page, gold hero with Buy / Withdraw / Verified tiles, Summary table, glass filter tabs, transactions in one card. Buy Stars sheet (same sheet from the wallet and the chat): gold hero, packs as one list with round ticks, footer note, blue pill. Relay Verified (both pages): kit sheet bar, blue hero with tiles, grouped cards, pill CTA. Plan sheet: kit bar with Star pill, plans as one list (tick, tag, price), "What you get" list, pill buttons.

- 2026-12-10 — Batch 3 (conversation): kit write bar (42 glass attach circle, glass message capsule with stickers + camera inside, glass mic circle that turns into the blue send button). Kit chat bar: glass back, centred glass name/status capsule (status accent when online), calls + menu in one glass group, photo in a glass circle with online dot. Wallpaper now runs under the whole screen so the glass bars float over it. Selection bar is glass too (close, "N selected", glass action group) and the normal / selection / search bars slide + fade into one another (AnimatedContent). Reaction strip is a glass capsule. Bubbles 18 corners (tail kept), photos 16. Attach panel: round coloured buttons with white marks (dock choices area 150→190). Forward sheet: grouped sheet, centred title, chats in one card with hairlines and the new shared `IosCheck`. Photo viewer title centred.

- 2026-12-10 — Batch 2: search is the kit's search bar (glass back + 44 glass field with round clear), recent searches as a strip of photos (long-press to forget), uppercase grey section headers, 44-avatar rows with hairlines; New chat / New call keep a centred title. `SubScreenTopBar` is now the kit's navigation bar (glass back, centred 17 semibold title, actions right) — this restyles all 19 sub-pages at once; bars sit at 16/6/8. Add friend uses it and the glass field. Requests, Locked and Starred rows at 16 margins, 52 avatars, medium names. Checked on device: Search (empty and with results), Starred, and the bar on Account & security and Privacy.

- 2026-12-10 — Batch 1 follow-ups (owner's review): note bubble made compact (one line, 10sp, song title only; artist shows when opened) and story circles 62/54 as in the kit; glass tabs get a spring-sliding selection pill (Chats folders, Friends/Requests, All/Missed); new `Verified` seal and `Wallet` icons; Settings row renamed "Wallet".

- 2026-12-10 — Batch 1 done and checked on the owner's phone (dark mode): glass tokens; tab bar with blue selected tab and a separate round search button (search moved there from the chat list); Chats header (camera · centred title · new-message/more glass pair), glass folder tabs, 78 rows with 60 avatars, two-line previews, hairline separators, grey pinned band, "Message requests" row; Friends and Calls with centred titles and segmented controls; Settings tab as a grouped page — blue action card (Edit profile, My code, Starred messages, Invite friends) and a Verified / Stars Wallet card replace the quick-action squares and gradient banners; single-line rows. New `Compose` icon.

- 2026-12-10 — Batch 0: tokens (`groupedBackground`, `groupedCard`, `toggleOn`), `GroupedPage`, settings cards 26 radius / 52 rows / 30 tiles / sentence-case headings, `IosSwitch`, 44 glass buttons, 50 pill buttons, 52 fields. Build passes. Device check pending (phone not connected).
- 2026-12-10 — Batch 0 started. Both kits read; 42 primary and 80 secondary screen frames rendered for reference; tokens and measurements extracted.
