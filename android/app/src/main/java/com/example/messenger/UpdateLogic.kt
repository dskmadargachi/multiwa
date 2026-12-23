package com.example.messenger

// Pure update-check logic (no Android imports, unit-testable on the JVM).
// The updater only ever installs an APK from the official GitHub release of
// dskmadargachi/multiwa, and only when its versionCode is newer than the
// installed one. Release notes must carry a "versionCode: N" line.

data class UpdateRelease(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val apkSize: Long,
    val notes: String,
    val sha256: String = ""
)

data class ReleaseAsset(val name: String, val url: String, val size: Long)

/** "v1.5" / "1.5" / "MultiWA v1.5 APK" -> "1.5"; null when no version found. */
fun parseTagVersion(tag: String): String? =
    Regex("""v?(\d+\.\d+(?:\.\d+)?)""").find(tag.trim())?.groupValues?.get(1)

/** Release notes carry e.g. "versionCode: 11". Null when absent. */
fun extractVersionCode(body: String): Int? =
    Regex("""versionCode\s*[:=]\s*(\d+)""", RegexOption.IGNORE_CASE)
        .find(body)?.groupValues?.get(1)?.toIntOrNull()

/** Release notes carry "SHA-256: <64 hex>" (Actions publish step). */
fun extractSha256(body: String): String? =
    Regex("""SHA-256\s*[:=]\s*([0-9a-fA-F]{64})""", RegexOption.IGNORE_CASE)
        .find(body)?.groupValues?.get(1)?.lowercase()

fun isUpdateAvailable(remoteVersionCode: Int, currentVersionCode: Int): Boolean =
    remoteVersionCode > currentVersionCode

/** Pick the installable APK asset: exactly multiwa.apk, HTTPS, real size. */
fun pickApkAsset(assets: List<ReleaseAsset>): ReleaseAsset? =
    assets.firstOrNull {
        it.name.equals("multiwa.apk", ignoreCase = true) &&
            it.url.startsWith("https://github.com/") && it.size > 0
    }

/**
 * Build an UpdateRelease from GitHub release fields, or null when the release
 * is unusable (no versionCode in notes, no APK asset, or not newer).
 */
fun updateFromRelease(
    tag: String,
    body: String,
    assets: List<ReleaseAsset>,
    currentVersionCode: Int
): UpdateRelease? {
    if (currentVersionCode <= 0) return null
    val code = extractVersionCode(body) ?: return null
    if (!isUpdateAvailable(code, currentVersionCode)) return null
    // No published hash = nothing trustworthy to verify against: do not
    // offer the update (every Actions release carries the SHA line).
    val sha = extractSha256(body) ?: return null
    val asset = pickApkAsset(assets) ?: return null
    return UpdateRelease(
        versionCode = code,
        versionName = parseTagVersion(tag) ?: code.toString(),
        apkUrl = asset.url,
        apkSize = asset.size,
        notes = body.trim(),
        sha256 = sha
    )
}

fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(java.util.Locale.US, bytes / 1048576.0)
}
