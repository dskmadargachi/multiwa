package com.example.messenger

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    -1 to ""
}

private fun fetchLatestRelease(): Triple<String, String, List<ReleaseAsset>> {
    val c = URL(UPDATE_API).openConnection() as HttpURLConnection
    c.connectTimeout = 15000
    c.readTimeout = 20000
    c.setRequestProperty("Accept", "application/vnd.github+json")
    c.setRequestProperty("User-Agent", "MultiWA-updater")
    val code = c.responseCode
    val text = try {
        (if (code in 200..299) c.inputStream else c.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
    } finally { try { c.disconnect() } catch (e: Exception) { } }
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

private suspend fun downloadApk(url: String, dest: File, expectedSize: Long,
    onProgress: (Float) -> Unit) {
    val parsed = URL(url)
    if (parsed.protocol != "https" || parsed.host != "github.com")
        throw Exception("Update download address is not trusted.")
    val c = parsed.openConnection() as HttpURLConnection
    c.connectTimeout = 20000
    c.readTimeout = 60000
    c.setRequestProperty("User-Agent", "MultiWA-updater")
    c.instanceFollowRedirects = true
    val code = c.responseCode
    if (code !in 200..299) throw Exception("Download failed (HTTP $code)")
    val total = c.contentLengthLong
    val cap = if (expectedSize > 0) expectedSize else 200L * 1024 * 1024
    if (total > cap) { try { c.disconnect() } catch (e: Exception) { }
        throw Exception("Update file is larger than expected. Download cancelled.") }
    dest.parentFile?.mkdirs()
    val tmp = File(dest.parentFile, dest.name + ".part")
    // Cancel must actually stop the transfer: disconnecting breaks the
    // blocking read, and the partial file is removed.
    val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
        if (cause is CancellationException) try { c.disconnect() } catch (e: Exception) { }
    }
    try {
        c.inputStream.use { input ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                var lastPct = -1
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    done += n
                    if (done > cap) throw Exception(
                        "Update file is larger than expected. Download cancelled.")
                    out.write(buf, 0, n)
                    if (total > 0) {
                        val pct = ((done * 100) / total).toInt()
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
        }
    } catch (e: CancellationException) {
        try { tmp.delete() } catch (ignored: Exception) { }
        throw e
    } finally {
        cancelHandle?.dispose()
    }
    if ((total > 0 && tmp.length() != total) ||
        (expectedSize > 0 && tmp.length() != expectedSize)) {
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
    try {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    } catch (e: Exception) {
        android.widget.Toast.makeText(ctx, "Installer could not open. Download the update again.", android.widget.Toast.LENGTH_LONG).show()
    }
}


/**
 * Verify a downloaded APK before offering Install: same package and strictly
 * newer versionCode only.
 *
 * Deliberately NO signing-certificate pre-check here. It was tried three
 * times (PackageManager signingInfo, parsing the downloaded APK's signing
 * block, parsing our own installed APK) and on the owner's Honor/MagicOS
 * phone it kept false-rejecting correctly same-signed updates with varying
 * wrong "app" hashes (d0dd8497, then 01c6335f, while the real cert and the
 * update's cert are both 7629f7a4 - verified by apksigner and by parsing
 * the real APK files locally, 2026-12-21). Reading the whole 67 MB installed
 * APK into memory on the UI thread to do it was also wasteful.
 * The check is redundant anyway: Android's installer itself refuses to
 * install a differently-signed APK over this app, so a wrong-key file can
 * never replace MultiWA or touch its data - the system prompt simply fails.
 * The download also only ever comes from the official GitHub release asset
 * named multiwa.apk (see UpdateLogic.pickApkAsset).
 * Returns null when OK, else a plain-language problem.
 */
fun verifyUpdateApk(ctx: Context, apk: File, curCode: Int,
    expectedCode: Int = 0, expectedSize: Long = 0, expectedSha256: String = ""): String? {
    if (curCode <= 0) return "Could not read this app's version. Nothing to install."
    if (expectedSize > 0 && apk.length() != expectedSize)
        return "The downloaded file size does not match the release. Please download again."
    if (expectedSha256.isNotBlank()) {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        try {
            apk.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
        } catch (e: Exception) {
            return "The downloaded file could not be checked. Please download again."
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!java.security.MessageDigest.isEqual(
                actual.toByteArray(), expectedSha256.lowercase().toByteArray()))
            return "The downloaded file does not match the release checksum. It will not be installed."
    }
    val pm = ctx.packageManager
    val info = pm.getPackageArchiveInfo(apk.absolutePath, 0)
        ?: return "The downloaded file is not a valid app package. Please download again."
    if (info.packageName != ctx.packageName)
        return "This update is for a different app (${info.packageName}). It will not be installed."
    val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt()
    else @Suppress("DEPRECATION") info.versionCode
    if (code <= curCode)
        return "This download (v${info.versionName}) is not newer than your app. Nothing to install."
    if (expectedCode > 0 && code != expectedCode)
        return "This download is not the release version that was checked. It will not be installed."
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
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var downloaded by remember { mutableStateOf<File?>(null) }
    var needPermission by remember { mutableStateOf(false) }
    var downloadError by remember { mutableStateOf("") }
    var checkJob by remember { mutableStateOf<Job?>(null) }

    // Returning from the install-permission Settings screen: recheck.
    LaunchedEffect(needPermission) {
        while (needPermission) {
            kotlinx.coroutines.delay(1000)
            if (canInstall(ctx)) needPermission = false
        }
    }

    fun check() {
        if (checkJob?.isActive == true || downloading) return
        if (curCode <= 0) {
            checking = false
            error = "Could not read this app's version. Update check is unavailable."
            return
        }
        checking = true; error = ""; downloadError = ""; upToDate = false; update = null
        checkJob = scope.launch {
            try {
                val (tag, body, assets) = withContext(Dispatchers.IO) { fetchLatestRelease() }
                val found = updateFromRelease(tag, body, assets, curCode)
                if (found == null) upToDate = true else {
                    update = found
                    // Already downloaded earlier? Reuse the cached APK
                    // instead of downloading ~20 MB again. Old versions'
                    // APKs are removed so the cache does not grow.
                    val dir = File(ctx.cacheDir, "updates")
                    val dest = File(dir, "multiwa-v${found.versionName}.apk")
                    dir.listFiles()?.forEach { f ->
                        if (f.name != dest.name) try { f.delete() } catch (e: Exception) { }
                    }
                    val cachedOk = dest.isFile && dest.length() == found.apkSize &&
                        withContext(Dispatchers.IO) {
                            verifyUpdateApk(ctx, dest, curCode, found.versionCode,
                                found.apkSize, found.sha256)
                        } == null
                    if (cachedOk) {
                        downloaded = dest
                    } else if (dest.isFile) {
                        try { dest.delete() } catch (e: Exception) { }
                    }
                }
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
        title = { Text("Check for update (v$curName)") },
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
                        Text("You are up to date (v$curName)", fontWeight = FontWeight.SemiBold)
                    }
                    update != null -> {
                        val u = update!!
                        Text(
                            "Update available — MultiWA v${u.versionName}" +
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
                        // Release notes were downloaded but never shown.
                        val notes = u.notes.lines()
                            .filterNot { it.trim().startsWith("versionCode:", ignoreCase = true) ||
                                it.trim().startsWith("SHA-256:", ignoreCase = true) }
                            .joinToString("\n").trim()
                        if (notes.isNotEmpty()) {
                            Text("What's new", fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodyMedium)
                            Text(notes, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.heightIn(max = 180.dp)
                                    .verticalScroll(rememberScrollState()))
                        }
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
                        if (downloadError.isNotEmpty()) {
                            Text(downloadError, color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall)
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
                // v1.29: actions stacked full-width below the text (was a
                // squeezed side-by-side row): Download with download icon,
                // Later with clock icon, label beside the icon.
                Spacer(Modifier.height(4.dp))
                when {
                    error.isNotEmpty() -> Button(
                        onClick = { check() },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109))
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp)); Text("Try again")
                    }
                    update != null && downloaded == null -> Button(
                        enabled = !downloading,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109)),
                        onClick = {
                            val u = update!!
                            if (downloadJob?.isActive == true) return@Button
                            downloading = true; progress = 0f; downloadError = ""
                            downloadJob = scope.launch {
                                try {
                                    val dest = File(File(ctx.cacheDir, "updates"), "multiwa-v${u.versionName}.apk")
                                    withContext(Dispatchers.IO) {
                                        downloadApk(u.apkUrl, dest, u.apkSize) { p -> progress = p }
                                    }
                                    val problem = withContext(Dispatchers.IO) {
                                        verifyUpdateApk(ctx, dest, curCode, u.versionCode,
                                            u.apkSize, u.sha256)
                                    }
                                    if (problem != null) { dest.delete(); downloadError = problem }
                                    else downloaded = dest
                                } catch (e: CancellationException) {
                                    // Cancelled by the owner: not an error.
                                } catch (e: Exception) {
                                    downloadError = e.message ?: "Download failed. Please try again."
                                }
                                downloading = false; downloadJob = null
                            }
                        }
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (downloading) "Downloading…"
                            else if (downloadError.isNotEmpty()) "Try download again"
                            else "Download & install")
                    }
                    update != null && downloaded != null -> Button(
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109)),
                        onClick = {
                            if (canInstall(ctx)) {
                                needPermission = false
                                val u = update
                                val apk = downloaded
                                if (u != null && apk != null) scope.launch {
                                    val problem = withContext(Dispatchers.IO) {
                                        verifyUpdateApk(ctx, apk, curCode, u.versionCode,
                                            u.apkSize, u.sha256)
                                    }
                                    if (problem != null) {
                                        try { apk.delete() } catch (e: Exception) { }
                                        downloaded = null; downloadError = problem
                                    } else openInstallPrompt(ctx, apk)
                                }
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
                        Spacer(Modifier.width(8.dp)); Text("Install")
                    }
                }
                if (downloading) OutlinedButton(
                    onClick = { downloadJob?.cancel() },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text("Cancel download")
                }
                // "Later" only makes sense when an update is actually waiting.
                // Checking / error / up-to-date states get a plain Close.
                OutlinedButton(
                    onClick = onClose, enabled = !downloading,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    if (update != null && error.isEmpty()) {
                        Icon(Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp)); Text("Later")
                    } else {
                        Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp)); Text("Close")
                    }
                }
            }
        },
        confirmButton = {}
    )
}
