package com.example.messenger

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val UPDATE_API =
    "https://api.github.com/repos/dskmadargachi/multiwa/releases/latest"

fun currentVersion(ctx: Context): Pair<Int, String> = try {
    val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt()
    else @Suppress("DEPRECATION") info.versionCode
    code to (info.versionName ?: "")
} catch (e: Exception) {
    0 to ""
}

private fun fetchLatestRelease(): Triple<String, String, List<ReleaseAsset>> {
    val c = URL(UPDATE_API).openConnection() as HttpURLConnection
    c.connectTimeout = 15000
    c.readTimeout = 20000
    c.setRequestProperty("Accept", "application/vnd.github+json")
    c.setRequestProperty("User-Agent", "MultiWA-updater")
    val code = c.responseCode
    val text = (if (code in 200..299) c.inputStream else c.errorStream)
        .bufferedReader().use { it.readText() }
    if (code !in 200..299) throw Exception("GitHub answered HTTP $code")
    val j = JSONObject(text)
    val assets = mutableListOf<ReleaseAsset>()
    val arr = j.optJSONArray("assets")
    if (arr != null) for (i in 0 until arr.length()) {
        val a = arr.getJSONObject(i)
        assets += ReleaseAsset(
            a.optString("name", ""),
            a.optString("browser_download_url", ""),
            a.optLong("size", 0)
        )
    }
    return Triple(j.optString("tag_name", ""), j.optString("body", ""), assets)
}

private fun downloadApk(url: String, dest: File, onProgress: (Float) -> Unit) {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 20000
    c.readTimeout = 60000
    c.setRequestProperty("User-Agent", "MultiWA-updater")
    c.instanceFollowRedirects = true
    val code = c.responseCode
    if (code !in 200..299) throw Exception("Download failed (HTTP $code)")
    val total = c.contentLengthLong
    dest.parentFile?.mkdirs()
    val tmp = File(dest.parentFile, dest.name + ".part")
    c.inputStream.use { input ->
        tmp.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            var done = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                done += n
                if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
            }
        }
    }
    if (total > 0 && tmp.length() != total) {
        tmp.delete()
        throw Exception("Download incomplete. Please try again.")
    }
    if (dest.exists()) dest.delete()
    if (!tmp.renameTo(dest)) {
        tmp.copyTo(dest, overwrite = true)
        tmp.delete()
    }
    onProgress(1f)
}

private fun openInstallPrompt(ctx: Context, apk: File) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", apk)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    ctx.startActivity(intent)
}


/**
 * Verify a downloaded APK before offering Install: same package, strictly
 * newer versionCode, and the SAME signing certificate as the installed app.
 * A differently-signed APK can never install over this one (Android would
 * demand an uninstall first) - say so clearly instead of failing cryptically.
 * Returns null when OK, else a plain-language problem.
 */
fun verifyUpdateApk(ctx: Context, apk: File, curCode: Int): String? {
    val pm = ctx.packageManager
    // Both flags together: on Android 13 getPackageArchiveInfo() returns a
    // null signingInfo unless GET_SIGNATURES is also passed (issue 243324820),
    // and some OEM parsers return non-DER signer bytes for v2/v3-only APKs.
    // That made v1.6 reject the correctly same-signed v1.7 update. The
    // downloaded APK's certs are therefore read directly from its signing
    // block (apkSignerCertHashes), with PackageManager only as a fallback.
    @Suppress("DEPRECATION")
    val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
    val info = pm.getPackageArchiveInfo(apk.absolutePath, flags)
        ?: return "The downloaded file is not a valid app package. Please download again."
    if (info.packageName != ctx.packageName)
        return "This update is for a different app (${info.packageName}). It will not be installed."
    val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt()
    else @Suppress("DEPRECATION") info.versionCode
    if (code <= curCode)
        return "This download (v${info.versionName}) is not newer than your app. Nothing to install."
    fun certHashes(pi: android.content.pm.PackageInfo): Set<String> {
        val sigs = mutableListOf<android.content.pm.Signature>()
        if (Build.VERSION.SDK_INT >= 28) {
            pi.signingInfo?.apkContentsSigners?.let { sigs += it }
            pi.signingInfo?.signingCertificateHistory?.let { sigs += it }
        }
        @Suppress("DEPRECATION") pi.signatures?.let { sigs += it }
        return sigs.map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.toSet()
    }
    val installed = try { pm.getPackageInfo(ctx.packageName, flags) } catch (e: Exception) { null }
    if (installed != null) {
        // Read OUR OWN cert from the installed APK file's signing block, not
        // PackageManager: on the owner's Honor/MagicOS, signingInfo for the
        // installed app returned signer bytes hashing to d0dd8497 while the
        // real cert (and the update's) is 7629f7a4, so v1.8 falsely rejected
        // the same-signed v1.9 update (2026-12-20). PackageManager is only a
        // fallback when the signing block cannot be parsed.
        var mine = try {
            val paths = mutableListOf(ctx.applicationInfo.sourceDir)
            ctx.applicationInfo.splitSourceDirs?.let { paths += it }
            paths.flatMap { p ->
                try { apkSignerCertHashes(File(p).readBytes()) } catch (e: Exception) { emptySet() }
            }.toSet()
        } catch (e: Exception) { emptySet() }
        if (mine.isEmpty()) mine = certHashes(installed)
        var theirs = try { apkSignerCertHashes(apk.readBytes()) } catch (e: Exception) { emptySet() }
        if (theirs.isEmpty()) theirs = certHashes(info)
        if (mine.isNotEmpty() && theirs.isNotEmpty() && !certSetsMatch(mine, theirs))
            return "This update was signed with a different key, so Android cannot install it over " +
                "your app (it would ask you to uninstall first). It will not be installed. " +
                "Please tell RajeshShop - the update file on the server is wrong. " +
                "(app ${mine.first().take(8)}, update ${theirs.first().take(8)})"
    }
    return null
}

private fun canInstall(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

@Composable
fun UpdateDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val (curCode, curName) = remember { currentVersion(ctx) }
    var checking by remember { mutableStateOf(true) }
    var update by remember { mutableStateOf<UpdateRelease?>(null) }
    var upToDate by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var downloaded by remember { mutableStateOf<File?>(null) }
    var needPermission by remember { mutableStateOf(false) }

    fun check() {
        checking = true; error = ""; upToDate = false; update = null
        scope.launch {
            try {
                val (tag, body, assets) = withContext(Dispatchers.IO) { fetchLatestRelease() }
                val found = updateFromRelease(tag, body, assets, curCode)
                if (found == null) upToDate = true else update = found
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Could not check for updates. Check your internet and try again."
            }
            checking = false
        }
    }

    LaunchedEffect(Unit) { check() }

    AlertDialog(
        onDismissRequest = { if (!downloading) onClose() },
        icon = {
            Icon(Icons.Filled.SystemUpdate, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary)
        },
        title = { Text("Check for update") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "You are using MultiWA v$curName",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                when {
                    checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Checking GitHub for a new version…")
                    }
                    error.isNotEmpty() -> Text(error, color = MaterialTheme.colorScheme.error)
                    upToDate -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("You already have the latest version.", fontWeight = FontWeight.SemiBold)
                    }
                    update != null -> {
                        val u = update!!
                        Text(
                            "Update available: MultiWA v${u.versionName}" +
                                if (u.apkSize > 0) " (${formatBytes(u.apkSize)})" else "",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            "It installs over this version. Your accounts, chats and settings stay. " +
                                "Never uninstall MultiWA to update.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (downloading) {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "Downloading… ${(progress * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (downloaded != null && !downloading) {
                            Text(
                                "Download complete. Tap Install and allow the update.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (needPermission) {
                            Text(
                                "Android needs your permission first: on the next screen turn on " +
                                    "\"Allow from this source\" for MultiWA, then come back and tap Install again.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                when {
                    error.isNotEmpty() -> TextButton(onClick = { check() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Try again")
                    }
                    update != null && downloaded == null -> TextButton(
                        enabled = !downloading,
                        onClick = {
                            val u = update!!
                            downloading = true; progress = 0f; error = ""
                            scope.launch {
                                try {
                                    val dest = File(File(ctx.cacheDir, "updates"), "multiwa-v${u.versionName}.apk")
                                    withContext(Dispatchers.IO) {
                                        downloadApk(u.apkUrl, dest) { p -> progress = p }
                                    }
                                    val problem = verifyUpdateApk(ctx, dest, curCode)
                                    if (problem != null) { dest.delete(); error = problem }
                                    else downloaded = dest
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    error = e.message ?: "Download failed. Please try again."
                                }
                                downloading = false
                            }
                        }
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (downloading) "Downloading…" else "Download update")
                    }
                    update != null && downloaded != null -> TextButton(
                        onClick = {
                            if (canInstall(ctx)) {
                                needPermission = false
                                openInstallPrompt(ctx, downloaded!!)
                            } else {
                                needPermission = true
                                try {
                                    ctx.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                            Uri.parse("package:" + ctx.packageName)
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } catch (e: Exception) {
                                    error = "Open Android Settings > Apps > MultiWA > Install unknown apps and allow it."
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Filled.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Install")
                    }
                }
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onClose, enabled = !downloading) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("Close")
                }
            }
        }
    )
}
