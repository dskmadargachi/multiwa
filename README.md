<p align="center">
  <img src="assets/banner.svg" alt="MultiWA — many WhatsApp accounts, one calm phone app" width="100%">
</p>

<p align="center">
  <img src="assets/icon.svg" alt="MultiWA app icon" width="96" height="96">
</p>

<h1 align="center">MultiWA</h1>

<p align="center"><strong>Many WhatsApp accounts. One phone. One calm, modern app.</strong></p>

<p align="center">
  <a href="https://github.com/dskmadargachi/multiwa/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/dskmadargachi/multiwa?label=latest&color=25d366"></a>
  <img alt="Android" src="https://img.shields.io/badge/Android-app-063e36">
  <img alt="Baileys 7.2.4" src="https://img.shields.io/badge/Baileys-7.2.4-008069">
  <a href="LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/license-MIT-blue"></a>
</p>

<p align="center">
  <a href="https://github.com/dskmadargachi/multiwa/releases/download/v1.64/multiwa.apk"><strong>Download MultiWA v1.64 APK</strong></a>
  ·
  <a href="https://github.com/dskmadargachi/multiwa/releases/latest">All releases</a>
  ·
  <a href="https://rajeshshop.in">rajeshshop.in</a>
</p>

> **Current version: v1.64** · Package: `com.multiwa.messenger` · Runs on the phone itself — no computer needed.

---

## Screenshots

> Demo screenshots with sample names only. No real phone numbers or private chats are shown.

<p align="center">
  <img src="assets/screenshots/chats.svg" alt="MultiWA chats demo" width="19%">
  <img src="assets/screenshots/privacy.svg" alt="MultiWA privacy controls demo" width="19%">
  <img src="assets/screenshots/status.svg" alt="MultiWA status demo" width="19%">
  <img src="assets/screenshots/accounts.svg" alt="MultiWA linked accounts demo" width="19%">
  <img src="assets/screenshots/contacts.svg" alt="MultiWA contacts and online list demo" width="19%">
</p>

<p align="center"><sub>Chats · Privacy · Status · Linked accounts · Contacts / Online list</sub></p>

---

## Why MultiWA?

MultiWA keeps several WhatsApp accounts together in one Android app, with a clean WhatsApp-style interface, per-account privacy controls, status tools, contact export, backup options and a companion web view. Switch accounts from the profile icon, swipe between accounts on the home screen, and keep personal, shop and work chats separate without carrying extra phones.

## Features

### Accounts
- **Multiple WhatsApp accounts** in one app — add, rename, switch and remove accounts.
- Link by **QR code or pairing code**.
- **Linked accounts** screen with profile photos, online state, masked numbers, active-account marker and unread summary.
- Tap the **profile icon** to switch accounts; swipe left/right on the home screen to move between accounts.
- Profile photo, name and about editing in a WhatsApp-style profile screen.

### Chats and messages
- Modern chat list and chat screen with search, unread badges, online/typing indicators and scroll-to-bottom.
- Send and receive text, photos, videos, documents, audio, voice messages, stickers, location and contacts.
- Reply, react, forward, star, pin, archive, mute, edit and delete messages.
- **Quick replies**, polls, broadcast lists, groups, communities and channels.
- **Disappearing messages** from inside the chat menu.
- Message info with sent / delivered / read times.
- Clickable links and phone numbers in chats and status captions.
- Incoming-call notice in chat — calls themselves are answered on official WhatsApp or another phone; MultiWA does not answer calls.

### Privacy controls (per account)
- **Hide online** — others do not see when you are online.
- **Hide last seen** — keep your active time private.
- **Hide blue ticks / double tick** options.
- **Keep deleted messages** — messages deleted by the sender stay visible to you.
- **Keep view-once media** — one-view photos/videos can be kept and viewed again.
- Send **view-once** media from the composer.
- **PIN lock** for the app. The PIN itself is never stored; only a salted PBKDF2 hash is kept.

> WhatsApp rule: if you hide your own online/last-seen, WhatsApp may also stop showing other people's online status to you. The Online list explains this with a warning when it happens.

### Status
- View, post and download status updates.
- Post camera, gallery and colourful text status with captions and audience selection.
- Replay status after going back; duplicate/black status entries are filtered.
- Links inside status text and captions are clickable.
- Status reply composer stays in place when the keyboard opens.

### Contacts and Online list
- WhatsApp-synced contacts with profile photos and online dots.
- **Online list** — see who is online now, with a clear warning if your own hidden online/last-seen makes WhatsApp show 0.
- New group, new broadcast and "message a number" without saving the contact first.
- Download contacts as **VCF** or **CSV**, or share them.
- Refresh contacts from WhatsApp.

### Backup, restore and web
- **Google Drive backup** to the hidden per-app Drive folder (`appDataFolder`, scope `drive.appdata` only), with optional backup-file password encryption. One-time Google Cloud OAuth setup is required before Drive backup can connect; the app shows a "setup needed" card with the package name and SHA-1 to register instead of failing silently.
- **Server backup** to your own Worker with your own API key, plus auto-backup options for accounts, messages and media.
- **Local backup file** save/restore through the Android file picker as a fallback.
- **MultiWA Web** companion panel for viewing and sending from a browser when the phone is online and the app is running.
- In-app update check with download and install.

### Performance and polish
- Lightweight build with image caching, database indexing, lazy/staggered account start and reduced polling.
- Material-style floating bottom tabs, motion/animation, professional vector icons and an animated empty state.
- Dark and light friendly, compact headers, tidy menus and masked numbers in account lists.

## Install

1. Download the latest APK: **[multiwa.apk](https://github.com/dskmadargachi/multiwa/releases/download/v1.64/multiwa.apk)**.
2. Open it on your Android phone and allow installation if Android asks.
3. Open MultiWA, tap **Add account**, and link by QR code or pairing code.
4. For reliable background delivery, set MultiWA battery usage to **Unrestricted** and allow auto-launch if your phone offers it.

## Update

- **Install the new APK over the old one. Do not uninstall.**
- Uninstalling can remove linked sessions and local data. Installing over keeps accounts, chats and settings.
- Only install APKs signed with the same key as your current MultiWA; the in-app updater checks package and version.

## Privacy and security

- MultiWA runs its WhatsApp engine on the phone; the local bridge listens only on `127.0.0.1` with an API key.
- Accounts are isolated from each other in storage and queries.
- Android backup of app data is disabled (`allowBackup=false`); cleartext traffic is limited to localhost.
- Backup files can be password-encrypted. Keep backup passwords, server API keys and signing keys private — never commit them to GitHub or share them in chat.
- No real phone numbers are used in this README's screenshots; they are demo images.

## Important note

MultiWA is an unofficial WhatsApp client built with [Baileys](https://github.com/WhiskeySockets/Baileys). It is **not affiliated with WhatsApp or Meta**. Unofficial clients carry a risk of account restriction or ban, especially with spam, bulk messaging or repeated re-linking while restricted. Use it responsibly, keep the official app available, and do not use MultiWA for spam.

## Tech

- Android app (`com.multiwa.messenger`) with an embedded Node.js bridge.
- WhatsApp protocol via **Baileys 7.2.4** (pinned).
- GitHub Actions builds and signs release APKs; signing secrets stay in GitHub Secrets only.
- Optional Cloudflare Worker for server backup and the web panel.

## Licence

[MIT](LICENSE) © rajeshshop.in

---

<p align="center"><strong>MultiWA · by <a href="https://rajeshshop.in">rajeshshop.in</a></strong></p>
