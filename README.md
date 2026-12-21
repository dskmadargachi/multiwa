<p align="center">
  <img src="assets/banner.svg" alt="MultiWA - multiple WhatsApp accounts, one phone app" width="100%">
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-v1.14-00a884?style=for-the-badge" alt="Version v1.10">
  <img src="https://img.shields.io/badge/platform-Android-25d366?style=for-the-badge" alt="Android">
  <img src="https://img.shields.io/badge/Baileys-inside%20the%20APK-008069?style=for-the-badge" alt="Baileys inside the APK">
  <img src="https://img.shields.io/badge/backup-optional%20%26%20encrypted-128c7e?style=for-the-badge" alt="Optional encrypted backup">
</p>

# MultiWA

**MultiWA** is an Android app that runs **multiple WhatsApp accounts on one phone**.
The Baileys WhatsApp engine runs **inside the APK itself** (embedded Node.js) —
no computer, no Termux, no external server and no API key are needed for normal use.
You add an account, scan the QR code once with WhatsApp on the linked phone,
and chat from MultiWA.

> **বাংলায় সংক্ষেপে:** এক ফোনেই একাধিক WhatsApp অ্যাকাউন্ট চালানোর অ্যাপ।
> কম্পিউটার বা সার্ভার লাগে না — Baileys অ্যাপের ভিতরেই চলে।
> আপডেট সবসময় আগের ভার্সনের উপরেই বসবে, uninstall করতে হবে না।
> চাইলে নিজের সার্ভারে encrypted backup রাখা যায় (default বন্ধ) —
> অ্যাপ মুছে আবার বসালেও key দিলে অ্যাকাউন্ট QR ছাড়াই ফিরে আসবে।

---

## How it works

<p align="center">
  <img src="assets/how-it-works.svg" alt="How MultiWA works: app, embedded Node with Baileys, WhatsApp linked-device session" width="100%">
</p>

1. **MultiWA app (Kotlin / Jetpack Compose)** — the chat UI you see:
   accounts, chat list, threads, groups, status, media viewers, light and dark theme.
2. **Embedded Node.js inside the APK** — a small local server plus a Baileys relay
   run on the phone itself. The app talks to it over `127.0.0.1` only.
   Each account keeps its own Baileys auth/session files in app-private storage.
3. **WhatsApp linked-device session** — every account connects to WhatsApp as a
   linked device (QR pairing, like WhatsApp Web). If the connection drops,
   MultiWA reconnects by itself with backoff, and a watchdog restarts the
   embedded Node if it ever dies.

---

## Features

| Area | What you get |
|---|---|
| **Accounts** | Multiple WhatsApp accounts in one app, each with its own name, profile photo and about text |
| **Privacy controls** | Hide online / last-seen (on/off), read receipts (blue ticks) on/off |
| **Kept messages** | View-once photos/videos stay viewable; messages and media deleted by the sender stay in MultiWA |
| **Chat** | Chats, groups, communities (view), channels (view), broadcast lists |
| **Media** | Photos, videos, voice notes, documents, stickers, location, contacts, polls |
| **Message tools** | Reactions, reply, edit, forward, star, pin, archive, disappearing messages, block/unblock |
| **Status** | View and post status (text, photo, video) |
| **Calls** | Incoming calls are shown as a notice in chat (see limits below) |
| **Updater** | Three-dot menu → **Check for update** — downloads the new APK and opens the Android install prompt |
| **Server backup** | Optional, default **off** — see below |

Every menu, dialog and button carries a proper Material icon, in light and dark theme.

---

## Install and update

- Download `multiwa.apk` from the **latest GitHub Release** of this repo
  (tag like `v1.5`), or use the in-app updater:
  **three-dot menu → Check for update**. It shows your current version,
  downloads with progress, verifies the file, and opens the Android
  install prompt. The first time, Android may ask you to allow
  "Install unknown apps" for MultiWA — the app explains this on screen.
- **Always install the new version over the previous one. Never uninstall to update.**
  Accounts, chats and settings stay. Every release APK is signed with the
  **same permanent signing key** and a higher version code, so updates
  install over the old version directly.
- The in-app updater checks the downloaded APK's package, version and
  signing certificate before offering Install. If a file were ever signed
  with a different key, it refuses with a clear message instead of
  Android's cryptic failure.

---

## Optional server backup (default off)

MultiWA can back up to **your own** Cloudflare Worker (`worker/` in this repo).
It is **off by default** — nothing leaves the phone until you turn it on
and paste your backup key **on the phone only** (never in chat, never in this repo).

When backup is **on**, everything backs up **automatically**:

| What | Where it is stored | How it is protected |
|---|---|---|
| Account login (Baileys session) | Worker D1 table `backup_sessions`, one encrypted blob per account | Encrypted **on the phone** with a key derived from your backup key (PBKDF2-SHA256, 210k iterations + AES-256-GCM, random salt/IV per upload). The server cannot decrypt it. |
| Text messages (incl. deleted / view-once) | Worker D1 table `backup_messages` | Encrypted with the Worker's own key |
| Photos / videos / voice / files | Cloudflare KV namespace `wa-media` | Encrypted with the Worker's own key |

- **Sync:** automatic every 60 seconds while backup is on (session backup
  refreshes when the login changes, throttled). The **Save + back up now**
  button forces an immediate backup. The dialog shows the last backup time
  and how many media files are still waiting to upload.
- **Restore:** on a fresh install (or new phone), open
  **three-dot menu → Server backup**, paste the same key, turn backup on.
  Accounts, messages and media restore automatically, and each account
  reconnects with its restored session — **no QR scan needed**, unless
  WhatsApp itself has invalidated that session, in which case MultiWA
  falls back to showing a QR code.
- **Deleting an account or logging out** also deletes its session backup
  from the server.
- **Keep your backup key safe.** If you lose it, the account login cannot
  be restored and you will have to scan QR again. Never send the key to anyone.
- **Cost note:** automatic media backup uses your Cloudflare storage and
  your phone's data — large videos count. That is why backup stays off
  until you choose to turn it on.

---

## Planned next (v1.11)

- **Baileys 7.2.2 → 7.2.4 upgrade** (evaluated 2026-12-20, deferred from
  v1.10): dependencies are identical and no Unicode-property regex or
  native code was found, and import/auth smoke tests pass on desktop
  Node — but there is no embedded Node 18 / no-ICU runtime here to test
  on, and the 7.2.4 notes promise auth compatibility from 7.2.3, not
  7.2.2, so the bump ships only after a real-phone session test.
- With 7.2.4: **scheduled messages** UI (schedule from the composer,
  list + cancel scheduled), then sticker packs and username management
  if they prove stable.
- Also planned: auto-reply, chat export, biometric unlock.

## Honest limits

- **No voice/video calling.** Baileys cannot do WhatsApp calls, so MultiWA
  has no call buttons. Incoming calls appear as a notice in the chat.
- **Unofficial client.** MultiWA is not an official WhatsApp app.
  The risk of a number being banned can be reduced (no spam, gentle
  reconnect/broadcast pacing) but it can **never be zero**. Do not spam
  or bulk-message strangers.
- **Session restore is not magic.** If WhatsApp invalidates a backed-up
  session (for example after a long offline period or a logout elsewhere),
  you will need to scan QR once again.
- **Backup key loss = QR again.** There is no recovery for a lost key,
  by design: nobody else can read your backed-up login.

---

## Build from source

```text
android/     Kotlin + Jetpack Compose app (package com.example.messenger)
phone-js/    Embedded Node payload: local server + Baileys relay
worker/      Optional backup Worker (Cloudflare) + panel page
update/      update.json - same-signed release APK location + SHA-256
assets/      README banner / diagram SVGs
```

- The phone-JS dependencies are **exact-pinned** (Baileys and friends).
  Do not loosen the pins: newer transitive versions can use Unicode
  property regexes (`\p{...}`) that crash the embedded no-ICU Node 18.
  CI guards against this.
- **Signing:** release APKs are built and signed locally with the permanent
  MultiWA key, then published to GitHub Releases. GitHub Actions builds a
  debug APK only as a compile check — that debug APK is **never published**,
  because its different signature could not install over the real app.
  The publish step downloads the same-signed APK named in `update/update.json`,
  verifies its SHA-256, and creates the versioned release (for example `v1.5`)
  with `versionCode:` in the release notes, which the in-app updater reads.

---

## Version

Current release: **MultiWA v1.10** (versionCode 16) — updater fix
(the installed app's own signing certificate is now read directly from
its APK signing block, because some phones report it wrongly through
Android's PackageManager and falsely rejected same-signed updates),
quick replies (saved common replies in the message box), message search
inside a chat, contacts list from Baileys synced contacts (WhatsApp
syncs saved/push names from the main phone; three-dot → Contacts and in
New chat, saved name first — no phone address-book permission), restore/logout fix
(session backup refreshes when keys change, duplicate/dead sessions are
never restored), backup status card, bottom navigation (Chats/Status),
new-chat by number, PIN lock with inbuilt numeric keypad (no system keyboard),
working hide last-seen, login with mobile number (pairing code) or QR,
tidy Settings dialog, startup fix, in-app updater with signature
verification, and optional encrypted auto-backup of account login +
messages + media with restore without QR.

<p align="center">
  <sub>MultiWA · by rajeshshop.in</sub>
</p>
