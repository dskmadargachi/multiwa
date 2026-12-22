<p align="center">
  <img src="assets/banner.svg" alt="MultiWA — multiple WhatsApp accounts, one phone app" width="100%">
</p>

<p align="center">
  <a href="https://github.com/dskmadargachi/multiwa/releases/latest"><img src="https://img.shields.io/badge/version-v1.42-00a884?style=for-the-badge" alt="Version v1.42"></a>
  <img src="https://img.shields.io/badge/platform-Android-25d366?style=for-the-badge" alt="Android">
  <img src="https://img.shields.io/badge/Baileys-inside%20the%20APK-008069?style=for-the-badge" alt="Baileys inside the APK">
  <img src="https://img.shields.io/badge/backup-encrypted-128c7e?style=for-the-badge" alt="Encrypted backup">
</p>

# MultiWA

**MultiWA** runs **multiple WhatsApp accounts on one Android phone**.
The [Baileys](https://github.com/WhiskeySockets/Baileys) WhatsApp engine runs
**inside the APK itself** (embedded Node.js) — no computer, no Termux,
no external server and no API key are needed for normal use.
Add an account, link it once by QR code or pairing code, and chat from MultiWA.

> **বাংলায় সংক্ষেপে:** এক ফোনেই একাধিক WhatsApp অ্যাকাউন্ট চালানোর অ্যাপ।
> কম্পিউটার বা সার্ভার লাগে না — Baileys অ্যাপের ভিতরেই চলে।
> আপডেট সবসময় আগের ভার্সনের উপরেই বসবে, uninstall করতে হবে না।
> চাইলে নিজের সার্ভারে encrypted backup রাখা যায় —
> অ্যাপ মুছে আবার বসালেও key দিলে অ্যাকাউন্ট QR ছাড়াই ফিরে আসবে।

<p align="center">
  <img src="assets/features.svg" alt="Why MultiWA: many accounts, private by choice, nothing disappears, encrypted backup" width="100%">
</p>

---

## Features

| Area | What you get |
|---|---|
| **Accounts** | Multiple WhatsApp accounts in one app, each with its own name, profile photo and about text. Link by QR code or pairing code (10-digit numbers auto-prefixed with +91) |
| **Privacy controls** | Hide online / last-seen (on/off), read receipts (blue ticks) on/off |
| **Kept messages** | View-once photos, videos and voice notes stay viewable; messages and media deleted by the sender stay in MultiWA, marked **Kept** |
| **Send view-once** | One-view toggle for photos, videos and voice notes (WhatsApp has no view-once text) |
| **Chat** | Chats, groups, communities, channels, broadcast lists, quick replies, in-chat search |
| **Media** | Photos, videos, voice notes, documents, stickers, location, contacts, polls |
| **Message tools** | Reactions, reply, edit, forward, star, pin, archive, disappearing messages, block/unblock |
| **Status** | View and post status (text, photo, video); download statuses and profile pictures |
| **Profile** | WhatsApp-style profile pages — tap a photo for the profile, tap again for the full picture, message straight from the profile |
| **Theme** | WhatsApp-green header in light mode, deep-green header in dark mode — follows your phone |
| **Lock** | Optional PIN lock with an inbuilt numeric keypad that unlocks as you type |
| **Backup** | Encrypted server backup, local backup file, and save/restore through Android's file picker (incl. Google Drive) |
| **Web** | Optional MultiWA Web panel on your own Worker — read and send from a browser while the phone relay is online |
| **Updater** | Three-dot menu → **Check for update** |
| **Calls** | Incoming calls are shown as a notice in chat (see limits below) |

Contacts come from WhatsApp itself (Baileys-synced names) — MultiWA never
asks for your phone address book.

---

## Install and update

> **Phone requirement:** MultiWA needs a **64-bit (arm64-v8a) Android
> phone** (Android 8 or newer). The embedded Node.js engine ships only for
> arm64, so very old 32-bit-only phones cannot install the APK — Android
> will refuse it. Almost every phone sold since ~2017 is 64-bit.

1. Download `multiwa.apk` from the
   [**latest GitHub Release**](https://github.com/dskmadargachi/multiwa/releases/latest).
2. Install it. The first time, Android may ask you to allow
   "Install unknown apps" — the app explains this on screen.
3. Add an account and link it by QR code or pairing code.

**Always install a new version over the previous one. Never uninstall to update** —
accounts, chats and settings stay. Every release APK is built and signed by
GitHub Actions with the same signing key and a higher version code, so updates
install directly over the old version. The in-app updater only offers an APK
with the same package and a newer version; Android itself verifies the signature.

> **One-view note:** WhatsApp does not deliver view-once media to web-class
> linked devices. MultiWA now pairs new links as an Android device, so if you
> linked before v1.26, use **Log out and re-link** once to receive view-once media.

---

## How it works

<p align="center">
  <img src="assets/how-it-works.svg" alt="How MultiWA works: app, embedded Node with Baileys, WhatsApp linked-device session" width="100%">
</p>

1. **MultiWA app (Kotlin / Jetpack Compose)** — the chat UI: accounts,
   chat list, threads, groups, status, media viewers, light and dark theme.
2. **Embedded Node.js inside the APK** — a small local server plus a Baileys
   relay run on the phone itself. The app talks to it over `127.0.0.1` only.
   Each account keeps its own Baileys auth/session files in app-private storage.
3. **WhatsApp linked-device session** — every account connects to WhatsApp as a
   linked device. If the connection drops, MultiWA reconnects by itself with
   backoff, and a watchdog restarts the embedded Node if it ever dies.
   A foreground service keeps messages arriving in the background;
   **Settings → Background running** helps on phones (e.g. Honor/MagicOS)
   that aggressively kill background apps.

---

## Optional encrypted backup

MultiWA can back up to **your own** Cloudflare Worker (`worker/` in this repo).
Nothing is uploaded until you save your backup key **on the phone only**
(never in chat, never in this repo). With a key saved, backup runs
automatically — messages and photos on by default, videos optional,
contacts included.

| What | Where it is stored | How it is protected |
|---|---|---|
| Account login (Baileys session) + contacts | Worker D1, one encrypted blob per account | Encrypted **on the phone** with a key derived from your backup key (PBKDF2-SHA256 + AES-256-GCM). The server cannot decrypt it. |
| Text messages (incl. deleted / view-once) | Worker D1 | Encrypted with the Worker's own key |
| Photos / videos / voice / files | Cloudflare KV | Encrypted with the Worker's own key |

- **Restore:** on a fresh install the app shows **Restore backup** up front —
  enter the Worker address and your key, and accounts, messages and contacts
  come back, reconnecting **without a QR scan** unless WhatsApp itself has
  invalidated that session.
- **Local file:** **Save backup file** / **Restore from file** keeps a copy
  wherever you choose through Android's file picker (including Google Drive).
  The file holds contacts and message text — no login session, no media
  binaries — so keep it somewhere safe.
- **Keep your backup key safe.** If you lose it, the account login cannot be
  restored and you will have to link again. Never send the key to anyone.

---

## Honest limits

- **No voice/video calling.** Baileys cannot do WhatsApp calls, so MultiWA
  has no call buttons. Incoming calls appear as a notice in the chat.
- **Unofficial client.** MultiWA is not an official WhatsApp app.
  The risk of a number being restricted or banned can be reduced
  (no spam, gentle reconnect pacing) but it can **never be zero**.
  Do not spam or bulk-message strangers.
- **Hide blue ticks has a limit:** if the same account is also open in the
  main WhatsApp app, that app can still show read receipts.
- **Session restore is not magic.** If WhatsApp invalidates a backed-up
  session, you will need to link once again.
- **Web panel limits:** MultiWA Web needs the phone online with MultiWA
  running; it shows synced text and media labels, not full media playback.

---

## Build from source

```text
android/     Kotlin + Jetpack Compose app (app id com.multiwa.messenger)
phone-js/    Embedded Node payload: local server + Baileys relay
worker/      Optional backup Worker (Cloudflare) + MultiWA Web panel
assets/      README banner / diagram SVGs
```

- The phone-JS dependencies are **exact-pinned** (Baileys 7.2.4 and friends).
  Do not loosen the pins: newer transitive versions can use Unicode
  property regexes (`\p{...}`) that crash the embedded no-ICU Node 18.
  CI guards against this.
- **Releases:** GitHub Actions builds and signs the release APK and publishes
  it to GitHub Releases. Signing secrets live only in GitHub Secrets —
  never in this repo.

---

## Current release

**MultiWA v1.42** (versionCode 48) — background running deep fix (messages
must not be missed): foreground service type corrected dataSync ->
remoteMessaging (dataSync is boot-blocked on Android 15 and time-capped),
WorkManager 15-minute revival worker restarts a killed service, network-
regain reconnects at once, incoming media messages are saved + notified
before the file downloads, notifications use a queue (bursts no longer
overwrite each other), incoming messages flush to disk immediately,
Settings shows Notifications ON/OFF with a fix button and plain Honor
auto-launch steps, and the Log records why the process last died.
Install over the previous version; never uninstall. On Honor phones keep
Auto-launch, Secondary launch and Run in background ON and battery
Unrestricted (Settings -> Background running). Force Stop cannot be
auto-restarted by any app — open MultiWA once after a force stop.

**MultiWA v1.41** (versionCode 47) — Bundle C fixes: Settings shows
Profile/Privacy/PIN even with no account (honest "add an account first"
notes; PIN works without an account), the Save Worker + API key button sits
right under the fields instead of at the page bottom, Backup now / Restore
save a changed Worker address even when no new key is typed, My profile
shows the current picture preview and enforces the name (25) and about
(139) limits while typing; notification and battery prompts no longer fire
on every launch or over the PIN screen — they ask after unlock, at most
once a week, and remember a dismissal (Settings keeps permanent buttons);
the updater shows the release notes, can cancel a download, and reuses an
already-downloaded APK instead of downloading again (the stale
update/update.json from v1.16 is marked deprecated — the updater uses
GitHub Releases); voice notes retry after a failure with a fresh download,
only one plays at a time, and there is a 1x/1.5x/2x speed control; poll
options scroll and the keyboard no longer covers buttons in New Group,
Select contact or Settings; adding an account tracks the new account by id
(a same-named old account is never shown as the new one, with a clear
warning), and a failed create shows an error with Try again instead of
spinning forever; accessibility — main buttons/rows announce a label and
button role, small touch targets are now 48dp, and photos describe sender,
time and caption instead of just "Photo"; QR strings and pairing codes are
never written to the on-phone database (memory only, wiped on load if an
older version left one; message bodies stay out of the Log); the arm64
requirement is stated honestly in the app and here; dead code removed
(old contacts dialog/section, unused status stub, unused cert-check).
On top of v1.40 (versionCode 46) — Bundle B fixes: notification tap opens the right account/chat (per-chat notifications, PIN hides the body on the lock screen); system Back goes one step back on every screen; per-chat drafts, state restore on dark/light switch and process restart, recording bound to its chat with Cancel; message pagination (load older, counts shown), full-history search with tap-to-message, Web unread badges and server search; status video no longer carries over, reply typing pauses auto-advance, viewed is per-item with 24h expiry, status post has preview/caption, status sending follows your WhatsApp status privacy, Web status viewer avatar/text colour/auto-next; big files are size-checked before loading (no OOM), incoming media downloads are capped and timed out; privacy toggles retry with a visible error, never push last-seen=all on reconnect/logout, optimistic switches; backup tombstones (deleted chats/messages never restore back), reaction/edit/star/read changes sync, outbox polling stops when backup is off, all privacy toggles ride in the session backup, photo/video toggles really stop audio/document/sticker/avatar backup and purge old uploads, local backup file can be password-encrypted (old plain files still restore); 7-day history, placeholder bubbles for live location/group invite/buttons/order/event instead of silent drops, poll votes with results, text no longer cut at 4000, view-once placeholder upgraded by real media, pending reaction/edit/delete/vote applied when the message arrives, all read receipts sent; chat mute, blocked list, starred screen, chat long-press menu (pin/archive/mute/delete), broadcast lists, communities list + channel follow by link, real emoji picker, Gallery photo+video, forward picker with contacts/groups, group photo/participant tap/remove confirm/invite-link honesty; contact info media from the full chat, honest about, single Block/Unblock from the real blocklist, Web profile name fixed, own profile editable from Web; Web D1 cost cut (tables ensured once), sync continues with a modal open, connection banner, identical-text dedupe fixed, video seek (Range), sticker/document/location/contact/poll rendering, clickable links, mobile back, bad network no longer logs you out; DB writes coalesced, orphan media/avatar/status/outbox cleanup, account delete also clears server backup/Web; contacts sync fixed (full history, chat-list names, LID contacts kept until the number resolves, participant names from contacts) with Download VCF/CSV + Share on the Contacts screen; PIN pad back to a medium size (max 76dp). On top of v1.39 (versionCode 45) — connection/backup log fixes from the owner's v1.38 log: a failed WhatsApp-version fetch no longer pins a stale bundled version for 6 hours (the 428 reconnect loop) — the last good version is saved on the phone, refetched in parallel with a hard timeout, and invalidated after repeated 428s; reconnect backoff grows for every close code; one socket per account is enforced (duplicate starts, duplicate account rows holding the same session, and transient account-list gaps can no longer create a second socket/QR or log the real session out; the Log out command actually completes and shows a fresh QR); unscanned QRs stop rotating after several minutes instead of churning; backup sync stages (sessions/messages/profiles/pull) fail independently with per-stage backoff, smaller batches, size-scaled timeouts and retries, one bad media/profile photo no longer blocks the whole backup, profiles push only when changed, and session-restore skips are remembered instead of re-decrypting and re-logging every minute; Log spam is rate-limited and message bodies are no longer written to the Log. On top of v1.38 — Bundle A safety fixes: switching account clears the open chat/draft/attachment/reply so a message can never go from the wrong account; the on-phone server now uses a per-install random secret instead of a fixed key, and changing the backup Worker link no longer sends the old key to the new server; MultiWA Web login exchanges the backup key once for a short-lived scoped token (web token cannot touch backup/session/outbox-ack) with login rate-limiting; queued web sends/actions can fail visibly with a reason plus Retry/Cancel, and an unknown account is refused instead of pending forever; send jobs use a lease + heartbeat + dedupe so a slow send is never sent twice; relay reports (incoming/ack/reaction/edit/delete/contacts) retry from a persistent queue instead of being lost; messages you send from your other devices now appear in MultiWA, with your own reaction/edit/delete synced; the Android one-view identity marker rides inside the encrypted session backup and socket generations prevent two live sockets; accounts carry a stable UUID for backup/outbox identity (old name-only backups still restore); PIN lock renders above every dialog, dismisses dialogs when locking, errors as soon as a wrong PIN is complete and locks out after repeated wrong tries; media keys are UUID-validated with path containment; the Worker refuses to save anything unencrypted when ENC_KEY is missing. On top of v1.37 — long-press anywhere on a message bubble (text, photo, video, voice, location/contact) opens its options; Delete for everyone anytime at any age (WhatsApp may still refuse very old messages, then the message is restored with the reason); photo/video viewer swipes through all media of the chat with a counter. On top of v1.36 (MultiWA Web media/reaction/reply/edit/delete/status post) and v1.35 — PIN unlock screen shows only the lock icon, PIN dots and a bigger pad (no account pill, no Unlock/Set PIN/Change tabs; set/change stay in Settings). On top of v1.34: connecting banner no longer overlaps the status bar, tap opens the account/QR screen, a saved link reconnects without QR (90s connecting watchdog), and PIN lock / set / change screens no longer cut off on shorter screens (compact pad + scrollable layout, auto-unlock unchanged). On top of v1.32: update dialog shows Close when up to date. On top of v1.31: full-photo viewer fixed (it loaded
on the main thread and always failed; now IO + retries + thumbnail
fallback), chat video tap-to-play hardened the same way, missing media
can be re-downloaded from WhatsApp, and the duplicate Forward/Save/Delete
icon set removed. On top of v1.30: WhatsApp-style white header with
green title text, dark header with green title, Settings top gap fixed.
On top of v1.29:
matching vector icons on every option (menus, privacy rows, dialogs,
buttons), and a stacked full-width Download / Later update dialog.
On top of v1.28: one icon everywhere: launcher,
splash, header, notification and README graphics all use the same
deep-teal tile with two overlapping chat bubbles (many accounts, one chat app). On top of v1.27: profile-picture refresh fix
(no more false "expired"), fully dark dark mode, on top of Android-identity pairing for view-once
delivery, background-running fixes, WhatsApp-style profile pages,
status download, kept view-once/deleted messages, privacy toggles,
PIN lock, quick replies, in-chat search and encrypted backup/restore.

<p align="center">
  <sub>MultiWA · by <a href="https://rajeshshop.in">rajeshshop.in</a></sub>
</p>
