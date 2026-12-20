# MultiWA
WhatsApp Baileys Messenger, multiple accounts, phone-only (embedded Node).
Bridge copied from proven Android Agent: com.therajesh.agent NodeBridge/NodeService + libnode.so/libnodebridge.so, assets nodejs-project.zip, :node foreground service.
Features: multi-account QR link, chat/group/status, media/voice, reply/react/edit/delete, presence, avatar, hide online/last-seen toggle, read-receipts toggle, incoming-call notice in chat (no calling), optional encrypted server backup (default off), in-app updater (three-dot menu > Check for update).

## Updates / signing (important)
The installed app is signed with the owner's own key. GitHub Actions builds a
debug-signed APK only as a compile check - that APK can never install over
the owner's app (different certificate) and must never be published as a
release. Public releases contain the locally built, same-signed APK described
by `update/update.json`; the workflow verifies its SHA-256 and publishes it as
release `v<versionName>` with a `versionCode: N` line in the notes, which the
in-app updater reads. To publish a new version: build + sign locally with the
same key, upload the APK, update `update/update.json`, push to main.
