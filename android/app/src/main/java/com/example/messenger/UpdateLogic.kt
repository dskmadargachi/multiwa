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
    val notes: String
)

data class ReleaseAsset(val name: String, val url: String, val size: Long)

/** "v1.5" / "1.5" / "MultiWA v1.5 APK" -> "1.5"; null when no version found. */
fun parseTagVersion(tag: String): String? =
    Regex("""v?(\d+\.\d+(?:\.\d+)?)""").find(tag.trim())?.groupValues?.get(1)

/** Release notes carry e.g. "versionCode: 11". Null when absent. */
fun extractVersionCode(body: String): Int? =
    Regex("""versionCode\s*[:=]\s*(\d+)""", RegexOption.IGNORE_CASE)
        .find(body)?.groupValues?.get(1)?.toIntOrNull()

fun isUpdateAvailable(remoteVersionCode: Int, currentVersionCode: Int): Boolean =
    remoteVersionCode > currentVersionCode

/** Pick the installable APK asset: exactly multiwa.apk from the release. */
fun pickApkAsset(assets: List<ReleaseAsset>): ReleaseAsset? =
    assets.firstOrNull {
        it.name.equals("multiwa.apk", ignoreCase = true) && it.url.isNotBlank()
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
    val code = extractVersionCode(body) ?: return null
    if (!isUpdateAvailable(code, currentVersionCode)) return null
    val asset = pickApkAsset(assets) ?: return null
    return UpdateRelease(
        versionCode = code,
        versionName = parseTagVersion(tag) ?: code.toString(),
        apkUrl = asset.url,
        apkSize = asset.size,
        notes = body.trim()
    )
}

fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(java.util.Locale.US, bytes / 1048576.0)
}

/**
 * Extract signer certificate SHA-256 hashes directly from an APK's signing
 * block (v2/v3/v3.1), without PackageManager.
 *
 * Why: on some Android 13 / OEM builds, getPackageArchiveInfo() does not
 * return trustworthy signing info for v2/v3-only APKs (signingInfo is null
 * unless both GET_SIGNING_CERTIFICATES and GET_SIGNATURES are passed, and
 * some OEM parsers return signer bytes that are not the DER certificate).
 * That made the updater reject a correctly same-signed update as
 * "signed with a different key" on the owner's phone (v1.6 -> v1.7,
 * 2026-12-20), even though apksigner verifies both APKs with the identical
 * certificate. Parsing the signing block ourselves is deterministic.
 *
 * Returns lowercase hex SHA-256 of each signer certificate DER, or an empty
 * set when the file has no readable signing block.
 */
fun apkSignerCertHashes(apkBytes: ByteArray): Set<String> {
    fun u32(off: Int): Long {
        if (off < 0 || off + 4 > apkBytes.size) throw IndexOutOfBoundsException()
        return (apkBytes[off].toLong() and 0xff) or
            ((apkBytes[off + 1].toLong() and 0xff) shl 8) or
            ((apkBytes[off + 2].toLong() and 0xff) shl 16) or
            ((apkBytes[off + 3].toLong() and 0xff) shl 24)
    }
    fun u64(off: Int): Long = u32(off) or (u32(off + 4) shl 32)
    return try {
        // Locate End of Central Directory (scan last 64KB + comment).
        var eocd = -1
        val minPos = maxOf(0, apkBytes.size - 22 - 65536)
        for (i in apkBytes.size - 22 downTo minPos) {
            if (apkBytes[i] == 0x50.toByte() && apkBytes[i + 1] == 0x4b.toByte() &&
                apkBytes[i + 2] == 0x05.toByte() && apkBytes[i + 3] == 0x06.toByte()
            ) { eocd = i; break }
        }
        if (eocd < 0) return emptySet()
        val cdOffset = u32(eocd + 16).toInt()
        if (cdOffset < 24 || cdOffset > apkBytes.size) return emptySet()
        val magic = "APK Sig Block 42"
        for (i in magic.indices) {
            if (apkBytes[cdOffset - 16 + i] != magic[i].code.toByte()) return emptySet()
        }
        val blockSize = u64(cdOffset - 24)
        val blockStart = cdOffset - 8 - blockSize.toInt()
        if (blockStart < 0) return emptySet()
        val hashes = mutableSetOf<String>()
        var pos = blockStart + 8
        val pairsEnd = cdOffset - 24
        while (pos + 12 <= pairsEnd) {
            val pairLen = u64(pos).toInt()
            if (pairLen < 4 || pos + 8 + pairLen > pairsEnd + 8) break
            val id = u32(pos + 8)
            val valueStart = pos + 12
            val valueEnd = pos + 8 + pairLen
            if (id == 0x7109871aL || id == 0xf05368c0L || id == 0x1b93ad61L) {
                // Sequence of length-prefixed signers.
                var s = valueStart
                while (s + 4 <= valueEnd) {
                    val signerLen = u32(s).toInt()
                    val signerStart = s + 4
                    val signerEnd = minOf(signerStart + signerLen, valueEnd)
                    // apksigner writes a redundant content-length after the
                    // signer length; signed data follows it. Detect by size:
                    // if the next length equals signerLen-4, skip it.
                    var p = signerStart
                    if (p + 4 <= signerEnd && u32(p).toInt() == signerLen - 4) p += 4
                    // Signed data (length-prefixed): digests seq, certs seq, ...
                    if (p + 4 <= signerEnd) {
                        val signedDataLen = u32(p).toInt()
                        val sdStart = p + 4
                        val sdEnd = minOf(sdStart + signedDataLen, signerEnd)
                        var q = sdStart
                        // Skip digests sequence.
                        if (q + 4 <= sdEnd) {
                            val digestsLen = u32(q).toInt()
                            q += 4 + digestsLen
                        }
                        // Certificates sequence: length-prefixed DER certs.
                        if (q + 4 <= sdEnd) {
                            val certsLen = u32(q).toInt()
                            q += 4
                            val certsEnd = minOf(q + certsLen, sdEnd)
                            while (q + 4 <= certsEnd) {
                                val certLen = u32(q).toInt()
                                q += 4
                                if (certLen <= 0 || q + certLen > certsEnd) break
                                val cert = apkBytes.copyOfRange(q, q + certLen)
                                // Sanity: DER certificate starts with SEQUENCE.
                                if (cert.isNotEmpty() && cert[0] == 0x30.toByte()) {
                                    hashes += java.security.MessageDigest
                                        .getInstance("SHA-256").digest(cert)
                                        .joinToString("") { "%02x".format(it) }
                                }
                                q += certLen
                            }
                        }
                    }
                    s = signerStart + signerLen
                }
            }
            pos += 8 + pairLen
        }
        hashes
    } catch (e: Exception) {
        emptySet()
    }
}

/** True when the two cert-hash sets share at least one certificate. */
fun certSetsMatch(installed: Set<String>, update: Set<String>): Boolean =
    installed.isNotEmpty() && update.isNotEmpty() &&
        installed.intersect(update).isNotEmpty()
