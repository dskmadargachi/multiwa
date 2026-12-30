package com.example.messenger

import com.therajesh.agent.NodeService as AgentNodeService

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import android.Manifest
import androidx.compose.material.icons.filled.KeyboardArrowDown
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import android.media.MediaRecorder
import android.os.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.Delete
import androidx.compose.ui.unit.sp
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.core.content.FileProvider
import java.io.File
import android.util.LruCache
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Poll
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.PhoneMissed
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.DonutLarge
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TimerOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.rememberLottieComposition
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Calendar

data class Acc(val id: Int, val name: String, val state: String, val qr: String = "", val hideOnline: Boolean = false, val readReceipts: Boolean = true, val hideDoubleTick: Boolean = false, val error: String = "", val number: String = "", val unread: Int = 0, val hideLastSeen: Boolean = false, val keepDeleted: Boolean = true, val keepViewOnce: Boolean = true, val linked: Boolean = false, val privacyError: String = "", val avatar: String = "")
data class Msg(
    val id: Int, val dir: String, val number: String, val body: String,
    val status: String, val ts: Long, val error: String,
    val mediaKey: String = "", val mediaType: String = "", val mediaName: String = "", val mediaMime: String = "",
    val replyText: String = "", val reaction: String = "", val myReaction: String = "",
    val edited: Boolean = false, val deleted: Boolean = false, val ptt: Boolean = false, val viewOnce: Boolean = false, val starred: Boolean = false,
    val sender: String = "", val senderName: String = "",
    val pollVotes: String = "", val myPollVote: String = "", val sentAt: Long = 0, val deliveredAt: Long = 0, val readAtReceipt: Long = 0, val receipts: String = ""
)
data class Conv(
    val number: String, val body: String, val dir: String, val mediaType: String, val ts: Long, val unread: Int,
    val avatar: String = "", val name: String = "", val status: String = "", val pinned: Boolean = false, val archived: Boolean = false, val muted: Boolean = false, val presence: String = "unknown", val disappearing: Int = 0
)

fun isGroup(number: String) = number.startsWith("g:")
// Name priority is resolved on the local server from Baileys synced
// contacts: saved name > push/notify name > number. No phone address
// book permission is used anywhere in MultiWA.
fun convTitle(number: String, name: String) =
    if (name.isNotBlank()) name else if (isGroup(number)) "Group" else "+$number"

private fun sameDay(a: Long, b: Long): Boolean {
    val x = Calendar.getInstance().apply { timeInMillis = a }
    val y = Calendar.getInstance().apply { timeInMillis = b }
    return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR)
}
fun dayLabel(ts: Long): String {
    val now = System.currentTimeMillis()
    return when {
        sameDay(ts, now) -> "Today"
        sameDay(ts, now - 86_400_000L) -> "Yesterday"
        else -> SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(Date(ts))
    }
}
fun chatListTime(ts: Long): String {
    val now = System.currentTimeMillis()
    return when {
        sameDay(ts, now) -> timeFmt.format(Date(ts))
        sameDay(ts, now - 86_400_000L) -> "Yesterday"
        else -> SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(ts))
    }
}

fun lastSeenText(ts0: Long): String {
    val ts = minOf(ts0, System.currentTimeMillis())
    val tz = java.util.TimeZone.getTimeZone("Asia/Kolkata")
    val now = Calendar.getInstance(tz); val t = Calendar.getInstance(tz).apply { timeInMillis = ts }
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault()).apply { timeZone = tz }
    val sameDay = now.get(Calendar.YEAR) == t.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == t.get(Calendar.DAY_OF_YEAR)
    val y = Calendar.getInstance(tz).apply { add(Calendar.DAY_OF_YEAR, -1) }
    val yesterday = y.get(Calendar.YEAR) == t.get(Calendar.YEAR) && y.get(Calendar.DAY_OF_YEAR) == t.get(Calendar.DAY_OF_YEAR)
    return when {
        sameDay -> "last seen today at " + fmt.format(Date(ts))
        yesterday -> "last seen yesterday at " + fmt.format(Date(ts))
        else -> "last seen " + SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).apply { timeZone = tz }.format(Date(ts))
    }
}
fun istText(ts: Long): String = if (ts <= 0) "—" else
    SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).apply { timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata") }.format(Date(ts))

fun parseMsg(it: JSONObject) = Msg(
    it.optInt("id", 0), it.optString("direction", ""), it.optString("number", ""),
    it.optString("body", ""), it.optString("status", ""), it.optLong("created_at", 0L),
    if (it.isNull("error")) "" else it.getString("error"),
    if (it.isNull("media_key")) "" else it.getString("media_key"),
    if (it.isNull("media_type")) "" else it.getString("media_type"),
    if (it.isNull("media_name")) "" else it.getString("media_name"),
    if (it.isNull("media_mime")) "" else it.getString("media_mime"),
    if (it.isNull("reply_text")) "" else it.optString("reply_text", ""),
    if (it.isNull("reaction")) "" else it.optString("reaction", ""),
    if (it.isNull("my_reaction")) "" else it.optString("my_reaction", ""),
    it.optInt("edited", 0) == 1, it.optInt("deleted", 0) == 1, it.optInt("ptt", 0) == 1, it.optInt("view_once", 0) == 1, it.optInt("starred", 0) == 1,
    if (it.isNull("sender")) "" else it.optString("sender", ""),
    if (it.isNull("sender_name")) "" else it.optString("sender_name", ""),
    if (it.isNull("poll_votes")) "" else it.optString("poll_votes", ""),
    if (it.isNull("my_poll_vote")) "" else it.optString("my_poll_vote", ""),
    it.optLong("sent_at",0), it.optLong("delivered_at",0), it.optLong("read_at_receipt",0),
    if (it.isNull("receipts")) "" else it.optString("receipts","")
)

fun parseConv(it: JSONObject) = Conv(
    it.optString("number", ""), it.optString("body", ""), it.optString("direction", ""),
    if (it.isNull("media_type")) "" else it.optString("media_type", ""),
    it.optLong("ts", 0L), it.optInt("unread", 0),
    if (it.isNull("avatar")) "" else it.optString("avatar", ""),
    if (it.isNull("name")) "" else it.optString("name", ""),
    if (it.isNull("status")) "" else it.optString("status", ""),
    it.optBoolean("pinned", false), it.optBoolean("archived", false),
    it.optBoolean("muted", false), it.optString("presence","unknown"), it.optInt("disappearing",0)
)

// ---------- binary helpers (media) ----------
fun callBytes(base: String, key: String, path: String): ByteArray {
    val c = URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection
    c.connectTimeout = 15000; c.readTimeout = 30000
    c.setRequestProperty("x-api-key", key)
    if (c.responseCode !in 200..299) { try { c.disconnect() } catch (e: Exception) { }; throw Exception("HTTP ${c.responseCode}") }
    // Stream with a hard cap: a huge file must not OOM the app.
    val cap = 30 * 1024 * 1024
    return c.inputStream.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf); if (n < 0) break
            if (out.size() + n > cap) throw Exception("File too large (max 30 MB)")
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }
}

/** v1.44: media download with real progress (owner: click showed blank/black
 * until loaded). Streams chunk by chunk and reports 0-100% from
 * Content-Length; -1 when the server gives no length. */
fun callBytesProgress(base: String, key: String, path: String, onProgress: (Int) -> Unit): ByteArray {
    val c = URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection
    c.connectTimeout = 15000; c.readTimeout = 60000
    c.setRequestProperty("x-api-key", key)
    if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
    val total = c.contentLengthLong
    val cap = 30 * 1024 * 1024
    return c.inputStream.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var lastPct = -2
        while (true) {
            val n = input.read(buf); if (n < 0) break
            if (out.size() + n > cap) throw Exception("File too large (max 30 MB)")
            out.write(buf, 0, n)
            val pct = if (total > 0) ((out.size() * 100L) / total).toInt().coerceIn(0, 100) else -1
            if (pct != lastPct) { lastPct = pct; onProgress(pct) }
        }
        onProgress(100)
        out.toByteArray()
    }
}

/** Read a picked file with the size checked BEFORE loading it into RAM. */
fun readUriCapped(ctx: Context, uri: Uri, maxBytes: Long): ByteArray {
    val size = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.SIZE)
            if (c.moveToFirst() && i >= 0 && !c.isNull(i)) c.getLong(i) else -1L
        } ?: -1L
    } catch (e: Exception) { -1L }
    if (size > maxBytes) throw Exception("File too large (max ${maxBytes / 1024 / 1024} MB)")
    return ctx.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf); if (n < 0) break
            if (out.size() + n > maxBytes) throw Exception("File too large (max ${maxBytes / 1024 / 1024} MB)")
            out.write(buf, 0, n)
        }
        out.toByteArray()
    } ?: throw Exception("File could not be read")
}

fun uploadBytes(base: String, key: String, name: String, mime: String, data: ByteArray): String {
    val q = "?name=" + java.net.URLEncoder.encode(name, "UTF-8") + "&mime=" + java.net.URLEncoder.encode(mime, "UTF-8")
    val c = URL(base.trimEnd('/') + "/api/media" + q).openConnection() as HttpURLConnection
    c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 60000
    c.setRequestProperty("x-api-key", key)
    c.setRequestProperty("Content-Type", "application/octet-stream")
    c.doOutput = true
    c.setFixedLengthStreamingMode(data.size)
    c.outputStream.use { it.write(data) }
    val code = c.responseCode
    val text = try {
        (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
    } finally { try { c.disconnect() } catch (e: Exception) { } }
    if (code !in 200..299) throw Exception("HTTP $code: $text")
    return JSONObject(text).getString("key")
}

// v1.60 image cache: memory LruCache sized to heap + 64MB disk cache
// (avatars/media thumbs survive restart, oldest trimmed first).
private val imageCache = object : LruCache<String, Bitmap>(
    (Runtime.getRuntime().maxMemory() / 8).toInt().coerceIn(16 * 1024 * 1024, 48 * 1024 * 1024)) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}
private fun diskCacheFile(ctx: Context, key: String): File {
    val dir = File(ctx.cacheDir, "imgcache").apply { mkdirs() }
    val name = java.security.MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
    return File(dir, name + ".jpg")
}
fun diskCacheGet(ctx: Context, key: String, maxSide: Int): Bitmap? = try {
    val f = diskCacheFile(ctx, key)
    if (f.isFile && f.length() > 0) { f.setLastModified(System.currentTimeMillis()); decodeScaled(f.readBytes(), maxSide) } else null
} catch (e: Exception) { null }
fun diskCachePut(ctx: Context, key: String, bmp: Bitmap) {
    try {
        val f = diskCacheFile(ctx, key)
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        val dir = f.parentFile ?: return
        var total = dir.listFiles()?.sumOf { it.length() } ?: 0L
        if (total > 64L * 1024 * 1024) {
            dir.listFiles()?.sortedBy { it.lastModified() }?.forEach {
                if (total <= 48L * 1024 * 1024) return@forEach
                total -= it.length(); it.delete()
            }
        }
    } catch (e: Exception) { }
}

fun decodeScaled(bytes: ByteArray, maxSide: Int = 900): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    var sample = 1
    while (o.outWidth / sample > maxSide * 2 || o.outHeight / sample > maxSide * 2) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

fun openFileBytes(ctx: Context, bytes: ByteArray, name: String, mime: String) {
    val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "file" })
    file.writeBytes(bytes)
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try { ctx.startActivity(Intent.createChooser(i, name)) }
    catch (e: Exception) { android.widget.Toast.makeText(ctx, "No app can open this file", android.widget.Toast.LENGTH_LONG).show() }
}

fun call(base: String, key: String, method: String, path: String, body: JSONObject? = null): String {
    val c = URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection
    c.requestMethod = method
    c.connectTimeout = 10000
    c.readTimeout = 10000
    c.setRequestProperty("x-api-key", key)
    if (body != null) {
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
    }
    val code = c.responseCode
    val text = try {
        (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
    } finally { try { c.disconnect() } catch (e: Exception) { } }
    if (code !in 200..299) throw Exception("HTTP $code: $text")
    return text
}

// ---------- theme (WhatsApp look, premium refresh v1.4) ----------
// Stitch design system v1.13: exact tokens, flat teal header (no gradient).
val WaGreen = Color(0xFF25D366)
val WaTeal = Color(0xFF075E54)
val KeptGreen = Color(0xFF1C695F)
private val LightColors = lightColorScheme(
    primary = Color(0xFF075E54), onPrimary = Color.White,
    primaryContainer = Color(0xFFA8F0E3), onPrimaryContainer = Color(0xFF00201C),
    secondary = Color(0xFF006D2F), onSecondary = Color.White,
    secondaryContainer = Color(0xFFC5FFC9), onSecondaryContainer = Color(0xFF002109),
    tertiary = Color(0xFF25D366), onTertiary = Color(0xFF002109),
    background = Color(0xFFFFFFFF), onBackground = Color(0xFF111B21),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF111B21),
    surfaceVariant = Color(0xFFF0F2F5), onSurfaceVariant = Color(0xFF556067),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFF0F2F5), surfaceContainerHigh = Color(0xFFE9EDEF),
    surfaceContainerHighest = Color(0xFFE9EDEF),
    outline = Color(0xFF6E7880), outlineVariant = Color(0xFFE9EDEF),
    error = Color(0xFFBA1A1A), onError = Color.White
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF25D366), onPrimary = Color(0xFF002109),
    primaryContainer = Color(0xFF005047), onPrimaryContainer = Color(0xFFA8F0E3),
    secondary = Color(0xFF8CD4C7), onSecondary = Color(0xFF00201C),
    secondaryContainer = Color(0xFF003731), onSecondaryContainer = Color(0xFFA8F0E3),
    tertiary = Color(0xFF53BDEB), onTertiary = Color(0xFF00201C),
    background = Color(0xFF111B21), onBackground = Color(0xFFE8F2FB),
    surface = Color(0xFF111B21), onSurface = Color(0xFFE8F2FB),
    surfaceVariant = Color(0xFF202C33), onSurfaceVariant = Color(0xFFA2ADB5),
    surfaceContainerLowest = Color(0xFF0B141A), surfaceContainerLow = Color(0xFF111B21),
    surfaceContainer = Color(0xFF202C33), surfaceContainerHigh = Color(0xFF283238),
    surfaceContainerHighest = Color(0xFF283238),
    outline = Color(0xFF88929A), outlineVariant = Color(0xFF283238),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005)
)

// v1.30: WhatsApp-style header (owner order) — plain white header in light
// mode with only the title text green; dark header in dark mode, green title.
// Icons/names stay dark (light mode) / light (dark mode) like WhatsApp.
@Composable fun topBarColor() = if (isSystemInDarkTheme()) Color(0xFF111B21) else Color.White
@Composable fun topBarBrush(): Brush = Brush.horizontalGradient(listOf(topBarColor(), topBarColor()))
@Composable fun topBarTitle() = if (isSystemInDarkTheme()) WaGreen else Color(0xFF008069)
@Composable fun topBarText() = if (isSystemInDarkTheme()) Color(0xFFE8F2FB) else Color(0xFF111B21)
@Composable fun chatBg() = if (isSystemInDarkTheme()) Color(0xFF0B141A) else Color(0xFFECE5DD)
@Composable fun outBubble() = if (isSystemInDarkTheme()) Color(0xFF005047) else Color(0xFFD9FDD3)
@Composable fun inBubble() = if (isSystemInDarkTheme()) Color(0xFF202C33) else Color.White
@Composable fun fabColor() = Color(0xFF25D366)
@Composable fun unreadGreen() = if (isSystemInDarkTheme()) WaGreen else Color(0xFF008069)
private val ReadBlue = Color(0xFF53BDEB)
private val ReadBlueLight = Color(0xFF01579B)

// Accessibility: a clickable row/box announces itself as one button with
// this label (decorative icons beside visible text stay contentDescription
// = null on purpose, so TalkBack does not read everything twice).
fun Modifier.a11yButton(label: String, merge: Boolean = true): Modifier =
    this.semantics(mergeDescendants = merge) { role = Role.Button; contentDescription = label }

@Composable
fun KeptBadge() {
    Surface(color = KeptGreen, shape = RoundedCornerShape(6.dp)) {
        Text("Kept", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

// Account switcher pill shown in headers (design: avatar + name + expand).
@Composable
fun AccountPill(name: String, compact: Boolean = false, avatarKey: String = "", url: String = "", key: String = "", number: String = "", onClick: () -> Unit) {
    // v1.62 (owner order): profile photo/icon ONLY beside the three-dot
    // menu — no name, no chevron, no pill text. Tap opens the account
    // switcher list (showAccounts / AccountManager).
    Box(
        Modifier.size(40.dp).clip(CircleShape)
            .a11yButton("Switch account. Current account: $name")
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Avatar(number.ifBlank { name }, avatarKey, url, key, size = 34.dp, initials = initialsOf(name))
    }
}

// Stable, friendly colours for initial avatars and group sender names.
private val AvatarPalette = listOf(
    Color(0xFF075E54) to Color.White, Color(0xFF6A4C93) to Color.White,
    Color(0xFF1565C0) to Color.White, Color(0xFFAD1457) to Color.White,
    Color(0xFFBF360C) to Color.White, Color(0xFF2E7D32) to Color.White,
    Color(0xFF00838F) to Color.White, Color(0xFF5D4037) to Color.White
)
fun avatarColors(seed: String): Pair<Color, Color> =
    AvatarPalette[(seed.hashCode().mod(AvatarPalette.size))]
@Composable
fun senderColor(seed: String): Color {
    val dark = isSystemInDarkTheme()
    val light = listOf(Color(0xFF075E54), Color(0xFF6A4C93), Color(0xFF1565C0), Color(0xFFAD1457), Color(0xFFD84315), Color(0xFF2E7D32))
    val darkC = listOf(Color(0xFF4CCB84), Color(0xFFB39DDB), Color(0xFF64B5F6), Color(0xFFF48FB1), Color(0xFFFFAB91), Color(0xFF81C784))
    val list = if (dark) darkC else light
    return list[seed.hashCode().mod(list.size)]
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    // System font (no bundled Alatsi/Instrument Sans: offline-safe), design sizes/weights.
    val typo = Typography(
        displayLarge = TextStyle(fontSize = 36.sp, fontWeight = FontWeight.Bold, lineHeight = 42.sp),
        headlineLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp),
        headlineMedium = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
        titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp),
        titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp),
        labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, lineHeight = 16.sp),
        labelSmall = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, lineHeight = 14.sp)
    )
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = typo,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp),
            medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp),
            extraLarge = RoundedCornerShape(28.dp)
        ),
        content = content
    )
}

@Composable
fun stateColor(state: String): Color {
    val dark = isSystemInDarkTheme()
    return when (state) {
        "online" -> Color(0xFF25D366)
        "qr", "connecting", "waiting", "paused" -> if (dark) Color(0xFFE0A93A) else Color(0xFFB97A06)
        else -> MaterialTheme.colorScheme.error
    }
}

@Composable
fun StatusDot(state: String, size: Dp = 10.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(stateColor(state)))
}

val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

object PendingOpen {
    var account by mutableStateOf(0)
    var number by mutableStateOf("")
}

class MainActivity : ComponentActivity() {
    companion object { private var crashHandlerInstalled = false }
    private fun handleOpenIntent(i: Intent?) {
        val num = i?.getStringExtra("open_number") ?: return
        if (num.isBlank()) return
        PendingOpen.account = i.getIntExtra("open_account", 0)
        PendingOpen.number = num
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenIntent(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        // Crash log first: if startup ever crashes again, three-dot Log
        // (and the startup error screen) shows the stack trace.
        // Install once with the application context: re-wrapping on every
        // onCreate chained handlers and leaked the Activity.
        if (!crashHandlerInstalled) {
            crashHandlerInstalled = true
            val appCtx = applicationContext
            val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, e ->
                try { LogUtil.writeCrash(appCtx, e) } catch (ignored: Throwable) {}
                if (prevHandler != null) prevHandler.uncaughtException(thread, e)
                else { android.os.Process.killProcess(android.os.Process.myPid()); kotlin.system.exitProcess(10) }
            }
        }
        super.onCreate(savedInstanceState)
        handleOpenIntent(intent)
        // Baileys + local server run inside this phone (embedded Node).
        AgentNodeService.startForegroundPing(this) // v1.53: connect while opening, no 800ms wait
        // Revival safety net + last-exit reason in Log (v1.42 background fix)
        try { BackgroundGuard.enqueueRevival(this) } catch (ignored: Throwable) { }
        try { BackgroundGuard.logLastExit(this) } catch (ignored: Throwable) { }
        // Auto status-bar icon colour: dark icons on the white light-mode
        // header, light icons on the dark-mode header (v1.30).
        enableEdgeToEdge()
        setContent { AppTheme { MessengerScreen() } }
        // Notification + battery prompts live in MessengerScreen: they run
        // only after PIN unlock, at most once a week, and a dismissal is
        // remembered. (Before v1.41 they fired on every launch, battery
        // jumping straight into Android Settings over the PIN screen.)
    }
    override fun onResume() { super.onResume(); try { AgentNodeService.startForegroundPing(this) } catch (ignored: Throwable) { } }
}

// ---------- pieces ----------
@Composable
fun Notice(text: String, topInset: Boolean = false, onClick: (() -> Unit)? = null) {
    val dark = isSystemInDarkTheme()
    Surface(
        color = if (dark) Color(0xFF2A2415) else Color(0xFFFFF4D6),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (dark) Color(0xFF5A4A1F) else Color(0xFFF0D48A)),
        // Settings tab has no Scaffold topBar (its own DesignHeader sits
        // below this banner), so without the status-bar inset the banner
        // slid under the clock/status icons.
        modifier = Modifier.then(if (topInset) Modifier.statusBarsPadding() else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(if (dark) Color(0xFF4A3D16) else Color(0xFFFFE3A3)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(19.dp), tint = stateColor("qr"))
            }
            Spacer(Modifier.width(12.dp))
            Text(text, style = MaterialTheme.typography.bodySmall,
                color = if (dark) Color(0xFFF5E3B3) else Color(0xFF5C4300))
        }
    }
}

@Composable
fun Ticks(status: String) {
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    when (status) {
        "sent" -> Icon(Icons.Filled.Check, contentDescription = "Sent", modifier = Modifier.size(14.dp), tint = grey)
        "delivered", "read" -> {
            val c = if (status == "read") (if (isSystemInDarkTheme()) ReadBlue else ReadBlueLight) else grey
            Box(Modifier.width(19.dp).height(14.dp)) {
                Icon(Icons.Filled.Check, contentDescription = if (status == "read") "Read" else "Delivered",
                    modifier = Modifier.size(14.dp), tint = c)
                Icon(Icons.Filled.Check, contentDescription = null,
                    modifier = Modifier.size(14.dp).offset(x = 5.dp), tint = c)
            }
        }
        "failed" -> Icon(Icons.Filled.Warning, contentDescription = "Not sent", modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.error)
        "pending" -> Text("Queued", style = MaterialTheme.typography.labelSmall, color = grey)
        else -> Text("Sending", style = MaterialTheme.typography.labelSmall, color = grey)
    }
}

@Composable
fun MsgMeta(m: Msg, out: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (m.edited && !m.deleted) {
            Text("Edited  ", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(timeFmt.format(Date(m.ts)), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (out) {
            Spacer(Modifier.width(4.dp))
            Ticks(m.status)
        }
    }
}

@Composable
fun DayChip(label: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(color = inBubble(), shape = RoundedCornerShape(10.dp), shadowElevation = 1.dp) {
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        }
    }
}

@Composable
fun EmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(horizontal = 32.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // v1.61: clear WhatsApp-style empty state (green blob removed).
        Box(Modifier.size(84.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(4.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}


@Composable
fun LinkifiedText(body: String, onOpenChat: (String) -> Unit, onLong: () -> Unit = {},
    textColor: Color? = null, fontSize: androidx.compose.ui.unit.TextUnit? = null,
    textAlign: androidx.compose.ui.text.style.TextAlign? = null, linkColorOverride: Color? = null) {
    val ctx = LocalContext.current
    var phoneChoice by remember { mutableStateOf<String?>(null) }
    val linkColor = linkColorOverride ?: MaterialTheme.colorScheme.primary
    val annotated = remember(body, linkColor) {
        buildAnnotatedString {
            val regex = Regex("""(https?://[^\s]+|www\.[^\s]+)|((?:\+?91[\s-]?)?[6-9]\d{4}[\s-]?\d{5}|\+\d{1,3}[\s-]?\d{6,14})""")
            var last = 0
            for (match in regex.findAll(body)) {
                if (match.range.first > last) append(body.substring(last, match.range.first))
                val text = match.value
                val isLink = match.groups[1] != null
                pushStringAnnotation(if (isLink) "URL" else "PHONE", text)
                withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) { append(text) }
                pop()
                last = match.range.last + 1
            }
            if (last < body.length) append(body.substring(last))
        }
    }
    // NOT ClickableText: it eats the long-press over the message text (the
    // top/main part of the bubble), so bubble options only opened from the
    // small meta row below (Rajesh, 2026-12-22). Plain Text + our own tap
    // detector: tap still opens link/number, long-press anywhere on the
    // text opens the message options.
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = annotated,
        style = MaterialTheme.typography.bodyLarge.copy(color = textColor ?: MaterialTheme.colorScheme.onSurface,
            fontSize = fontSize ?: MaterialTheme.typography.bodyLarge.fontSize, textAlign = textAlign),
        onTextLayout = { layout = it },
        modifier = Modifier.pointerInput(annotated) {
            detectTapGestures(
                onLongPress = { onLong() },
                onTap = { pos ->
                    val offset = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                    annotated.getStringAnnotations("URL", offset, offset).firstOrNull()?.let { ann ->
                        val u = if (ann.item.startsWith("www.")) "https://" + ann.item else ann.item
                        try { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u))) } catch (e: Exception) { }
                        return@detectTapGestures
                    }
                    annotated.getStringAnnotations("PHONE", offset, offset).firstOrNull()?.let { ann ->
                        phoneChoice = ann.item
                    }
                }
            )
        }
    )
    val phone = phoneChoice
    if (phone != null) {
        val digits = phone.filter { it.isDigit() }
        val intl = when {
            digits.length == 10 -> "91" + digits
            digits.length == 11 && digits.startsWith("0") -> "91" + digits.drop(1)
            else -> digits
        }
        AlertDialog(
            onDismissRequest = { phoneChoice = null },
            title = { Text(phone) },
            text = { Text("Call this number, or chat on WhatsApp in MultiWA?") },
            confirmButton = {
                TextButton(onClick = {
                    phoneChoice = null
                    try { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_DIAL, android.net.Uri.parse("tel:+" + intl))) } catch (e: Exception) { }
                }) { Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Call") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { phoneChoice = null; onOpenChat(intl) }) { Icon(Icons.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Chat") }
                    TextButton(onClick = { phoneChoice = null }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") }
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Bubble(m: Msg, url: String, key: String, showSender: Boolean = false, onOpenChat: (String) -> Unit = {}, onLong: () -> Unit = {}, onTap: () -> Unit = {}, onForward: () -> Unit = {}, onDeleteMsg: () -> Unit = {}, chatTitle: String = "", gallery: List<Msg> = emptyList(), onForwardItem: (Msg) -> Unit = {}, onDeleteItem: (Msg) -> Unit = {}) {
    val out = m.dir == "out"
    // WhatsApp draws a small "tail" on the top corner on the sender's side
    val shape = RoundedCornerShape(
        topStart = if (out) 12.dp else 4.dp, topEnd = if (out) 4.dp else 12.dp,
        bottomEnd = 12.dp, bottomStart = 12.dp
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (out) Arrangement.End else Arrangement.Start) {
        Surface(
            color = if (out) outBubble() else inBubble(),
            shape = shape,
            shadowElevation = 1.dp,
            modifier = Modifier.widthIn(max = 340.dp).combinedClickable(onClick = { if (out) onTap() }, onLongClick = onLong)
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                if (showSender && !out) {
                    Text(
                        m.senderName.ifBlank { if (m.sender.isNotBlank()) "+" + m.sender else "Member" },
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                        color = senderColor(m.sender.ifBlank { m.senderName })
                    )
                }
                if (m.replyText.isNotEmpty() && !m.deleted) {
                    Surface(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.padding(bottom = 4.dp)
                    ) {
                        Row(Modifier.height(IntrinsicSize.Min)) {
                            Box(Modifier.width(4.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                            Text(
                                m.replyText, softWrap = true,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
                if (m.deleted) {
                    // anti-delete: kept locally, marked deleted
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (out) "You deleted this message" else "Sender deleted this message",
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall
                        )
                        if (!out) { Spacer(Modifier.width(6.dp)); KeptBadge() }
                    }
                }
                if (m.viewOnce) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(5.dp))
                        Text(if (m.starred) "Starred - view once" else "View once", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!out) { Spacer(Modifier.width(6.dp)); KeptBadge() }
                    }
                }
                if (m.deleted && m.body.isEmpty() && m.mediaKey.isEmpty()) {
                } else if (m.mediaType == "call") {
                    // incoming-call notice only (no call buttons: Baileys cannot call)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(30.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.PhoneMissed, contentDescription = null, modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.error)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(m.body.ifBlank { "Incoming call" }, style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                        Spacer(Modifier.width(10.dp))
                        MsgMeta(m, out)
                    }
                } else if (m.mediaType == "location" || m.mediaType == "contact" || m.mediaType == "poll") {
                    SpecialCard(m, onOpenChat, onLong, url, key)
                } else {
                    if (m.mediaKey.isNotEmpty() || m.mediaType in listOf("image", "video", "audio", "document", "sticker"))
                        MediaView(m, url, key, chatTitle, onForward, onDeleteMsg, onLong, gallery, onForwardItem, onDeleteItem)
                    if (m.body.isNotEmpty()) {
                        // Full text always: no maxLines, soft wrap, full bubble
                        // width. The old inline time row (text weight + meta)
                        // squeezed/clipped the text, visibly on tap.
                        LinkifiedText(m.body, onOpenChat, onLong)
                    }
                }
                val rx = listOf(m.reaction, m.myReaction).filter { it.isNotEmpty() }.distinct()
                if (rx.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 1.dp,
                        modifier = Modifier.padding(top = 5.dp)
                    ) { Text(rx.joinToString(" "), modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)) }
                }
                if (m.mediaType != "call")
                    Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) { MsgMeta(m, out) }
                if (out && m.status == "failed") {
                    Text(
                        "Not sent: " + m.error.ifEmpty { "unknown error" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaView(m: Msg, url: String, key: String, chatTitle: String = "", onForward: () -> Unit = {}, onDeleteMsg: () -> Unit = {}, onLong: () -> Unit = {}, gallery: List<Msg> = emptyList(), onForwardItem: (Msg) -> Unit = {}, onDeleteItem: (Msg) -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mediaKey by remember(m.id, m.mediaKey) { mutableStateOf(m.mediaKey) }
    var bmp by remember(mediaKey) { mutableStateOf(imageCache.get(mediaKey)) }
    var failed by remember(mediaKey) { mutableStateOf(false) }
    var busy by remember(mediaKey) { mutableStateOf(false) }
    var viewer by remember(mediaKey) { mutableStateOf(false) }
    var video by remember(mediaKey) { mutableStateOf(false) }
    var attempt by remember(m.id) { mutableIntStateOf(0) }

    suspend fun fetch(): ByteArray = withContext(Dispatchers.IO) { callBytes(url, key, "/api/media/" + mediaKey) }
    // Media file missing on the phone (download failed at arrival): ask
    // Baileys to re-download it from WhatsApp, then render it in place.
    fun redownload() {
        scope.launch {
            busy = true; failed = false
            val fresh = refetchMedia(url, key, m.id)
            if (fresh != null) {
                // Same key back is common: bump attempt so the load effect
                // re-runs instead of sticking on "Loading photo...".
                if (fresh == mediaKey) bmp = null
                mediaKey = fresh; attempt++
            } else failed = true
            busy = false
        }
    }
    fun open() {
        scope.launch {
            busy = true
            try {
                val bytes = fetch()
                openFileBytes(ctx, bytes, m.mediaName.ifEmpty { "file" }, m.mediaMime.ifEmpty { "*/*" })
            } catch (e: Exception) { failed = true }
            busy = false
        }
    }

    if (mediaKey.isEmpty()) {
        // No local file yet: honest tap-to-download card, never a blank bubble.
        val label = when (m.mediaType) { "video" -> "Video"; "audio" -> "Audio"; "image", "sticker" -> "Photo"; else -> "File" }
        Surface(
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f), shape = RoundedCornerShape(14.dp),
            modifier = Modifier.padding(vertical = 4.dp).combinedClickable(enabled = !busy, onClick = { redownload() }, onLongClick = onLong)
        ) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Download, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(21.dp))
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.widthIn(max = 210.dp)) {
                    Text(label, fontWeight = FontWeight.Medium)
                    Text(
                        if (failed) "$label expired or unavailable on WhatsApp" else if (busy) "Downloading..." else "Tap to download",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    } else if (m.mediaType == "image" || m.mediaType == "sticker") {
        LaunchedEffect(mediaKey, attempt, key) {
            if (key.isNotBlank() && bmp == null) {
                failed = false
                try {
                    val b = withContext(Dispatchers.IO) {
                        diskCacheGet(ctx, mediaKey, 900) ?: decodeScaled(fetch())?.also { diskCachePut(ctx, mediaKey, it) }
                    }
                    if (b != null) { imageCache.put(mediaKey, b); bmp = b } else failed = true
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = true }
            }
        }
        val b = bmp
        if (b != null) {
            Image(
                b.asImageBitmap(),
                contentDescription = "Photo" +
                    (if (m.dir == "out") " sent by you" else if (m.senderName.isNotBlank()) " from " + m.senderName else "") +
                    ", " + dayLabel(m.ts) + " " + timeFmt.format(Date(m.ts)) +
                    (if (m.body.isNotBlank()) ". Caption: " + m.body else ""),
                contentScale = ContentScale.Crop,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp).widthIn(max = 260.dp).heightIn(max = 320.dp)
                    .clip(RoundedCornerShape(12.dp)).combinedClickable(onClick = { viewer = true }, onLongClick = onLong)
            )
        } else {
            Text(
                if (failed) "Photo could not be loaded - tap to try again" else "Loading photo...",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp).combinedClickable(enabled = failed && !busy, onClick = { redownload() }, onLongClick = onLong)
            )
        }
    } else if (m.mediaType == "audio") {
        AudioPlayer(mediaKey, m.mediaMime, m.ptt, url, key, onLong)
    } else {
        val label = if (m.ptt) "Voice message" else when (m.mediaType) { "video" -> "Video"; "audio" -> "Audio"; else -> "File" }
        Surface(
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f), shape = RoundedCornerShape(14.dp),
            modifier = Modifier.padding(vertical = 4.dp).combinedClickable(enabled = !busy, onClick = { if (m.mediaType == "video") video = true else open() }, onLongClick = onLong)
        ) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        when (m.mediaType) { "video" -> Icons.Filled.Videocam; "audio" -> Icons.Filled.Mic; else -> Icons.Filled.Description },
                        contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(21.dp)
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.widthIn(max = 210.dp)) {
                    Text(m.mediaName.ifEmpty { label }, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (failed) "$label expired or unavailable" else if (busy) "Opening..." else if (m.mediaType == "video") "Video - tap to play" else "$label - tap to open",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
    // Swipe gallery: every photo/video of this chat, counter included
    // (Rajesh, 2026-12-22: many photos sent, viewer showed only one).
    if (viewer || video) {
        if (gallery.any { it.id == m.id }) {
            MediaGalleryDialog(gallery, m.id, url, key, title = chatTitle,
                onForward = { item -> viewer = false; video = false; onForwardItem(item) },
                onDelete = { item -> viewer = false; video = false; onDeleteItem(item) },
                onClose = { viewer = false; video = false })
        } else if (viewer) {
            ImageViewerDialog(mediaKey, url, key, title = chatTitle, subtitle = dayLabel(m.ts) + ", " + timeFmt.format(Date(m.ts)), caption = m.body, onForward = { viewer = false; onForward() }, onDelete = { viewer = false; onDeleteMsg() }, fallback = bmp, messageId = m.id) { viewer = false }
        } else {
            VideoPlayerDialog(mediaKey, m.mediaMime, url, key, messageId = m.id) { video = false }
        }
    }
}

@Composable
fun Composer(
    number: String, onNumber: (String) -> Unit, showNumber: Boolean,
    text: String, onText: (String) -> Unit,
    attachment: String, onAttach: () -> Unit, onClearAttach: () -> Unit,
    canSend: Boolean, onSend: () -> Unit,
    barLabel: String = "", onClearBar: () -> Unit = {},
    recording: Boolean = false, canRecord: Boolean = false, onMic: () -> Unit = {}, onCancelRecord: () -> Unit = {},
    onCamera: () -> Unit = {},
    viewOnce: Boolean = false, onToggleViewOnce: () -> Unit = {}
) {
    val ctx = LocalContext.current
    var showQuick by remember { mutableStateOf(false) }
    var showEmoji by remember { mutableStateOf(false) }
    var quickVersion by remember { mutableIntStateOf(0) }
    val quickReplies = remember(quickVersion) { loadQuickReplies(ctx) }
    if (showQuick) QuickRepliesDialog(
        onPick = { reply ->
            onText(if (text.isBlank()) reply else text.trimEnd() + " " + reply)
            showQuick = false; quickVersion++
        },
        onClose = { showQuick = false; quickVersion++ }
    )
    Surface(color = chatBg()) {
        Column(
            Modifier.navigationBarsPadding().imePadding().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Quick-reply chips only when replies exist (v1.61: the empty
            // "Add quick reply" chip ate a whole row; bolt icon opens it).
            if (!showNumber && quickReplies.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    quickReplies.forEach { reply ->
                        Surface(color = inBubble(), shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.heightIn(min = 36.dp).a11yButton("Quick reply: $reply").clickable {
                                onText(if (text.isBlank()) reply else text.trimEnd() + " " + reply)
                            }) {
                            Box(Modifier.heightIn(min = 36.dp).padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center) {
                                Text(reply, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.widthIn(max = 180.dp))
                            }
                        }
                    }
                }
            }
            if (showNumber) OutlinedTextField(
                number, onNumber,
                singleLine = true,
                label = { Text("To") },
                placeholder = { Text("9876543210") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth()
            )
            if (barLabel.isNotEmpty()) {
                Surface(color = inBubble(), shape = RoundedCornerShape(12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(barLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = onClearBar) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
                    }
                }
            }
            if (recording) {
                Surface(color = inBubble(), shape = RoundedCornerShape(12.dp), shadowElevation = 2.dp) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                        Spacer(Modifier.width(10.dp))
                        Text("Recording... tap the red square to send", color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = onCancelRecord) {
                            Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            if (!showNumber && viewOnce) {
                Text("One view: ON - photo, video or voice only (WhatsApp has no one-view text)",
                    style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp))
            }
            if (attachment.isNotEmpty()) {
                AssistChip(
                    onClick = onClearAttach,
                    leadingIcon = { Icon(Icons.Filled.InsertDriveFile, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text("$attachment  (tap to remove)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = AssistChipDefaults.assistChipColors(containerColor = inBubble())
                )
            }
            if (showEmoji) {
                val emojis = listOf("😀","😂","🥰","😍","😊","🙏","👍","❤️","🔥","🎉","😢","😮","🤔","👏","💯","✅","🌹","☀️","🌙","⭐","🍵","🚗","📱","💰","😴","🤣","😎","🥺","😡","👌","🙌","💪")
                Surface(color = inBubble(), shape = RoundedCornerShape(16.dp), shadowElevation = 2.dp) {
                    Column(Modifier.padding(8.dp)) {
                        emojis.chunked(8).forEach { row ->
                            Row {
                                row.forEach { e ->
                                    Text(e, fontSize = 24.sp, modifier = Modifier
                                        .size(48.dp).a11yButton("Emoji $e")
                                        .clickable { onText(text + e) }
                                        .wrapContentSize(Alignment.Center))
                                }
                            }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    text, onText,
                    placeholder = { Text(if (attachment.isNotEmpty()) "Caption (optional)" else "Message") },
                    leadingIcon = {
                        Row {
                            IconButton(onClick = { showEmoji = !showEmoji }, modifier = Modifier.size(38.dp)) {
                                Icon(Icons.Filled.EmojiEmotions, contentDescription = "Emoji",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            // v1.58: View Once lives here (was Quick replies, which
                            // already has its chips row above - duplicate button).
                            IconButton(onClick = onToggleViewOnce, modifier = Modifier.size(38.dp).then(
                                if (viewOnce) Modifier.background(WaGreen, CircleShape) else Modifier),
                                ) {
                                Icon(Icons.Filled.Visibility,
                                    contentDescription = if (viewOnce) "One view on. Tap to turn off" else "One view off. Tap to turn on",
                                    tint = if (viewOnce) Color(0xFF002109) else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    trailingIcon = {
                        Row {
                            IconButton(onClick = { showQuick = true }, modifier = Modifier.size(38.dp)) {
                                Icon(Icons.Filled.Bolt, contentDescription = "Quick replies",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
                            }
                            IconButton(onClick = onAttach, modifier = Modifier.size(38.dp)) {
                                Icon(Icons.Filled.AttachFile, contentDescription = "Attach",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = onCamera, modifier = Modifier.size(38.dp)) {
                                Icon(Icons.Filled.PhotoCamera, contentDescription = "Camera",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    maxLines = 5,
                    shape = RoundedCornerShape(999.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = inBubble(), unfocusedContainerColor = inBubble(),
                        focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent
                    ),
                    modifier = Modifier.weight(1f).shadow(2.dp, RoundedCornerShape(999.dp))
                )
                if (canRecord || recording) {
                    Box(
                        Modifier.size(48.dp).shadow(3.dp, CircleShape).clip(CircleShape)
                            .background(if (recording) Color(0xFFD32F2F) else WaGreen)
                            .a11yButton(if (recording) "Stop and send voice message" else "Record voice message")
                            .clickable { onMic() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(if (recording) Icons.Filled.Stop else Icons.Filled.Mic, contentDescription = if (recording) "Stop and send voice message" else "Record voice message",
                            tint = if (recording) Color.White else Color(0xFF002109), modifier = Modifier.size(25.dp))
                    }
                } else
                Box(
                    Modifier.size(48.dp).shadow(3.dp, CircleShape).clip(CircleShape)
                        .background(if (canSend) WaGreen else Color(0xFF9DB2B9))
                        .a11yButton("Send message")
                        .clickable(enabled = canSend) { onSend() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message",
                        tint = if (canSend) Color(0xFF002109) else Color.White, modifier = Modifier.size(24.dp).offset(x = 1.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Avatar(number: String, avatarKey: String, url: String, key: String, size: androidx.compose.ui.unit.Dp = 44.dp, initials: String = number.takeLast(2),
    onClick: (() -> Unit)? = null, openFullOnTap: Boolean = false, onLongClick: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    // WhatsApp rule (Rajesh): avatar tap opens the profile page, never the
    // big picture directly. Only the profile page's own picture
    // (openFullOnTap) opens the full photo. No onClick = row handles tap.
    var bmp by remember(avatarKey) { mutableStateOf(if (avatarKey.isEmpty()) null else imageCache.get("av:" + avatarKey)) }
    LaunchedEffect(avatarKey, key) {
        if (avatarKey.isNotEmpty() && key.isNotBlank() && bmp == null) {
            try {
                val b = withContext(Dispatchers.IO) {
                    diskCacheGet(ctx, "av:" + avatarKey, 160)
                        ?: decodeScaled(callBytes(url, key, "/api/media/" + avatarKey), 160)?.also { diskCachePut(ctx, "av:" + avatarKey, it) }
                }
                if (b != null) { imageCache.put("av:" + avatarKey, b); bmp = b }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { /* keep initials */ }
        }
    }
    val b = bmp
    var showFull by remember(avatarKey) { mutableStateOf(false) }
    if (showFull && avatarKey.isNotEmpty()) {
        ImageViewerDialog(avatarKey, url, key, title = "Profile picture", fallback = bmp, onClose = { showFull = false })
    }
    if (b != null) {
        Image(
            b.asImageBitmap(),
            contentDescription = when {
                openFullOnTap && avatarKey.isNotEmpty() -> "Profile picture. Tap to view full picture"
                onClick != null -> "Profile picture of " + prettyNumber(number).ifEmpty { initials } + ". Tap to open profile"
                else -> "Profile picture of " + prettyNumber(number).ifEmpty { initials }
            },
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape)
                .then(if (openFullOnTap && avatarKey.isNotEmpty() || onClick != null)
                    Modifier.semantics { role = Role.Button } else Modifier)
                .then(if (openFullOnTap && avatarKey.isNotEmpty()) Modifier.clickable { showFull = true }
                      else if (onClick != null && onLongClick != null) Modifier.combinedClickable(onClick = { onClick() }, onLongClick = { onLongClick() })
                      else if (onClick != null) Modifier.clickable { onClick() } else Modifier)
        )
    } else {
        val (bg, fg) = avatarColors(number)
        Box(
            Modifier.size(size).clip(CircleShape).background(
                Brush.linearGradient(listOf(bg.copy(alpha = 0.82f), bg))
            ).then(if (openFullOnTap && avatarKey.isNotEmpty() || onClick != null)
                    Modifier.semantics { role = Role.Button; contentDescription =
                        if (openFullOnTap && avatarKey.isNotEmpty()) "Profile picture. Tap to view full picture"
                        else "Open profile of " + prettyNumber(number).ifEmpty { initials } } else Modifier)
              .then(if (openFullOnTap && avatarKey.isNotEmpty()) Modifier.clickable { showFull = true }
                  else if (onClick != null && onLongClick != null) Modifier.combinedClickable(onClick = { onClick() }, onLongClick = { onLongClick() })
                  else if (onClick != null) Modifier.clickable { onClick() } else Modifier),
            contentAlignment = Alignment.Center
        ) {
            if (isGroup(number)) {
                Icon(Icons.Filled.Groups, contentDescription = "Group", tint = fg, modifier = Modifier.size(size * 0.52f))
            } else {
                Text(initials, fontWeight = FontWeight.Bold, color = fg,
                    fontSize = if (size >= 50.dp) 19.sp else 15.sp)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConvRow(c: Conv, url: String, key: String, onLong: () -> Unit, onAvatar: () -> Unit = {}, onClick: () -> Unit) {
    val unread = c.unread > 0
    Row(
        Modifier.fillMaxWidth()
            .a11yButton("Chat with " + convTitle(c.number, c.name) +
                (if (c.unread > 0) ", ${c.unread} unread" else "") +
                ". " + c.body.ifBlank { c.mediaType }, merge = false)
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .padding(start = 14.dp, end = 14.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            Avatar(c.number, c.avatar, url, key, size = 48.dp,
                initials = if (c.name.isNotBlank()) initialsOf(c.name) else if (isGroup(c.number)) "G" else c.number.takeLast(2),
                onClick = onAvatar, onLongClick = onLong)
            if (c.presence == "available" || c.presence == "composing" || c.presence == "recording")
                Box(Modifier.align(Alignment.BottomEnd).size(12.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface).padding(2.dp)) { StatusDot("online", 10.dp) }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    convTitle(c.number, c.name), style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                )
                if (c.presence == "available" || c.presence == "composing" || c.presence == "recording") {
                    Spacer(Modifier.width(6.dp))
                    Text(if (c.presence == "composing") "typing…" else if (c.presence == "recording") "recording…" else "online",
                        color = WaGreen, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
                if (c.muted) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.VolumeOff, contentDescription = "Muted", modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (c.pinned) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.PushPin, contentDescription = "Pinned", modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (c.archived) {
                    Spacer(Modifier.width(6.dp))
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(6.dp)) {
                        Text("Archived", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            val preview = when (c.mediaType) {
                "location" -> "Location"; "contact" -> "Contact"; "poll" -> "Poll"
                else -> c.body.ifEmpty { when (c.mediaType) { "image" -> "Photo"; "video" -> "Video"; "audio" -> "Audio"; "" -> ""; else -> "File" } }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (c.dir == "out" && c.status in listOf("sent", "delivered", "read")) {
                    Ticks(c.status)
                    Spacer(Modifier.width(4.dp))
                }
                val mediaIcon = when (c.mediaType) {
                    "image", "sticker" -> Icons.Filled.Photo
                    "video" -> Icons.Filled.Videocam
                    "audio" -> Icons.Filled.Mic
                    "location" -> Icons.Filled.LocationOn
                    "contact" -> Icons.Filled.Person
                    "poll" -> Icons.Filled.Poll
                    "document" -> Icons.Filled.Description
                    "call" -> Icons.Filled.PhoneMissed
                    else -> null
                }
                if (mediaIcon != null) {
                    Icon(mediaIcon, contentDescription = null, modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    preview, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (unread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                chatListTime(c.ts), style = MaterialTheme.typography.labelSmall,
                fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                color = if (unread) unreadGreen() else MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (unread) {
                Spacer(Modifier.height(5.dp))
                Box(
                    Modifier.defaultMinSize(minWidth = 23.dp, minHeight = 23.dp).clip(CircleShape)
                        .background(WaGreen).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (c.unread > 99) "99+" else c.unread.toString(), color = Color(0xFF002109), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

fun qrBitmap(text: String, size: Int = 640): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(com.google.zxing.EncodeHintType.MARGIN to 1))
    val px = IntArray(size * size) { i -> if (m.get(i % size, i / size)) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
}

@Composable
fun BrandMark(size: Dp = 24.dp) {
    // MultiWA mark: two overlapping chat bubbles (many accounts, one chat
    // app) - EXACT launcher-icon geometry on the 108 grid, always on the
    // deep-teal tile (#063E36) like the launcher icon.
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        fun x(v: Float) = w * v / 108f
        fun y(v: Float) = h * v / 108f
        val mint = Color.White; val teal = Color(0xFF063E36); val green = Color(0xFF25D366)
        // Back bubble (white) x40-84 y26-60, corner 14
        drawRoundRect(mint, androidx.compose.ui.geometry.Offset(x(40f), y(26f)),
            androidx.compose.ui.geometry.Size(x(44f), y(34f)),
            androidx.compose.ui.geometry.CornerRadius(x(14f), y(14f)))
        drawCircle(teal, x(3.5f), androidx.compose.ui.geometry.Offset(x(58f), y(36f)))
        drawCircle(teal, x(3.5f), androidx.compose.ui.geometry.Offset(x(70f), y(36f)))
        // Front bubble tail + body (green) x24-68 y44-78, corner 14
        val tail = androidx.compose.ui.graphics.Path().apply {
            moveTo(x(32f), y(76f)); lineTo(x(28f), y(90f)); lineTo(x(44f), y(78f)); close()
        }
        drawPath(tail, green)
        drawRoundRect(green, androidx.compose.ui.geometry.Offset(x(24f), y(44f)),
            androidx.compose.ui.geometry.Size(x(44f), y(34f)),
            androidx.compose.ui.geometry.CornerRadius(x(14f), y(14f)))
        for (cx in listOf(35f, 46f, 57f))
            drawCircle(Color.White, x(4.2f), androidx.compose.ui.geometry.Offset(x(cx), y(61f)))
    }
}

@Composable
fun LogDialog(statusText: String, accountName: String = "", onAccount: () -> Unit = {}, onClose: () -> Unit) {
    LogScreen(statusText, accountName, onAccount, onClose)
}

@Composable
fun BackupDialog(url: String, key: String, accountName: String = "", accountNumber: String = "", accountAvatar: String = "",
    onPrivacy: () -> Unit = {}, onPin: () -> Unit = {}, onProfile: () -> Unit = {},
    onUpdate: () -> Unit = {}, onSwitch: () -> Unit = {}, onLog: () -> Unit = {},
    onClose: () -> Unit = {}) { // Settings screen (Stitch: profile, Privacy, PIN, Server backup, update, footer)
    val settingsCtx = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(true) }
    var hasKey by remember { mutableStateOf(false) }
    var keyText by remember { mutableStateOf("") }
    var workerUrl by remember { mutableStateOf("https://wa-messenger.openapps.workers.dev") }
    var editingCreds by remember { mutableStateOf(true) }
    var credsLoaded by remember { mutableStateOf(false) }
    var backupMessages by remember { mutableStateOf(true) }
    var backupPhotos by remember { mutableStateOf(true) }
    var backupVideos by remember { mutableStateOf(false) }
    var backupContacts by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("Loading...") }
    var busy by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }
    var accountRows by remember { mutableStateOf(listOf<String>()) }
    var serverState by remember { mutableStateOf("checking") }
    var cardLines by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    var busyKind by remember { mutableStateOf("") } // backup | restore
    var confirmRestore by remember { mutableStateOf(false) }
    var filePassword by remember { mutableStateOf("") }
    var restorePasswordFor by remember { mutableStateOf<android.net.Uri?>(null) }
    var restorePasswordText by remember { mutableStateOf("") }
    var driveRestoreText by remember { mutableStateOf<String?>(null) }
    var driveSetupNeeded by remember { mutableStateOf("") }
    var lastBackupLine by remember { mutableStateOf("") }
    fun fmtIst(ms: Long): String {
        if (ms <= 0) return "No backup yet"
        val f = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
        f.timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
        return f.format(Date(ms))
    }
    fun refresh() {
        scope.launch {
            try {
                serverState = "checking"
                val j = withContext(Dispatchers.IO) { JSONObject(call(url, key, "GET", "/api/backup/settings")) }
                enabled = j.optBoolean("enabled", true); hasKey = j.optBoolean("has_key")
                workerUrl = j.optString("url", workerUrl).ifBlank { workerUrl }
                backupMessages = j.optBoolean("backup_messages", true)
                backupPhotos = j.optBoolean("backup_photos", true)
                backupVideos = j.optBoolean("backup_videos", false)
                backupContacts = j.optBoolean("backup_contacts", true)
                if (!credsLoaded) { editingCreds = !hasKey; credsLoaded = true }
                // Real server check (connected / wrong key / not connected + counts)
                val chk = try {
                    withContext(Dispatchers.IO) { JSONObject(call(url, key, "POST", "/api/backup/check", JSONObject())) }
                        .optJSONObject("server")
                } catch (e: Exception) { null }
                val state = chk?.optString("state", "not_connected") ?: "not_connected"
                serverState = state
                val serverSessions = chk?.optJSONArray("sessions")
                val sessByName = mutableMapOf<String, Long>()
                if (serverSessions != null) for (i in 0 until serverSessions.length()) {
                    val s = serverSessions.getJSONObject(i)
                    sessByName[s.optString("account_name")] = s.optLong("updated_at", 0)
                }
                val rows = j.optJSONArray("accounts")
                accountRows = if (rows == null) emptyList() else List(rows.length()) { i ->
                    val r = rows.getJSONObject(i)
                    val nm = r.optString("name", "Account")
                    val at = sessByName[nm] ?: r.optLong("last_session_backup", 0)
                    nm + " — " + when {
                        !enabled -> "Backup off"
                        at > 0 -> "Backed up · " + fmtIst(at)
                        r.optBoolean("server_setup") -> "Backed up"
                        else -> "Not backed up yet"
                    }
                }
                val lastAt = maxOf(j.optLong("last_ok", 0), chk?.optLong("last_message_at", 0) ?: 0,
                    sessByName.values.maxOrNull() ?: 0)
                val sessCount = serverSessions?.length() ?: 0
                cardLines = listOf(
                    "Server" to when (state) {
                        "connected" -> "Connected"
                        "wrong_key" -> "Wrong key"
                        "no_key" -> "No key saved"
                        else -> "Not connected"
                    },
                    "Last backup" to fmtIst(lastAt),
                    "Accounts backed up" to if (state == "connected") "$sessCount" else "—",
                    "Messages backed up" to if (state == "connected") "${chk?.optInt("messages", 0) ?: 0}" else "—",
                    "Media backed up" to if (state == "connected") "${chk?.optInt("media", 0) ?: 0}" else "—",
                    "Pending upload" to "${j.optInt("pending_media", 0)} media",
                    "Restore available" to when {
                        state != "connected" -> "—"
                        sessCount > 0 -> "Yes ($sessCount account${if (sessCount == 1) "" else "s"})"
                        else -> "No backup on server"
                    }
                )
                lastBackupLine = if (lastAt > 0) "Last backup: " + fmtIst(lastAt) + " · Account" +
                    (if (backupMessages) " + messages" else "") + (if (backupPhotos) " + photos" else "") +
                    (if (backupVideos) " + videos" else "") + (if (backupContacts) " + contacts" else "") else ""
                val err = j.optString("last_error", "")
                val note = j.optString("restore_note", "")
                status = when {
                    note.isNotEmpty() -> note
                    err.isNotEmpty() -> "Last try failed: $err (it retries by itself)"
                    !enabled -> "Off - messages stay only on this phone"
                    else -> ""
                }
            } catch (e: Exception) { status = e.message ?: "Could not load backup settings"; serverState = "not_connected" }
        }
    }
    // Persist Worker address + backup options (+ API key when typed).
    // Backup now / Restore call this first too: before v1.41 they only
    // saved when a new key was typed, so changing just the Worker address
    // and tapping Backup now silently kept using the old address.
    suspend fun pushSettings(enabledValue: Boolean) {
        if (workerUrl.trim().isNotEmpty() && !workerUrl.trim().startsWith("https://"))
            throw Exception("Worker address must start with https://")
        withContext(Dispatchers.IO) {
            call(url, key, "POST", "/api/backup/settings", JSONObject()
                .put("enabled", enabledValue).put("url", workerUrl.trim())
                .put("backup_messages", backupMessages).put("backup_photos", backupPhotos)
                .put("backup_videos", backupVideos).put("backup_contacts", backupContacts)
                .apply { if (keyText.isNotBlank()) put("key", keyText.trim()) })
        }
        if (keyText.isNotBlank()) hasKey = true
        keyText = ""
    }
    fun saveOptions() {
        scope.launch { try { withContext(Dispatchers.IO) {
            call(url, key, "POST", "/api/backup/settings", JSONObject()
                .put("enabled", enabled).put("backup_messages", backupMessages)
                .put("backup_photos", backupPhotos).put("backup_videos", backupVideos).put("backup_contacts", backupContacts))
        } } catch (e: Exception) { status = e.message ?: "Save failed" } }
    }
    LaunchedEffect(Unit) { refresh() }
    // Local backup file: owner picks where it saves / which file restores.
    val saveFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = true; busyKind = "backup"
            try {
                val bytes = withContext(Dispatchers.IO) {
                    call(url, key, "POST", "/api/backup/export",
                        JSONObject().apply { if (filePassword.isNotBlank()) put("password", filePassword) })
                        .toByteArray(Charsets.UTF_8)
                }
                withContext(Dispatchers.IO) {
                    settingsCtx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw Exception("Could not open that file")
                }
                status = if (filePassword.isNotBlank())
                    "Encrypted backup file saved. Remember the password - without it the file cannot be restored."
                else "Backup file saved. Keep it safe - it has your contacts and messages."
            } catch (e: Exception) { status = e.message ?: "Could not save backup file" }
            busy = false; busyKind = ""
        }
    }
    val restoreFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true; busyKind = "restore"
            try {
                val text = withContext(Dispatchers.IO) {
                    settingsCtx.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                        ?: throw Exception("Could not open that file")
                }
                val parsed = JSONObject(text)
                if (parsed.optString("kind") == "multiwa-local-backup-encrypted") {
                    restorePasswordFor = uri; restorePasswordText = ""
                    status = "This backup file is encrypted. Enter its password."
                } else {
                    val j = withContext(Dispatchers.IO) {
                        JSONObject(call(url, key, "POST", "/api/backup/import", parsed))
                    }
                    status = "Restore from file done: ${j.optInt("contacts")} contacts, ${j.optInt("messages")} messages"
                    refresh()
                }
            } catch (e: Exception) { status = e.message ?: "Restore from file failed" }
            busy = false; busyKind = ""
        }
    }

    // Google Drive appDataFolder backup (real Drive, not the file picker).
    var drivePendingAction by remember { mutableStateOf("") } // backup | restore
    fun driveDo(token: String, action: String) {
        scope.launch {
            busy = true; busyKind = action
            try {
                if (action == "backup") {
                    val bytes = withContext(Dispatchers.IO) {
                        call(url, key, "POST", "/api/backup/export",
                            JSONObject().apply { if (filePassword.isNotBlank()) put("password", filePassword) })
                            .toByteArray(Charsets.UTF_8)
                    }
                    val msg = withContext(Dispatchers.IO) { DriveBackup.upload(token, bytes) }
                    driveSetupNeeded = ""
                    status = msg + if (filePassword.isNotBlank())
                        " Encrypted with your backup password - remember it."
                    else " Warning: no password set above, so this Drive backup is not encrypted."
                } else {
                    val text = withContext(Dispatchers.IO) { DriveBackup.download(token) }
                    val parsed = JSONObject(text)
                    driveSetupNeeded = ""
                    if (parsed.optString("kind") == "multiwa-local-backup-encrypted") {
                        driveRestoreText = text; restorePasswordText = ""
                        status = "This Drive backup is encrypted. Enter its password."
                    } else {
                        val j = withContext(Dispatchers.IO) {
                            JSONObject(call(url, key, "POST", "/api/backup/import", parsed))
                        }
                        status = "Restore from Google Drive done: ${j.optInt("contacts")} contacts, ${j.optInt("messages")} messages"
                        refresh()
                    }
                }
            } catch (e: Exception) { status = e.message ?: "Google Drive backup failed" }
            busy = false; busyKind = ""
        }
    }
    val driveConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val token = DriveBackup.tokenFromConsent(settingsCtx, res.data)
        if (token.isNullOrBlank()) {
            status = "Google Drive permission was not given. Tap the Drive button again and allow access."
            busy = false; busyKind = ""
        } else driveDo(token, drivePendingAction.ifBlank { "backup" })
    }
    fun driveStart(action: String) {
        drivePendingAction = action
        scope.launch {
            busy = true; busyKind = action
            try {
                when (val auth = withContext(Dispatchers.IO) { DriveBackup.authorize(settingsCtx) }) {
                    is DriveBackup.Auth.Token -> driveDo(auth.accessToken, action)
                    is DriveBackup.Auth.NeedsConsent -> {
                        status = "Choose your Google account and allow Drive backup access."
                        try {
                            driveConsentLauncher.launch(
                                androidx.activity.result.IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build())
                        } catch (e: Exception) {
                            status = "Google account chooser could not open: ${e.message}"
                            busy = false; busyKind = ""
                        }
                    }
                    is DriveBackup.Auth.SetupNeeded -> {
                        driveSetupNeeded = auth.detail; status = auth.detail
                        busy = false; busyKind = ""
                    }
                    is DriveBackup.Auth.Failed -> {
                        status = auth.detail; busy = false; busyKind = ""
                    }
                }
            } catch (e: Exception) {
                status = e.message ?: "Google Drive failed"; busy = false; busyKind = ""
            }
        }
    }
    var settingsMenu by remember { mutableStateOf(false) }
    // imePadding: keyboard must not cover the Worker/key fields or buttons.
    Column(Modifier.fillMaxSize().imePadding()) {
        DesignHeader("Settings", accountName = accountName, onAccount = onSwitch) {
            Box {
                IconButton(onClick = { settingsMenu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = topBarText())
                }
                DropdownMenu(expanded = settingsMenu, onDismissRequest = { settingsMenu = false }) {
                    DropdownMenuItem(text = { Text("Accounts") }, onClick = { settingsMenu = false; onSwitch() },
                        leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) })
                    DropdownMenuItem(text = { Text("Log") }, onClick = { settingsMenu = false; onLog() },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) })
                    DropdownMenuItem(text = { Text("Check for update (v" + currentVersion(settingsCtx).second + ")") },
                        onClick = { settingsMenu = false; onUpdate() },
                        leadingIcon = { Icon(Icons.Filled.SystemUpdate, contentDescription = null) })
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (accountName.isNotBlank()) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().a11yButton("My profile: $accountName", merge = false).clickable { onProfile() }
                        .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(accountNumber.ifBlank { accountName }, accountAvatar, url, key, size = 48.dp,
                            initials = initialsOf(accountName))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(accountName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(maskNumber(accountNumber).ifEmpty { "My profile" },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(onClick = { onSwitch() }, shape = RoundedCornerShape(999.dp)) {
                            Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp)); Text("Switch", maxLines = 1, softWrap = false)
                        }
                    }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    listOf(
                        Triple(Icons.Filled.Lock, "Privacy", onPrivacy),
                        Triple(Icons.Filled.Pin, "PIN lock", onPin)
                    ).forEach { (icon, label, act) ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                            .a11yButton(label).clickable { act() }
                            .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(14.dp))
                            Text(label, Modifier.weight(1f))
                            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                } else {
                    // No account yet: still show Profile / Privacy / PIN so
                    // the owner can find them, with an honest note instead
                    // of hiding the rows (PIN works without an account).
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().a11yButton("No account yet. Tap to add an account")
                            .clickable { onSwitch() }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp).clip(CircleShape).background(WaGreen), contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Person, contentDescription = null, tint = Color(0xFF002109))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("No account yet", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                Text("Tap to add an account and link it by QR or pairing code",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Filled.ChevronRight, contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .a11yButton("Privacy. Add an account first").clickable { onSwitch() }
                        .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Privacy")
                            Text("Add an account first - privacy controls are per account",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .a11yButton("PIN lock").clickable { onPin() }
                        .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Pin, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(14.dp))
                        Text("PIN lock", Modifier.weight(1f))
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                // Background running: Honor/MagicOS kills the :node service
                // unless battery is Unrestricted + auto-launch allowed. Show
                // the real status and take the owner straight to the pages.
                val bgPm = settingsCtx.getSystemService(android.os.PowerManager::class.java)
                val batteryOk = bgPm?.isIgnoringBatteryOptimizations(settingsCtx.packageName) == true
                val notifOk = androidx.core.app.NotificationManagerCompat
                    .from(settingsCtx).areNotificationsEnabled()
                Text("Background running", style = MaterialTheme.typography.headlineMedium)
                Text(
                    if (notifOk) "Notifications: ON (good)."
                    else "Notifications: OFF - new messages will arrive silently. Tap the button and allow notifications.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (notifOk) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                )
                if (!notifOk) Button(modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109)),
                    onClick = {
                        try {
                            settingsCtx.startActivity(android.content.Intent(
                                android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, settingsCtx.packageName))
                        } catch (ignored: Throwable) { }
                    }) { Icon(Icons.Filled.Notifications, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Allow notifications", maxLines = 1, softWrap = false) }
                Text(
                    if (batteryOk) "Battery: Unrestricted (good). If messages still stop in background, also allow Auto-launch below."
                    else "Battery: Restricted - messages will stop when the app is in background. Tap the button and choose Allow / Unrestricted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (batteryOk) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                )
                if (!batteryOk) Button(modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109)),
                    onClick = {
                        try {
                            settingsCtx.startActivity(android.content.Intent(
                                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                android.net.Uri.parse("package:" + settingsCtx.packageName)))
                        } catch (ignored: Throwable) { }
                    }) { Icon(Icons.Filled.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Allow background running (battery)", maxLines = 1, softWrap = false) }
                OutlinedButton(modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp),
                    onClick = {
                        // Honor/Huawei launch management; fall back to app settings
                        val intents = listOf(
                            android.content.Intent().setClassName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                            android.content.Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                            android.content.Intent().setClassName("com.hihonor.systemmanager", "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity"),
                            android.content.Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
                            android.content.Intent().setClassName("com.hihonor.systemmanager", "com.hihonor.systemmanager.mainscreen.MainScreenActivity"),
                            android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:" + settingsCtx.packageName))
                        )
                        for (i in intents) {
                            try { i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK); settingsCtx.startActivity(i); break }
                            catch (ignored: Throwable) { }
                        }
                    }) { Icon(Icons.Filled.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Auto-launch settings (Honor)", maxLines = 1, softWrap = false) }
                Text("Honor phone - do this once: 1) Tap Auto-launch settings above. 2) MultiWA -> Manage manually. 3) Auto-launch ON, Secondary launch ON, Run in background ON. 4) Battery button above -> Allow / Unrestricted. Note: if you Force Stop MultiWA, no app can restart itself - open MultiWA once after a force stop.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("Server backup", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Optional. When on, your account login, messages (including deleted and view-once) and photos/videos/files back up automatically to your own server, encrypted. After reinstall, enter the same key to restore without QR. When off, everything stays only on this phone.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (editingCreds) {
                    OutlinedTextField(
                        workerUrl, { workerUrl = it }, singleLine = true,
                        label = { Text("Worker address") },
                        placeholder = { Text("https://wa-messenger.openapps.workers.dev") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        keyText, { keyText = it }, singleLine = true,
                        label = { Text(if (hasKey) "API key (saved - type to change)" else "API key") },
                        placeholder = { Text("Paste your server API key") },
                        visualTransformation = if (showKey) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showKey) "Hide API key" else "Show API key")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Worker link & API key saved", Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false)
                        TextButton(onClick = { editingCreds = true }) {
                            Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp)); Text("Edit", maxLines = 1, softWrap = false)
                        }
                    }
                }
                if (editingCreds) {
                    // Save sits right under the fields (was at the very
                    // bottom of this long page, easy to miss).
                    Button(enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(999.dp), onClick = {
                        busy = true
                        scope.launch {
                            try {
                                pushSettings(enabled)
                                if (hasKey) editingCreds = false
                                status = if (enabled) "Saved. Accounts are setting up on the server automatically." else "Saved."
                                refresh()
                            } catch (e: Exception) { status = e.message ?: "Save failed" }
                            busy = false
                        }
                    }) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp)); Text("Save Worker + API key", maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Auto backup", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = enabled, onCheckedChange = { enabled = it; saveOptions() })
                }
                Text("Customize backup", fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = backupMessages, onCheckedChange = { backupMessages = it; saveOptions() })
                    Icon(Icons.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp)); Text("Messages")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = backupPhotos, onCheckedChange = { backupPhotos = it; saveOptions() })
                    Icon(Icons.Filled.Photo, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp)); Text("Photos")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = backupVideos, onCheckedChange = { backupVideos = it; saveOptions() })
                    Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp)); Text("Videos")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = backupContacts, onCheckedChange = { backupContacts = it; saveOptions() })
                    Icon(Icons.Filled.Contacts, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp)); Text("Contacts")
                }
                if (lastBackupLine.isNotEmpty()) Text(lastBackupLine,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (busyKind.isNotEmpty()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = WaGreen)
                    Text(if (busyKind == "restore") "Restoring…" else "Backing up…",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109)),
                    onClick = {
                    busy = true; busyKind = "backup"
                    scope.launch {
                        try {
                            pushSettings(enabled)
                            val j = withContext(Dispatchers.IO) { JSONObject(call(url, key, "POST", "/api/backup/sync", JSONObject())) }
                            status = if (j.optBoolean("ok"))
                                "Backup done: ${j.optInt("pushed")} saved, ${j.optInt("pulled")} restored" + if (j.optInt("sessions_restored") > 0) ", account login restored" else ""
                            else "Backup failed: " + j.optString("error", "unknown") + " (it retries by itself)"
                            refresh()
                        } catch (e: Exception) { status = e.message ?: "Backup failed" }
                        busy = false; busyKind = ""
                    }
                }) {
                    Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text("Backup now", maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp), onClick = { confirmRestore = true }) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text("Restore", maxLines = 1, softWrap = false)
                }
                Text("Local backup file", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    filePassword, { filePassword = it }, singleLine = true,
                    label = { Text("Backup file password (optional)") },
                    placeholder = { Text("Leave empty for a plain file") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("With a password, the saved file is encrypted. Old plain backup files still restore normally.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Save contacts and messages to a file on this phone, or restore from a file you saved before. No account link needed.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp),
                    onClick = { try { saveFileLauncher.launch("multiwa-backup.json") } catch (e: Exception) { status = "File picker could not open." } }) {
                    Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text("Save backup file", maxLines = 1, softWrap = false)
                }
                OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp),
                    onClick = { try { restoreFileLauncher.launch(arrayOf("application/json", "*/*")) } catch (e: Exception) { status = "File picker could not open." } }) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text("Restore from file", maxLines = 1, softWrap = false)
                }
                Text("Google Drive backup", fontWeight = FontWeight.SemiBold)
                Text("Back up to your own Google Drive (hidden app folder, like WhatsApp). First time, Google asks you to choose your account and allow access. Set a backup password above so the Drive file is encrypted.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (driveSetupNeeded.isNotEmpty()) {
                    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Google Drive setup needed (one time)", fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(driveSetupNeeded, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer)
                            val sha1 = remember { DriveBackup.signingSha1(settingsCtx) }
                            Text("Package: com.multiwa.messenger", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer)
                            if (sha1.isNotEmpty()) {
                                Text("SHA-1: $sha1", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer)
                                OutlinedButton(onClick = {
                                    val cm = settingsCtx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                        as android.content.ClipboardManager
                                    cm.setPrimaryClip(android.content.ClipData.newPlainText("SHA-1", sha1))
                                    status = "SHA-1 copied."
                                }) { Text("Copy SHA-1") }
                            }
                            Text("Until setup is done, use Save backup file above and choose Google Drive in the file picker.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp),
                    onClick = { driveStart("backup") }) {
                    Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text("Back up to Google Drive", maxLines = 1, softWrap = false)
                }
                OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp),
                    onClick = { driveStart("restore") }) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text("Restore from Google Drive", maxLines = 1, softWrap = false)
                }
                Text("Fallback: save/restore the backup file through the file picker (choose Google Drive there).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(999.dp),
                    onClick = { try { saveFileLauncher.launch("multiwa-backup.json") } catch (e: Exception) { status = "File picker could not open." } }) {
                    Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text("Save file via picker (Drive)", maxLines = 1, softWrap = false)
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Backup, contentDescription = null, modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text("Backup status", Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                                maxLines = 1, softWrap = false)
                            Icon(
                                if (serverState == "connected") Icons.Filled.Check else Icons.Filled.Warning,
                                contentDescription = null, modifier = Modifier.size(18.dp),
                                tint = if (serverState == "connected") MaterialTheme.colorScheme.primary
                                       else MaterialTheme.colorScheme.error
                            )
                            IconButton(onClick = { refresh() }) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Check backup status",
                                    modifier = Modifier.size(18.dp))
                            }
                        }
                        val rowIcons = listOf(Icons.Filled.CloudUpload, Icons.Filled.Timer, Icons.Filled.Person,
                            Icons.Filled.Chat, Icons.Filled.Photo, Icons.Filled.CloudUpload, Icons.Filled.Refresh)
                        cardLines.forEachIndexed { i, (label, value) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(rowIcons.getOrElse(i) { Icons.Filled.Backup }, contentDescription = null,
                                    modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                                Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        accountRows.forEach { row ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Person, contentDescription = null, modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(row, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Text(
                    "Keep this key safe: losing it means QR login again after reinstall. Never send it to anyone in chat.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .a11yButton("Check for update").clickable { onUpdate() }
                    .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.SystemUpdate, contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    Text("Check for update (v" + currentVersion(settingsCtx).second + ")", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge)
                    Icon(Icons.Filled.ChevronRight, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("Runs on this phone — no computer needed. Needs a 64-bit (arm64) Android phone; very old 32-bit phones cannot install MultiWA.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("MultiWA · by rajeshshop.in",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (restorePasswordFor != null || driveRestoreText != null) {
        val uri = restorePasswordFor
        AlertDialog(
            onDismissRequest = { restorePasswordFor = null; driveRestoreText = null },
            icon = { Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Backup file password") },
            text = {
                OutlinedTextField(restorePasswordText, { restorePasswordText = it }, singleLine = true,
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(enabled = restorePasswordText.isNotEmpty() && !busy, onClick = {
                    val pw = restorePasswordText
                    val driveText = driveRestoreText
                    restorePasswordFor = null; driveRestoreText = null; busy = true; busyKind = "restore"
                    scope.launch {
                        try {
                            val text = driveText ?: withContext(Dispatchers.IO) {
                                settingsCtx.contentResolver.openInputStream(uri!!)?.bufferedReader()?.readText()
                                    ?: throw Exception("Could not open that file")
                            }
                            val payload = JSONObject(text).put("password", pw)
                            val j = withContext(Dispatchers.IO) {
                                JSONObject(call(url, key, "POST", "/api/backup/import", payload))
                            }
                            status = "Restore from file done: ${j.optInt("contacts")} contacts, ${j.optInt("messages")} messages"
                            refresh()
                        } catch (e: Exception) { status = e.message ?: "Restore from file failed" }
                        busy = false; busyKind = ""
                    }
                }) { Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { restorePasswordFor = null; driveRestoreText = null }) {
                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text("Cancel") } }
        )
    }
    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            icon = { Icon(Icons.Filled.Refresh, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Restore backup?") },
            text = { Text("Restore backup? This will bring back your account, messages and media. You will not need to scan QR again.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = false; busy = true; busyKind = "restore"
                    scope.launch {
                        try {
                            pushSettings(enabledValue = true)
                            enabled = true
                            val j = withContext(Dispatchers.IO) { JSONObject(call(url, key, "POST", "/api/backup/sync", JSONObject())) }
                            status = if (j.optBoolean("ok")) "Restore complete: ${j.optInt("pulled")} restored" +
                                if (j.optInt("sessions_restored") > 0) ", account login restored" else ""
                            else "Restore failed: " + j.optString("error", "unknown")
                            refresh()
                        } catch (e: Exception) { status = e.message ?: "Restore failed" }
                        busy = false; busyKind = ""
                    }
                }) { Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
        )
    }
}

@Composable
fun LinkSection(a: Acc, onPairing: suspend (Int, String) -> String) {
    var mode by remember(a.id) { mutableIntStateOf(0) } // 0 = QR, 1 = pairing code
    var phone by remember(a.id) { mutableStateOf("") }
    var code by remember(a.id) { mutableStateOf("") }
    var busy by remember(a.id) { mutableStateOf(false) }
    var err by remember(a.id) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("QR code", "Pairing code").forEachIndexed { i, label ->
                val sel = mode == i
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(999.dp))
                        .background(if (sel) MaterialTheme.colorScheme.primary else Color.Transparent)
                        .a11yButton(label + if (sel) ", selected" else "")
                        .clickable { mode = i }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold,
                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (mode == 0) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                // Link state chips (design: Waiting for scan / Scanning / Connected)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val states = listOf("Waiting for scan", "Scanning", "Connected")
                    val active = when (a.state) { "online" -> 2; "qr" -> 0; else -> 1 }
                    states.forEachIndexed { i, label ->
                        Surface(
                            color = if (i == active) WaGreen else MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(label, maxLines = 1, softWrap = false,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (i == active) Color(0xFF002109) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (a.state == "online") {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(56.dp), tint = WaGreen)
                    Spacer(Modifier.height(10.dp))
                    Text("Connected", style = MaterialTheme.typography.headlineMedium)
                } else if (a.state == "qr" && a.qr.isNotEmpty()) {
                    val bmp = remember(a.qr) { try { qrBitmap(a.qr) } catch (e: Exception) { null } }
                    Surface(
                        color = Color.White, shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 3.dp
                    ) {
                        if (bmp != null) Image(
                            bmp.asImageBitmap(), contentDescription = "QR code to link ${a.name}",
                            modifier = Modifier.size(248.dp).padding(14.dp)
                        ) else Text("QR could not be drawn. Use Pairing code below.",
                            color = Color.Black, modifier = Modifier.padding(24.dp))
                    }
                } else {
                    CircularProgressIndicator(Modifier.size(28.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(if (a.linked) "Reconnecting… your link is saved, no QR needed." else "Connecting to WhatsApp… QR coming. Or use Pairing code.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(16.dp))
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(
                        "1. Open WhatsApp on the phone you want to link",
                        "2. Tap Menu or Settings and select Linked Devices",
                        "3. Tap Link a Device and point it at this QR code"
                    ).forEach { step ->
                        Text(step, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else {
            Text("Phone number", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                phone, { phone = it.filter { ch -> ch.isDigit() }.take(10) },
                singleLine = true,
                placeholder = { Text("98765 43210") },
                prefix = { Text("+91  ", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold) },
                supportingText = { Text("Enter 10-digit mobile number (+91 added automatically)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )
            if (code.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Your pairing code", style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (code.length == 8) code.take(4) + "-" + code.drop(4) else code,
                            fontSize = 32.sp, fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        TextButton(onClick = { try { clipboard.setText(AnnotatedString(code)) } catch (e: Exception) { } }) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp)); Text("Copy code", maxLines = 1, softWrap = false)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "On the phone with WhatsApp:\n1. Settings > Linked devices > Link a device\n2. Tap \"Link with phone number instead\"\n3. Type this code. It expires in a few minutes - tap Get pairing code again if it fails.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (err.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(16.dp))
            Button(
                enabled = !busy && phone.length == 10,
                modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109)),
                onClick = {
                    busy = true; err = ""; code = ""
                    scope.launch {
                        try { code = onPairing(a.id, phone) }
                        catch (e: Exception) { err = e.message ?: "Could not get a code. Try again." }
                        busy = false
                    }
                }
            ) {
                Icon(Icons.Filled.Dialpad, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (busy) "Getting code..." else "Get pairing code",
                    maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun AccountManager(
    accounts: List<Acc>, selected: Int,
    onSelect: (Int) -> Unit, onAdd: suspend (String) -> Int, onRename: (Int, String) -> Unit,
    onToggle: (Int, String, Boolean) -> Unit,
    onCommand: (Int, String) -> Unit, onDelete: (Int) -> Unit, onProfile: (Int) -> Unit, onClose: () -> Unit,
    onPairing: suspend (Int, String) -> String, onRestore: () -> Unit = {},
    url: String = "", key: String = ""
) {
    var adding by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var addedName by remember { mutableStateOf("") }
    // The NEW account is tracked by id, never by name: a same-named old
    // account used to be shown (its QR/state) as if it were the new one,
    // and a failed create spun "Creating account…" forever.
    var addedId by remember { mutableStateOf<Int?>(null) }
    var addError by remember { mutableStateOf("") }
    val addScope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf<Acc?>(null) }
    var renameText by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<Acc?>(null) }
    var confirmLogout by remember { mutableStateOf<Acc?>(null) }
    var menuFor by remember { mutableStateOf<Int?>(null) }
    var linkFor by remember { mutableStateOf<Int?>(null) }
    var showLog by remember { mutableStateOf(false) }
    var showUpdate by remember { mutableStateOf(false) }
    val cur = accounts.find { it.id == selected }
    val ctx = LocalContext.current

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        if (adding) {
            // ---- Add account screen (design) ----
            Column(Modifier.fillMaxSize().imePadding()) {
                DesignHeader("Add account", accountName = cur?.name ?: "", onAccount = { adding = false },
                    onBack = { adding = false; newName = ""; addedName = ""; addedId = null; addError = "" })
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    val nameFocus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { if (addedName.isEmpty()) try { nameFocus.requestFocus() } catch (e: Exception) { } }
                    Text("Account name", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        newName, { newName = it }, singleLine = true,
                        placeholder = { Text("Rajesh Shop") },
                        supportingText = { Text("Shown in the account switcher across all screens") },
                        shape = RoundedCornerShape(12.dp),
                        enabled = addedName.isEmpty(),
                        modifier = Modifier.fillMaxWidth().focusRequester(nameFocus)
                    )
                    if (addedName.isEmpty()) {
                        val dup = accounts.firstOrNull {
                            it.name.equals(newName.trim(), ignoreCase = true) && newName.isNotBlank()
                        }
                        if (dup != null) {
                            Spacer(Modifier.height(8.dp))
                            Text("An account named \"${dup.name}\" already exists. This creates a separate new account with the same name.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error)
                        }
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = {
                                val nm = newName.trim().ifEmpty { "MultiWA " + (accounts.size + 1) }
                                addedName = nm; addedId = null; addError = ""
                                addScope.launch {
                                    try { addedId = onAdd(nm) }
                                    catch (e: CancellationException) { throw e }
                                    catch (e: Exception) {
                                        addError = e.message ?: "Could not add the account"
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109))
                        ) {
                            Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Add account", maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        val acc = accounts.find { it.id == addedId }
                        // Never spin forever: if the new account does not
                        // appear in 30s, say so and offer a way out.
                        LaunchedEffect(addedName, addedId, addError) {
                            if (addedId == null && addError.isEmpty()) {
                                delay(30000)
                                if (addedId == null && addError.isEmpty())
                                    addError = "The account did not appear. Check the account list first - it may already be created - then try again."
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (acc == null && addError.isNotEmpty()) {
                            Text("Could not add the account: $addError",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { addedName = ""; addedId = null; addError = "" },
                                modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109))) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp)); Text("Try again", maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = { adding = false; addedName = ""; addedId = null; addError = "" },
                                modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(999.dp)) {
                                Icon(Icons.Filled.Person, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp)); Text("See accounts", maxLines = 1, softWrap = false)
                            }
                        } else if (acc == null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                                Spacer(Modifier.width(12.dp))
                                Text("Creating account…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            Text("New account: ${acc.name} - link it below. This is separate from any older account with the same name.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            LinkSection(acc, onPairing)
                            if (acc.state == "online") {
                                Button(onClick = { adding = false; newName = ""; addedName = ""; addedId = null; addError = ""; onClose() },
                                    modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109))) {
                                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Done", maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // ---- Accounts home (design) ----
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    // v1.63 (Rajesh): no top header/name/profile icon on
                    // this page - title + Add + account cards only.
                    Spacer(Modifier.statusBarsPadding().height(14.dp))
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Linked accounts", style = MaterialTheme.typography.titleMedium, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                            Text("Tap an account to switch chats, status, and contacts",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = { adding = true; newName = ""; addedName = ""; addedId = null; addError = "" },
                            modifier = Modifier.height(38.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109))) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp)); Text("Add", maxLines = 1, softWrap = false)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (accounts.isNotEmpty()) {
                        val onlineCount = accounts.count { it.state == "online" }
                        val unreadTotal = accounts.sumOf { it.unread }
                        Surface(color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("${accounts.size}", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                    Text("Accounts", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("$onlineCount", fontWeight = FontWeight.Bold, fontSize = 17.sp,
                                        color = stateColor("online"))
                                    Text("Online", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("$unreadTotal", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                    Text("Unread", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)) {
                        if (accounts.isEmpty()) {
                            item {
                                Column {
                                    EmptyState(Icons.Filled.Forum, "No accounts linked yet",
                                        "Tap Add to link your first WhatsApp account, or restore a backup first.",
                                        modifier = Modifier.fillMaxWidth())
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth().height(50.dp),
                                        shape = RoundedCornerShape(999.dp)) {
                                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Restore backup", maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                        items(accounts, key = { it.id }) { a ->
                            Box(Modifier.animateItem()) {
                            val isActive = a.id == selected
                            Surface(
                                color = if (isActive) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(if (isActive) 1.5.dp else 1.dp,
                                    if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Row(Modifier.fillMaxWidth().clickable { onSelect(a.id) },
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Box {
                                            Avatar(a.number.ifBlank { a.name }, a.avatar, url, key, size = 44.dp,
                                                initials = initialsOf(a.name))
                                            Box(Modifier.align(Alignment.BottomEnd).size(14.dp).clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.surface).padding(2.dp)) {
                                                StatusDot(a.state, 8.dp)
                                            }
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(a.name, style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                                Spacer(Modifier.width(8.dp))
                                                Text(when (a.state) { "online" -> "Online"; "connecting" -> "Connecting"; "waiting" -> "Waiting to reconnect"; "qr" -> "Scan QR"; "paused" -> "Paused"; else -> "Offline" },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = stateColor(a.state), fontWeight = FontWeight.SemiBold)
                                                Spacer(Modifier.width(6.dp))
                                                if (isActive) {
                                                    Surface(color = MaterialTheme.colorScheme.primaryContainer,
                                                        shape = RoundedCornerShape(6.dp)) {
                                                        Text("Active", style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                                                    }
                                                }
                                            }
                                            Text(
                                                maskNumber(a.number).ifEmpty {
                                                    when (a.state) {
                                                        "online" -> "Online"
                                                        "qr" -> "Scan the QR code to link"
                                                        "connecting" -> "Connecting to WhatsApp…" +
                                                            if (a.error.isNotEmpty()) " (" + a.error + ")" else ""
                                                        else -> "Offline - starting…"
                                                    }
                                                },
                                                fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (a.unread > 0) { Spacer(Modifier.width(6.dp)); UnreadBadge(a.unread) }
                                        Box {
                                            IconButton(onClick = { menuFor = a.id }, modifier = Modifier.size(40.dp)) {
                                                Icon(Icons.Filled.MoreVert, contentDescription = "Account options",
                                                    modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            DropdownMenu(expanded = menuFor == a.id, onDismissRequest = { menuFor = null }) {
                                                DropdownMenuItem(text = { Text("Rename") }, onClick = { menuFor = null; renaming = a; renameText = a.name },
                                                    leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) })
                                                if (a.state != "online") DropdownMenuItem(
                                                    text = { Text(if (linkFor == a.id) "Hide link" else "Link account") },
                                                    onClick = { menuFor = null; linkFor = if (linkFor == a.id) null else a.id },
                                                    leadingIcon = { Icon(Icons.Filled.QrCode2, contentDescription = null) })
                                                DropdownMenuItem(text = { Text("Profile") }, onClick = { menuFor = null; onProfile(a.id) },
                                                    leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) })
                                                DropdownMenuItem(text = { Text("Restart") }, onClick = { menuFor = null; onCommand(a.id, "restart") },
                                                    leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) })
                                                DropdownMenuItem(text = { Text("Log") }, onClick = { menuFor = null; showLog = true },
                                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) })
                                                DropdownMenuItem(text = { Text("Log out and re-link") }, onClick = { menuFor = null; confirmLogout = a },
                                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null) })
                                                DropdownMenuItem(text = { Text("Delete account") }, onClick = { menuFor = null; confirmDelete = a },
                                                    leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) })
                                                DropdownMenuItem(text = { Text("Check for update (v" + currentVersion(ctx).second + ")") },
                                                    onClick = { menuFor = null; showUpdate = true },
                                                    leadingIcon = { Icon(Icons.Filled.SystemUpdate, contentDescription = null) })
                                            }
                                        }
                                    }
                                    if (linkFor == a.id && a.state != "online") LinkSection(a, onPairing)
                                    if (!a.linked && a.state != "online" && a.state != "connecting" && a.state != "waiting" && linkFor != a.id) {
                                        TextButton(onClick = { linkFor = a.id }) {
                                            Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp)); Text("Link this account")
                                        }
                                    }
                                }
                            }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showUpdate) UpdateDialog { showUpdate = false }
    if (showLog) LogDialog(
        statusText = if (accounts.isEmpty()) "No accounts" else accounts.joinToString("\n") { it.name + ": " + it.state + if (it.error.isNotEmpty()) " (" + it.error + ")" else "" },
        accountName = cur?.name ?: "", onAccount = { showLog = false },
        onClose = { showLog = false }
    )
    renaming?.let { a ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            icon = { Icon(Icons.Filled.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Rename account") },
            text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { if (renameText.isNotBlank()) onRename(a.id, renameText.trim()); renaming = null }) { Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
        )
    }
    confirmLogout?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmLogout = null },
            icon = { Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Log out ${a.name}?") },
            text = { Text("The account is unlinked from WhatsApp and a new QR code appears here to link it again.") },
            confirmButton = { TextButton(onClick = { onCommand(a.id, "logout"); confirmLogout = null }) { Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Log out") } },
            dismissButton = { TextButton(onClick = { confirmLogout = null }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
        )
    }
    confirmDelete?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            icon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete ${a.name}?") },
            text = { Text("The account and all its chats and files are removed from the app. This cannot be undone.") },
            confirmButton = { TextButton(onClick = { onDelete(a.id); confirmDelete = null }) { Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(6.dp)); Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
        )
    }
}

// Per-install random local secret, shared with the on-phone Node server
// through app-private storage (node-bridge/wa-data/local-secret.json).
// Whoever starts first creates it atomically; the old fixed key that was
// identical on every phone is gone. Never logged or shown.
fun localAppKey(ctx: Context): String {
    val dir = File(ctx.filesDir, "node-bridge/wa-data")
    try { dir.mkdirs() } catch (e: Exception) { }
    val file = File(dir, "local-secret.json")
    fun read(): String? = try {
        val j = JSONObject(file.readText())
        val app = j.optString("app"); val relay = j.optString("relay")
        if (app.matches(Regex("[0-9a-f]{64}")) && relay.matches(Regex("[0-9a-f]{64}"))) app else null
    } catch (e: Exception) { null }
    for (i in 0 until 60) {
        read()?.let { return it }
        // Corrupt/partial file (crash mid-write): it used to brick the app
        // forever (blank key, polling never ran). After a grace period for
        // the other process to finish writing, quarantine it and create a
        // fresh secret. The Node side cannot have started on a corrupt
        // file (it throws), so a fresh secret cannot split from a running
        // server in that case; the caller restarts the service after load.
        try {
            if (file.isFile() && i >= 20 &&
                System.currentTimeMillis() - file.lastModified() > 3000) {
                val bad = File(dir, "local-secret.json.corrupt-" + System.currentTimeMillis())
                if (file.renameTo(bad)) {
                    try { LogUtil.appendLog(ctx, "local secret was corrupt - quarantined and regenerated") }
                    catch (e: Exception) { }
                    continue
                }
            }
        } catch (e: Exception) { }
        try {
            if (file.createNewFile()) {
                val rnd = java.security.SecureRandom()
                fun hex(): String { val b = ByteArray(32); rnd.nextBytes(b)
                    return b.joinToString("") { "%02x".format(it) } }
                val app = hex()
                java.io.FileOutputStream(file).use { out ->
                    out.write(JSONObject().put("app", app).put("relay", hex()).toString()
                        .toByteArray(Charsets.UTF_8))
                    out.flush()
                    try { out.fd.sync() } catch (e: Exception) { }
                }
                return app
            }
        } catch (e: Exception) { }
        try { Thread.sleep(100) } catch (e: Exception) { }
    }
    return read() ?: ""
}

// ---------- screen ----------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessengerScreen() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE) }
    val url = "http://127.0.0.1:18765" // on-phone local server only
    // Loaded on IO: file IO + possible repair wait must not block the UI
    // thread in composition. Polling already waits for a non-blank key.
    var key by remember { mutableStateOf("") }
    var openNumber by rememberSaveable { mutableStateOf<String?>(null) }   // null = chat list, else thread with this number
    var newChat by remember { mutableStateOf(false) }
    var threadAvatar by remember { mutableStateOf("") }
    var presence by remember { mutableStateOf("unknown") }
    var lastSeen by remember { mutableStateOf(0L) }
    var threadName by remember { mutableStateOf("") }
    var tab by rememberSaveable { mutableStateOf(0) }                    // 0 = chats, 1 = status, 2 = settings
    var groups by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    var recMime by remember { mutableStateOf("audio/mp4") }
    var recName by remember { mutableStateOf("voice.m4a") }
    var chatToDelete by remember { mutableStateOf<String?>(null) }
    var chatOptionsFor by remember { mutableStateOf<Conv?>(null) }
    var showStarred by remember { mutableStateOf(false) }
    var showBlocked by remember { mutableStateOf(false) }
    var showCommunities by remember { mutableStateOf(false) }
    var showBroadcastLists by remember { mutableStateOf(false) }
    var threadHasMore by remember { mutableStateOf(false) }
    var threadTotal by remember { mutableIntStateOf(0) }
    var loadingOlder by remember { mutableStateOf(false) }
    var highlightId by remember { mutableIntStateOf(0) }
    var recAccount by remember { mutableIntStateOf(0) }
    var recNumber by remember { mutableStateOf("") }
    val threadListState = rememberLazyListState()
    var msgToDelete by remember { mutableStateOf<Msg?>(null) }
    var msgToRevoke by remember { mutableStateOf<Msg?>(null) }
    var showAccounts by remember { mutableStateOf(false) }
    var showFirstRestore by remember { mutableStateOf(false) }
    var showPin by remember { mutableStateOf(false) }
    var showMsgSearch by remember { mutableStateOf(false) }
    var showContacts by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var contactInfoTarget by remember { mutableStateOf<Triple<String, String, String>?>(null) } // number, name, avatar
    var showGroups by remember { mutableStateOf(false) }
    var archivedOpen by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(PinLock.isSet(ctx)) }
    var showUpdate by remember { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var listMenu by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var attachMenu by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf("") }                    // location | contact | poll | newgroup
    var showGroupInfo by remember { mutableStateOf(false) }
    var profileFor by remember { mutableStateOf<Int?>(null) }
    var actionMsg by remember { mutableStateOf<Msg?>(null) }      // long-pressed message -> action menu
    var forwardMsg by remember { mutableStateOf<Msg?>(null) }
    var forwardNumber by remember { mutableStateOf("") }
    var promptKind by remember { mutableStateOf("") }
    var promptText by remember { mutableStateOf("") }
    var promptText2 by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<Msg?>(null) }
    var editing by remember { mutableStateOf<Msg?>(null) }
    var recording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recFile by remember { mutableStateOf<File?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var number by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var accounts by remember { mutableStateOf(listOf<Acc>()) }
    var sel by remember { mutableIntStateOf(prefs.getInt("sel", 0)) }
    var swipeDir by remember { mutableIntStateOf(1) }
    val slideX = remember { Animatable(0f) }
    LaunchedEffect(sel) {
        if (slideX.value != 0f) slideX.animateTo(0f, tween(220))
    }
    var blockedState by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(menuOpen, openNumber, sel) {
        if (menuOpen && openNumber != null && !isGroup(openNumber!!)) {
            blockedState = null
            try { val r = withContext(Dispatchers.IO) { runCommand(url, key, sel, "blocklist", JSONObject()) }
                val a = r.optJSONArray("numbers"); var found = false
                if (a != null) for (i in 0 until a.length()) if (a.optString(i) == openNumber) found = true
                blockedState = found
            } catch (_: Exception) { blockedState = false }
        }
    }
    var convs by remember { mutableStateOf(listOf<Conv>()) }
    var msgs by remember { mutableStateOf(listOf<Msg>()) }
    var error by remember { mutableStateOf("") }
    var serverReady by remember { mutableStateOf(false) }
    var startupElapsed by remember { mutableLongStateOf(0L) }
    var startupRetry by remember { mutableIntStateOf(0) }
    LaunchedEffect(serverReady, startupRetry) {
        if (serverReady) return@LaunchedEffect
        startupElapsed = 0
        while (!serverReady) { delay(1000); startupElapsed++ }
    }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(startupRetry) {
        if (key.isBlank()) {
            val loaded = withContext(Dispatchers.IO) { localAppKey(ctx) }
            if (loaded.isNotBlank()) {
                key = loaded
                // If the secret had to be regenerated, Node may have died
                // on the corrupt file: (re)start it so it reads the new one.
                try { AgentNodeService.start(ctx) } catch (e: Exception) { }
            } else error = "Local secret could not be repaired. Tap Retry."
        }
    }
    // Cache hygiene once per launch, off the UI thread.
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { pruneCaches(ctx) } }
    var attUri by remember { mutableStateOf<Uri?>(null) }
    var viewOnceSend by remember { mutableStateOf(false) }
    var attName by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val cur = accounts.find { it.id == sel }
    val inThread = openNumber != null || newChat

    // PIN lock: lock on open (initial state) and on resume after
    // 1 minute in the background. No PIN set = never locks.
    var appResumed by remember { mutableStateOf(false) }
    DisposableEffect(ctx) {
        var pausedAt = 0L
        val activity = ctx as? ComponentActivity
        appResumed = activity?.lifecycle?.currentState
            ?.isAtLeast(Lifecycle.State.RESUMED) ?: true
        if (locked) try {
            activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        } catch (e: Exception) { }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    pausedAt = System.currentTimeMillis()
                    appResumed = false
                    // Recents snapshot must not show chats when a PIN is set.
                    // Cleared again on resume while unlocked, so the owner
                    // can still screenshot faults in the foreground.
                    if (PinLock.isSet(ctx)) try {
                        activity?.window?.addFlags(
                            android.view.WindowManager.LayoutParams.FLAG_SECURE)
                    } catch (e: Exception) { }
                }
                Lifecycle.Event.ON_RESUME -> {
                    appResumed = true
                    if (PinLock.isSet(ctx) && pausedAt > 0 &&
                        System.currentTimeMillis() - pausedAt > PinLock.RESUME_LOCK_MS) locked = true
                    if (!locked) try {
                        activity?.window?.clearFlags(
                            android.view.WindowManager.LayoutParams.FLAG_SECURE)
                    } catch (e: Exception) { }
                }
                else -> {}
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }
    DisposableEffect(locked) {
        val activity = ctx as? ComponentActivity
        try {
            if (locked) activity?.window?.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SECURE)
            else if (appResumed) activity?.window?.clearFlags(
                android.view.WindowManager.LayoutParams.FLAG_SECURE)
        } catch (e: Exception) { }
        onDispose { }
    }

    LaunchedEffect(error) { if (error.isNotEmpty() && !error.contains("127.0.0.1")) snack.showSnackbar(error) }
    // Locking dismisses every open dialog/sheet (account manager, update,
    // delete confirms...) so nothing sits above the PIN screen.
    LaunchedEffect(locked) {
        if (locked) {
            showAccounts = false; showUpdate = false; showLog = false
            showPin = false; showMsgSearch = false; showContacts = false
            showPrivacy = false; showGroups = false; showGroupInfo = false
            showStarred = false; showBlocked = false; showCommunities = false; showBroadcastLists = false
            showFirstRestore = false; contactInfoTarget = null; profileFor = null
            chatToDelete = null; msgToDelete = null; msgToRevoke = null
            actionMsg = null; forwardMsg = null; promptKind = ""; tool = ""
            attachMenu = false; menuOpen = false; listMenu = false
        }
    }

    // Permission prompts (item 28): only AFTER PIN unlock, at most once a
    // week each, dismissal remembered in prefs. Before v1.41 the
    // notification permission was requested on every launch and the
    // battery screen opened by itself 3s after every launch - over the
    // PIN screen. Settings keeps permanent buttons for both.
    var showBatteryPrompt by remember { mutableStateOf(false) }
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(locked) {
        if (locked) { showBatteryPrompt = false; return@LaunchedEffect }
        delay(1500)
        if (locked) return@LaunchedEffect
        val weekMs = 7L * 24 * 3600 * 1000
        val nowMs = System.currentTimeMillis()
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED &&
            nowMs - prefs.getLong("perm_notif_asked_at", 0) > weekMs) {
            prefs.edit().putLong("perm_notif_asked_at", nowMs).apply()
            try { notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) } catch (e: Exception) { }
            return@LaunchedEffect // battery prompt waits for a later launch
        }
        val pm = ctx.getSystemService(android.os.PowerManager::class.java)
        if (pm != null && !pm.isIgnoringBatteryOptimizations(ctx.packageName) &&
            nowMs - prefs.getLong("perm_battery_asked_at", 0) > weekMs) {
            // Record at show time: dismissing (or killing the app) still
            // counts as asked, so it cannot nag on the next launch.
            prefs.edit().putLong("perm_battery_asked_at", nowMs).apply()
            showBatteryPrompt = true
        }
    }

    fun clearComposeState() { replyTo = null; editing = null }
    fun draftKey() = "draft_${sel}_${openNumber ?: ""}"
    fun cancelRecording() {
        val r = recorder
        recording = false; recorder = null; recAccount = 0; recNumber = ""
        try { r?.stop() } catch (e: Exception) { }
        try { r?.release() } catch (e: Exception) { }
        try { recFile?.delete() } catch (e: Exception) { }
    }
    // Per-chat draft restore, one-view reset, recording stays bound to
    // the chat it started in (switching chat cancels it).
    LaunchedEffect(openNumber, sel, locked) {
        viewOnceSend = false
        if (recording && (recAccount != sel || recNumber != (openNumber ?: ""))) cancelRecording()
        if (openNumber != null && editing == null) text = prefs.getString(draftKey(), "") ?: ""
        // Opening a chat clears its message notification (tap auto-cancel
        // alone left it sitting there when opened from inside the app).
        val num = openNumber
        if (num != null && !locked) LogUtil.cancelChatNotification(ctx, sel, num)
    }
    LaunchedEffect(locked) { if (locked && recording) cancelRecording() }
    // Account switch must never carry the previous account's open chat,
    // draft, attachment or reply into the new account (Send would go
    // from the wrong account). Reset everything chat-scoped.
    fun resetForAccountSwitch() {
        clearComposeState()
        if (recording) cancelRecording()
        openNumber = null; newChat = false; msgs = emptyList(); convs = emptyList()
        text = ""; number = ""; attUri = null; attName = ""; viewOnceSend = false
        threadAvatar = ""; threadName = ""; presence = "unknown"; lastSeen = 0L
        actionMsg = null; forwardMsg = null; forwardNumber = ""
        chatToDelete = null; msgToDelete = null; msgToRevoke = null
        contactInfoTarget = null; showGroupInfo = false; showMsgSearch = false
        showContacts = false; showGroups = false; archivedOpen = false
        tool = ""; attachMenu = false; menuOpen = false; groups = emptyList()
        query = ""; searchOpen = false; tick++
    }
    // Notification tap: open that account + chat (after PIN unlock).
    LaunchedEffect(PendingOpen.number, locked, accounts) {
        val num = PendingOpen.number
        if (num.isNotBlank() && !locked && accounts.isNotEmpty()) {
            val accId = PendingOpen.account
            if (accId != 0 && accId != sel && accounts.any { it.id == accId }) {
                resetForAccountSwitch()
                sel = accId; prefs.edit().putInt("sel", accId).apply()
            }
            tab = 0; newChat = false; openNumber = num; msgs = emptyList()
            threadName = ""; threadAvatar = ""; presence = "unknown"; lastSeen = 0L
            PendingOpen.number = ""; PendingOpen.account = 0; tick++
        }
    }
    // System Back goes one step back, never straight out of the app
    // (except from the chat list itself).
    BackHandler(enabled = locked) { /* stay on the PIN screen */ }
    BackHandler(enabled = !locked && (showFirstRestore || contactInfoTarget != null || showPrivacy || showGroups ||
        showAccounts || showLog || showPin || showGroupInfo || showContacts || newChat ||
        showStarred || showBlocked || showCommunities || showBroadcastLists ||
        archivedOpen || searchOpen || inThread || tab != 0)) {
        when {
            showFirstRestore -> showFirstRestore = false
            contactInfoTarget != null -> contactInfoTarget = null
            showPrivacy -> showPrivacy = false
            showGroups -> showGroups = false
            showAccounts -> showAccounts = false
            showLog -> showLog = false
            showPin -> showPin = false
            showGroupInfo -> showGroupInfo = false
            showStarred -> showStarred = false
            showBlocked -> showBlocked = false
            showCommunities -> showCommunities = false
            showBroadcastLists -> showBroadcastLists = false
            showContacts || newChat -> { showContacts = false; newChat = false }
            archivedOpen -> archivedOpen = false
            searchOpen && !inThread -> { searchOpen = false; query = "" }
            inThread -> {
                clearComposeState()
                if (recording) cancelRecording()
                openNumber = null; newChat = false; attUri = null; attName = ""
                msgs = emptyList(); threadAvatar = ""; presence = "unknown"; tick++
            }
            tab != 0 -> tab = 0
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            attUri = uri
            attName = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && i >= 0) c.getString(i) else null
            } ?: "file"
        }
    }

    val visualPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            attUri = uri
            attName = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && i >= 0) c.getString(i) else null
            } ?: "media"
        }
    }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val cameraPicker = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) { attUri = u; attName = "photo.jpg" }
    }
    LaunchedEffect(newChat, sel, url, key, locked, appResumed) {
        if (newChat && sel != 0 && url.isNotBlank() && key.isNotBlank() && !locked && appResumed) {
            try {
                val ga = withContext(Dispatchers.IO) { JSONObject(call(url, key, "GET", "/api/groups?account=$sel")).getJSONArray("groups") }
                groups = List(ga.length()) { i -> ga.getJSONObject(i).let { it.getString("number") to it.optString("name", "") } }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { /* list stays empty */ }
        }
    }

    // Sync every 3 seconds while the app is open (was 2s; equal results
    // are not re-assigned, so an idle chat does not recompose every poll)
    LaunchedEffect(url, key, tick, sel, openNumber, locked, appResumed) {
        // No polling (and no thread/read receipts) while PIN-locked or
        // backgrounded; the effect restarts on unlock/resume.
        if (url.isBlank() || key.isBlank() || locked || !appResumed) return@LaunchedEffect
        val pollSel = sel
        val pollNum = openNumber
        var pollN = 0
        while (true) {
            pollN++
            try {
                val ra = withContext(Dispatchers.IO) {
                    JSONObject(call(url, key, "GET", "/api/accounts")).getJSONArray("accounts")
                }
                val newAccounts = List(ra.length()) { i ->
                    ra.getJSONObject(i).let { Acc(it.getInt("id"), it.getString("name"), it.getString("state"), if (it.isNull("qr")) "" else it.getString("qr"), it.optBoolean("hide_online", false), it.optBoolean("read_receipts", true), it.optBoolean("hide_double_tick", false), it.optString("error", ""), it.optString("number", ""), it.optInt("unread", 0), it.optBoolean("hide_last_seen", false), it.optBoolean("keep_deleted", true), it.optBoolean("keep_view_once", true), it.optBoolean("linked", false), it.optString("privacy_error", ""), if (it.isNull("avatar")) "" else it.optString("avatar", "")) }
                }.distinctBy { it.id }
                if (sel != pollSel || openNumber != pollNum) break
                if (newAccounts != accounts) accounts = newAccounts
                if (accounts.none { it.id == sel }) {
                    sel = accounts.firstOrNull()?.id ?: 0 // restarts this effect
                    convs = emptyList(); msgs = emptyList()
                    openNumber = null; newChat = false; text = ""; attUri = null; attName = ""
                    replyTo = null; editing = null; viewOnceSend = false
                    threadAvatar = ""; threadName = ""; presence = "unknown"; lastSeen = 0L
                } else if (pollNum == null) {
                    val r = withContext(Dispatchers.IO) {
                        JSONObject(call(url, key, "GET", "/api/conversations?account=$pollSel")).getJSONArray("conversations")
                    }
                    if (sel != pollSel || openNumber != pollNum) break
                    val newConvs = List(r.length()) { i -> parseConv(r.getJSONObject(i)) }
                        .filter { it.number.isNotBlank() }.distinctBy { it.number }
                    if (newConvs != convs) convs = newConvs
                } else {
                    val num = pollNum
                    val r = withContext(Dispatchers.IO) {
                        val j = JSONObject(call(url, key, "GET", "/api/thread?account=$pollSel&number=$num&limit=100"))
                        call(url, key, "POST", "/api/thread/read", JSONObject().put("account", pollSel).put("number", num))
                        j
                    }
                    if (sel != pollSel || openNumber != pollNum) break
                    val a = r.getJSONArray("messages")
                    val latest = List(a.length()) { i -> parseMsg(a.getJSONObject(i)) }.distinctBy { it.id }
                    val latestIds = latest.map { it.id }.toSet()
                    val olderKept = msgs.filter { it.id !in latestIds &&
                        (latest.isEmpty() || it.ts < latest.last().ts || (it.ts == latest.last().ts && it.id < latest.last().id)) }
                    val newMsgs = latest + olderKept
                    if (newMsgs != msgs) msgs = newMsgs
                    if (olderKept.isEmpty()) threadHasMore = r.optBoolean("has_more", false)
                    threadTotal = r.optInt("total", newMsgs.size)
                    threadAvatar = if (r.isNull("avatar")) "" else r.optString("avatar", "")
                    if (!r.isNull("name")) threadName = r.optString("name", "")
                    if (!isGroup(num) && pollN % 3 == 1) {
                        try {
                            val pj = withContext(Dispatchers.IO) { JSONObject(call(url, key, "GET", "/api/presence?account=$pollSel&number=$num")) }
                            if (sel == pollSel && openNumber == pollNum) {
                                presence = pj.optString("state", "unknown")
                                lastSeen = if (pj.isNull("last_seen")) 0L else pj.optLong("last_seen", 0L)
                            }
                        } catch (e: CancellationException) { throw e } catch (e: Exception) { presence = "unknown" }
                    }
                    // Thread pin/archive/mute + forward picker read convs,
                    // which otherwise goes stale inside a chat: refresh it
                    // every ~15s (and on the first poll after opening).
                    if (pollN % 5 == 1) {
                        try {
                            val cr = withContext(Dispatchers.IO) {
                                JSONObject(call(url, key, "GET",
                                    "/api/conversations?account=$pollSel"))
                                    .getJSONArray("conversations")
                            }
                            if (sel == pollSel && openNumber == pollNum) {
                                val fresh = List(cr.length()) { i -> parseConv(cr.getJSONObject(i)) }
                                    .filter { it.number.isNotBlank() }.distinctBy { it.number }
                                if (fresh != convs) convs = fresh
                            }
                        } catch (e: CancellationException) { throw e
                        } catch (e: Exception) { /* meta refresh is best-effort */ }
                    }
                }
                error = ""
                serverReady = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Sync failed"
            }
            delay(if (pollNum == null) 4000 else 2500) // v1.60 less polling/redraw
        }
    }

    fun stopAndSendVoice() {
        val r = recorder
        val f = recFile
        recording = false; recorder = null
        var good = true
        try { r?.stop() } catch (e: Exception) { good = false }
        try { r?.release() } catch (e: Exception) { }
        if (!good || f == null || !f.exists() || f.length() < 1500) { error = "Recording too short"; return }
        val target = recNumber.ifBlank { openNumber ?: return }
        val rt = replyTo
        val accId = if (recAccount != 0) recAccount else sel
        val vo = viewOnceSend; val rn = recName; val rm = recMime
        recAccount = 0; recNumber = ""
        scope.launch {
            sending = true
            try {
                withContext(Dispatchers.IO) {
                    val mkey = uploadBytes(url, key, rn, rm, f.readBytes())
                    val body = JSONObject().put("account", accId).put("number", target).put("message", "")
                        .put("media_key", mkey).put("media_type", "audio").put("media_name", rn)
                        .put("media_mime", rm).put("ptt", true).put("view_once", vo)
                    if (rt != null) body.put("reply_id", rt.id)
                    call(url, key, "POST", "/api/messages", body)
                }
                if (sel == accId && openNumber == target) {
                    if (replyTo == rt) replyTo = null
                    viewOnceSend = false
                }
                tick++
            } catch (e: Exception) { error = e.message ?: "Could not send voice message" }
            sending = false
        }
    }

    fun startRecording() {
        var r: MediaRecorder? = null
        try {
            // WhatsApp plays voice notes only as OGG/Opus. Android 10+ can record that directly.
            val ogg = Build.VERSION.SDK_INT >= 29
            recName = if (ogg) "voice.ogg" else "voice.m4a"
            recMime = if (ogg) "audio/ogg; codecs=opus" else "audio/mp4"
            val f = File(ctx.cacheDir,
                "voice_" + System.currentTimeMillis() + if (ogg) ".ogg" else ".m4a")
            val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
            r = rec
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            if (Build.VERSION.SDK_INT >= 29) {
                rec.setOutputFormat(MediaRecorder.OutputFormat.OGG)
                rec.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
                rec.setAudioChannels(1)
                rec.setAudioSamplingRate(16000)
                rec.setAudioEncodingBitRate(32000)
            } else {
                rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                rec.setAudioSamplingRate(44100)
                rec.setAudioEncodingBitRate(64000)
            }
            rec.setOutputFile(f.absolutePath)
            rec.prepare(); rec.start()
            recorder = rec; recFile = f; recording = true
            recAccount = sel; recNumber = openNumber ?: ""
        } catch (e: Exception) {
            try { r?.release() } catch (ignored: Exception) { }
            error = "Could not start recording"; recording = false
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else error = "Microphone permission is needed for voice messages"
    }

    fun sendSpecial(kind: String, extra: JSONObject) {
        val target = openNumber ?: return
        val accId = sel
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    call(url, key, "POST", "/api/messages/special", extra.put("account", accId).put("number", target).put("kind", kind))
                }
                tick++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not send"
            }
        }
    }

    fun send(target: String) {
        val ed = editing
        if (ed != null) {
            val newText = text.trim()
            val rawText = text
            val accId = sel
            scope.launch {
                sending = true
                try {
                    withContext(Dispatchers.IO) {
                        call(url, key, "POST", "/api/messages/edit", JSONObject().put("id", ed.id).put("text", newText))
                    }
                    prefs.edit().remove("draft_${accId}_$target").apply()
                    // Only clear the composer if it still holds this edit in
                    // this chat; never wipe another chat's draft.
                    if (sel == accId && openNumber == target && editing?.id == ed.id) {
                        editing = null
                        if (text == rawText) text = ""
                    }
                    tick++
                } catch (e: Exception) { error = e.message ?: "Could not edit" }
                sending = false
            }
            return
        }
        val rt = replyTo
        val accId = sel; val draft = text; val att = attUri; val attN = attName; val vo = viewOnceSend
        if (viewOnceSend && attUri == null) {
            error = "One view works for photo, video and voice only. WhatsApp has no one-view text."
            return
        }
        scope.launch {
            sending = true
            try {
                withContext(Dispatchers.IO) {
                    val body = JSONObject().put("account", accId).put("number", target).put("message", draft)
                        .put("view_once", vo)
                    if (rt != null) body.put("reply_id", rt.id)
                    val u = att
                    if (u != null) {
                        val bytes = readUriCapped(ctx, u, 20L * 1024 * 1024)
                        val mime = ctx.contentResolver.getType(u) ?: "application/octet-stream"
                        val mkey = uploadBytes(url, key, attN, mime, bytes)
                        val type = when {
                            mime == "image/webp" -> "sticker"
                            mime.startsWith("image/") -> "image"
                            mime.startsWith("video/") -> "video"
                            mime.startsWith("audio/") -> "audio"
                            else -> "document"
                        }
                        body.put("media_key", mkey).put("media_type", type).put("media_name", attN).put("media_mime", mime)
                    }
                    call(url, key, "POST", "/api/messages", body)
                }
                prefs.edit().remove("draft_${accId}_$target").apply()
                val stillHere = sel == accId &&
                    (openNumber == target || (newChat && number == target))
                if (stillHere) {
                    if (text == draft) text = ""
                    if (attUri == att) { attUri = null; attName = "" }
                    if (replyTo == rt) replyTo = null
                    viewOnceSend = false
                    if (newChat) { openNumber = target.filter { it.isDigit() }.let { if (it.length == 10) "91$it" else it }; newChat = false }
                }
                tick++
                launch { snack.showSnackbar("Sending…") }
            } catch (e: Exception) {
                error = e.message ?: "Could not send"
            }
            sending = false
        }
    }

    if (locked) {
        PinLockScreen { locked = false }
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        // Headers/bottom bar apply their own system insets. Without this,
        // Scaffold also added the status-bar inset to the content, so the
        // Settings screen (own DesignHeader, no Scaffold topBar) sat a whole
        // status-bar height too low with a blank strip above it (v1.30).
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            if (openNumber != null) {
                // Chat screen header (design): back, avatar, name + online,
                // account pill, search, more_vert. No call buttons ever.
                Row(
                    Modifier.fillMaxWidth().background(topBarColor()).statusBarsPadding()
                        .heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        clearComposeState()
                        if (recording) cancelRecording()
                        openNumber = null; newChat = false; attUri = null; attName = ""; msgs = emptyList(); tick++
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to chats", tint = topBarText()) }
                    Avatar(openNumber!!, threadAvatar, url, key, 38.dp,
                        initials = if (threadName.isNotBlank()) initialsOf(threadName) else if (isGroup(openNumber!!)) "G" else openNumber!!.takeLast(2),
                        onClick = { if (isGroup(openNumber!!)) showGroupInfo = true
                            else contactInfoTarget = Triple(openNumber!!, threadName, threadAvatar) })
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)
                        .a11yButton(if (isGroup(openNumber!!)) "Group info" else "Contact info")
                        .clickable {
                        if (isGroup(openNumber!!)) showGroupInfo = true else contactInfoTarget = Triple(openNumber!!, threadName, threadAvatar)
                    }) {
                        Text(convTitle(openNumber!!, threadName), color = topBarText(),
                            style = MaterialTheme.typography.titleMedium, fontSize = 17.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = when {
                            isGroup(openNumber!!) -> "Group"
                            presence == "composing" -> "typing…"
                            presence == "recording" -> "recording audio…"
                            presence == "available" -> "online"
                            presence == "offline" && lastSeen > 0 -> lastSeenText(lastSeen)
                            else -> prettyNumber(openNumber!!)
                        }
                        if (sub.isNotEmpty()) Text(sub, color = topBarText().copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    AccountPill(cur?.name ?: "Account", compact = true, avatarKey = cur?.avatar ?: "", url = url, key = key, number = cur?.number ?: "") { showAccounts = true }
                    IconButton(onClick = { showMsgSearch = true }, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Filled.Search, contentDescription = "Search messages", tint = topBarText())
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(38.dp)) { Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = topBarText()) }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, modifier = Modifier.width(248.dp)) {
                            if (isGroup(openNumber!!)) {
                                DropdownMenuItem(text = { Text("Group info") }, onClick = { menuOpen = false; showGroupInfo = true },
                                    leadingIcon = { Icon(Icons.Filled.Groups, contentDescription = null) })
                            } else {
                                DropdownMenuItem(text = { Text("Contact info") }, onClick = { menuOpen = false; contactInfoTarget = Triple(openNumber!!, threadName, threadAvatar) },
                                    leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) })
                                if (blockedState != null) DropdownMenuItem(text = { Text(if (blockedState == true) "Unblock contact" else "Block contact") }, onClick = {
                                    menuOpen = false
                                    val num = openNumber ?: return@DropdownMenuItem
                                    val accId = sel; val un = blockedState == true
                                    scope.launch {
                                        try { runCommand(url, key, accId, if (un) "unblock" else "block", JSONObject().put("number", num)); snack.showSnackbar(if (un) "+$num unblocked" else "+$num blocked") }
                                        catch (e: CancellationException) { throw e }
                                        catch (e: Exception) { error = e.message ?: "Failed" }
                                    }
                                }, leadingIcon = { Icon(if (blockedState == true) Icons.Filled.Check else Icons.Filled.Block, contentDescription = null) })
                            }
                            DropdownMenuItem(text = { Text(if (convs.find { it.number == openNumber }?.pinned == true) "Unpin chat" else "Pin chat") }, onClick = { menuOpen = false; val num = openNumber ?: return@DropdownMenuItem; val curP = convs.find { it.number == num }?.pinned ?: false
                                val accId = sel; scope.launch { try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/chat/meta", JSONObject().put("account", accId).put("number", num).put("pinned", !curP)) }; tick++ } catch (e: Exception) { error = e.message ?: "Failed" } } }, leadingIcon = { Icon(Icons.Filled.PushPin, contentDescription = null) })
                            DropdownMenuItem(text = { Text(if (convs.find { it.number == openNumber }?.archived == true) "Unarchive chat" else "Archive chat") }, onClick = { menuOpen = false; val num = openNumber ?: return@DropdownMenuItem; val curA = convs.find { it.number == num }?.archived ?: false
                                val accId = sel; scope.launch { try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/chat/meta", JSONObject().put("account", accId).put("number", num).put("archived", !curA)) }; tick++ } catch (e: Exception) { error = e.message ?: "Failed" } } }, leadingIcon = { Icon(Icons.Filled.Archive, contentDescription = null) })
                            DropdownMenuItem(text = { Text(if (convs.find { it.number == openNumber }?.muted == true) "Unmute notifications" else "Mute notifications") }, onClick = { menuOpen = false; val num = openNumber ?: return@DropdownMenuItem; val curM = convs.find { it.number == num }?.muted ?: false
                                val accId = sel; scope.launch { try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/chat/meta", JSONObject().put("account", accId).put("number", num).put("muted", !curM)) }; tick++; snack.showSnackbar(if (curM) "Notifications on" else "Muted - no notifications for this chat") } catch (e: Exception) { error = e.message ?: "Failed" } } }, leadingIcon = { Icon(Icons.Filled.VolumeOff, contentDescription = null) })
                            DropdownMenuItem(text = { Text(if ((convs.find { it.number == openNumber }?.disappearing ?: 0) > 0) "Disappearing: Off" else "Disappearing: 24 hours") }, onClick = { menuOpen = false; val num = openNumber ?: return@DropdownMenuItem
                                val secs = if ((convs.find { it.number == num }?.disappearing ?: 0) > 0) 0 else 86400
                                val accId = sel; scope.launch { try { runCommand(url, key, accId, "disappearing", JSONObject().put("number", num).put("seconds", secs)); snack.showSnackbar(if (secs == 0) "Disappearing off" else "Disappearing on (24h)") } catch (e: Exception) { error = e.message ?: "Failed" } } }, leadingIcon = { Icon(Icons.Filled.Timer, contentDescription = null) })
                            DropdownMenuItem(text = { Text("Search messages") }, onClick = { menuOpen = false; showMsgSearch = true },
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) })
                            DropdownMenuItem(text = { Text("Log") }, onClick = { menuOpen = false; showLog = true },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) })
                            DropdownMenuItem(text = { Text("Delete chat") }, onClick = { menuOpen = false; chatToDelete = openNumber },
                                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) })
                        }
                    }
                }
            } else if (tab != 2) {
                // Chats / Status header (design): title + account pill + more_vert
                Row(
                    Modifier.fillMaxWidth().background(topBarColor()).statusBarsPadding()
                        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (tab == 1) "Status" else "MultiWA", color = topBarTitle(),
                        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    AccountPill(cur?.name ?: "Account", avatarKey = cur?.avatar ?: "", url = url, key = key, number = cur?.number ?: "") { showAccounts = true }
                    Box {
                        IconButton(onClick = { listMenu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = topBarText()) }
                        DropdownMenu(expanded = listMenu, onDismissRequest = { listMenu = false }) {
                            DropdownMenuItem(text = { Text("New group") }, onClick = { listMenu = false; tool = "newgroup" },
                                leadingIcon = { Icon(Icons.Filled.GroupAdd, contentDescription = null) })
                            DropdownMenuItem(text = { Text("Broadcast") }, onClick = { listMenu = false; promptKind = "broadcast" },
                                leadingIcon = { Icon(Icons.Filled.Campaign, contentDescription = null) })
                            DropdownMenuItem(text = { Text("New community") }, onClick = { listMenu = false; promptKind = "community" },
                                leadingIcon = { Icon(Icons.Filled.Groups, contentDescription = null) })
                            DropdownMenuItem(text = { Text("New channel") }, onClick = { listMenu = false; promptKind = "channel" },
                                leadingIcon = { Icon(Icons.Filled.Podcasts, contentDescription = null) })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Contacts") }, onClick = { listMenu = false; showContacts = true },
                                leadingIcon = { Icon(Icons.Filled.Contacts, contentDescription = null) })
                            DropdownMenuItem(text = { Text("Groups") }, onClick = { listMenu = false; showGroups = true },
                                leadingIcon = { Icon(Icons.Filled.Groups, contentDescription = null) })
                            DropdownMenuItem(text = { Text("Starred messages") }, onClick = { listMenu = false; showStarred = true },
                                leadingIcon = { Icon(Icons.Filled.Star, contentDescription = null) })
                            DropdownMenuItem(text = { Text("Blocked contacts") }, onClick = { listMenu = false; showBlocked = true },
                                leadingIcon = { Icon(Icons.Filled.Block, contentDescription = null) })
                            DropdownMenuItem(text = { Text("Communities & channels") }, onClick = { listMenu = false; showCommunities = true },
                                leadingIcon = { Icon(Icons.Filled.Podcasts, contentDescription = null) })
                            DropdownMenuItem(text = { Text("Broadcast lists") }, onClick = { listMenu = false; showBroadcastLists = true },
                                leadingIcon = { Icon(Icons.Filled.Campaign, contentDescription = null) })
                            DropdownMenuItem(text = { Text("Log") }, onClick = { listMenu = false; showLog = true },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Check for update (v" + currentVersion(ctx).second + ")") },
                                onClick = { listMenu = false; showUpdate = true },
                                leadingIcon = { Icon(Icons.Filled.SystemUpdate, contentDescription = null) })
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            if (!inThread && sel != 0 && tab == 0) GreenFab(Icons.Filled.Chat, "New chat",
                onClick = { newChat = true; number = "" })
        },
        bottomBar = {
            if (!inThread) {
                // WhatsApp-style bottom navigation (no Calls tab: Baileys
                // cannot do voice/video calling). Scaffold keeps the FAB
                // and chat list clear of this bar; NavigationBar handles
                // the system safe area.
                // No fixed height: 64dp clipped icon+label once the system
                // navigation inset was added inside the bar (owner screenshot
                // 2026-12-21). NavigationBar sizes itself + insets.
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 0.dp, windowInsets = WindowInsets(0.dp), modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp).height(62.dp).clip(RoundedCornerShape(22.dp))) {
                    NavigationBarItem(
                        selected = tab == 0, onClick = { tab = 0 },
                        icon = {
                            BadgedBox(badge = {
                                val unread = convs.sumOf { it.unread }
                                if (unread > 0) Badge(containerColor = WaGreen, contentColor = Color(0xFF002109)) { Text(if (unread > 99) "99+" else "$unread") }
                            }) { Icon(Icons.Filled.Chat, contentDescription = "Chats", modifier = Modifier.size(21.dp)) }
                        },
                        label = { Text("Chats", maxLines = 1, softWrap = false, fontSize = 10.sp, lineHeight = 12.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface)
                    )
                    NavigationBarItem(
                        selected = tab == 1, onClick = { tab = 1 },
                        icon = { Icon(Icons.Filled.DonutLarge, contentDescription = "Status", modifier = Modifier.size(21.dp).graphicsLayer { val sc = if (tab == 1) 1.12f else 1f; scaleX = sc; scaleY = sc }) },
                        label = { Text("Status", maxLines = 1, softWrap = false, fontSize = 10.sp, lineHeight = 12.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface)
                    )
                    NavigationBarItem(
                        selected = tab == 2, onClick = { tab = 2 },
                        icon = { Icon(Icons.Filled.Settings, contentDescription = "Settings", modifier = Modifier.size(21.dp)) },
                        label = { Text("Settings", maxLines = 1, softWrap = false, fontSize = 10.sp, lineHeight = 12.sp) }
                    )
                }
            } else {
                val target = openNumber ?: number
                Composer(
                    number, { number = it }, showNumber = newChat,
                    text = text, onText = { text = it
                        if (openNumber != null && editing == null)
                            prefs.edit().putString(draftKey(), it).apply() },
                    attachment = attName, onAttach = { attachMenu = true },
                    onClearAttach = { attUri = null; attName = "" },
                    canSend = !sending && target.isNotBlank() && (text.isNotBlank() || attUri != null) && sel != 0,
                    onSend = { send(target) },
                    barLabel = when {
                        editing != null -> "Editing: " + editing!!.body
                        replyTo != null -> "Replying to: " + replyTo!!.body.ifEmpty { replyTo!!.replyText.ifEmpty { "media" } }
                        else -> ""
                    },
                    onClearBar = { if (editing != null) text = if (openNumber != null) prefs.getString(draftKey(), "") ?: "" else ""; clearComposeState() },
                    recording = recording, onCancelRecord = { cancelRecording() },
                    canRecord = openNumber != null && !sending && text.isBlank() && attUri == null && editing == null,
                    onMic = {
                        if (recording) stopAndSendVoice()
                        else if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) startRecording()
                        else try { micPermission.launch(Manifest.permission.RECORD_AUDIO) } catch (e: Exception) { error = "Microphone permission could not be asked." }
                    },
                    viewOnce = viewOnceSend, onToggleViewOnce = { viewOnceSend = !viewOnceSend },
                    onCamera = {
                        try {
                            val f = File(File(ctx.cacheDir, "shared").apply { mkdirs() },
                                "camera_" + System.currentTimeMillis() + ".jpg")
                            val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                            cameraUri = u; cameraPicker.launch(u)
                        } catch (e: Exception) { error = "Camera could not open on this phone." }
                    }
                )
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().background(if (inThread) chatBg() else MaterialTheme.colorScheme.background)) {
            val archivedCount = convs.count { it.archived }
            val shownConvs = (if (query.isBlank()) convs else convs.filter {
                convTitle(it.number, it.name).contains(query, ignoreCase = true) || it.number.contains(query) ||
                    (it.mediaType.isEmpty() && it.body.contains(query, ignoreCase = true))
            }).filter { if (archivedOpen) it.archived else !it.archived }
                .sortedWith(compareByDescending<Conv> { it.pinned }.thenByDescending { it.ts })
            val bannerTopInset = !inThread && tab == 2
            when (cur?.state) {
                "qr" -> Notice(
                    (if (cur.error.isNotEmpty()) cur.error + " " else "") +
                        "Tap here to scan the QR code or use phone-number login.",
                    topInset = bannerTopInset) { showAccounts = true }
                "connecting" -> Notice(
                    if (cur.linked)
                        if (cur.error.contains("auto-reconnect")) "Waiting to reconnect to WhatsApp… your link is saved, no QR code needed." else "Reconnecting to WhatsApp… your link is saved, no QR code needed." +
                            if (cur.error.isNotEmpty()) " (" + cur.error + ")" else ""
                    else "Linking… QR code is coming. Tap here to see it.",
                    topInset = bannerTopInset) { showAccounts = true }
                "offline" -> Notice("This account is offline. Messages wait in the queue until the relay is running.",
                    topInset = bannerTopInset)
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (!inThread && tab == 1 && cur != null) {
                    StatusScreen(url, key, sel, accountName = cur.name, accountAvatar = cur.avatar, accountNumber = cur.number,
                        active = appResumed,
                        onProfile = { num, name, av -> contactInfoTarget = Triple(num, name, av) })
                } else if (!inThread && tab == 2) {
                    // Settings must work even with no account added.
                    BackupDialog(url, key, accountName = cur?.name ?: "", accountNumber = cur?.number ?: "", accountAvatar = cur?.avatar ?: "",
                        onPrivacy = { showPrivacy = true },
                        onPin = { showPin = true },
                        onProfile = { if (sel != 0) profileFor = sel },
                        onUpdate = { showUpdate = true },
                        onSwitch = { showAccounts = true },
                        onLog = { showLog = true })
                } else if (cur == null && showFirstRestore) {
                    // Fresh install / after uninstall: restore BEFORE linking
                    // any account (server backup or local file).
                    BackupDialog(url, key, accountName = "", accountNumber = "",
                        onPrivacy = { }, onPin = { showPin = true },
                        onProfile = { }, onUpdate = { showUpdate = true },
                        onSwitch = { showFirstRestore = false; showAccounts = true },
                        onLog = { showLog = true },
                        onClose = { showFirstRestore = false })
                } else if (cur == null) {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (error.isEmpty()) {
                            EmptyState(Icons.Filled.Forum, "No accounts yet",
                                "Restore your backup first, or tap the account name at the top to add an account and scan its QR code.")
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = { showFirstRestore = true },
                                modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109))) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Restore backup", maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Server backup or a saved backup file - no QR link needed first.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        } else {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(18.dp))
                            Text("Starting WhatsApp on this phone…", style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                            Spacer(Modifier.height(6.dp))
                            Text("First start can take a minute. If this stays, the log below shows why.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                        if (error.isNotEmpty()) {
                            Spacer(Modifier.height(16.dp))
                            Text(
                                remember(tick) { LogUtil.logTail(ctx).takeLast(2500) },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else if (!inThread) {
                    Column(Modifier.fillMaxSize().offset { IntOffset((slideX.value * swipeDir).toInt(), 0) }.pointerInput(accounts, sel, tab) {
                        // Home swipe: left = next saved profile, right =
                        // previous, wrapping around. Horizontal-only
                        // detector, so vertical chat scroll is untouched
                        // and there are no chat-row swipe actions to clash.
                        var total = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { total = 0f },
                            onHorizontalDrag = { change, drag -> total += drag; if (kotlin.math.abs(total) > 24f) change.consume() },
                            onDragEnd = {
                                if (tab == 0 && accounts.size > 1 && kotlin.math.abs(total) > 110f) {
                                    val idx = accounts.indexOfFirst { it.id == sel }.coerceAtLeast(0)
                                    val next = accounts[(idx + if (total < 0) 1 else -1 + accounts.size) % accounts.size]
                                    swipeDir = if (total < 0) 1 else -1
                                    scope.launch { slideX.snapTo(70f) }
                                    resetForAccountSwitch()
                                    sel = next.id; prefs.edit().putInt("sel", next.id).apply()
                                }
                                total = 0f
                            },
                            onDragCancel = { total = 0f }
                        )
                    }) {
                        SearchPill(query, { query = it })
                        if (tab == 0 && accounts.size > 1) {
                            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically) {
                                accounts.forEach { a ->
                                    Box(Modifier.padding(horizontal = 3.dp)
                                        .size(width = animateDpAsState(if (a.id == sel) 18.dp else 7.dp, tween(200), label = "dot").value, height = 7.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (a.id == sel) WaGreen else MaterialTheme.colorScheme.outlineVariant))
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(cur?.name ?: "", style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (archivedCount > 0 || archivedOpen) {
                            Row(Modifier.fillMaxWidth().clickable { archivedOpen = !archivedOpen }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Archive, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                                Spacer(Modifier.width(18.dp))
                                Text("Archived", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold)
                                if (archivedOpen) {
                                    Text("Show chats", style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary)
                                } else {
                                    Text("$archivedCount", style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(start = 58.dp, end = 16.dp))
                        }
                        if (convs.isEmpty()) {
                            EmptyState(Icons.Filled.Chat, "No chats yet",
                                "Chats on this account will appear here. Tap the green button to start one.",
                                modifier = Modifier.fillMaxWidth())
                        } else if (shownConvs.isEmpty()) {
                            EmptyState(Icons.Filled.Search,
                                if (archivedOpen) "No archived chats" else "No matching chats",
                                if (archivedOpen) "Archived chats will appear here." else "Try a different name or number.",
                                modifier = Modifier.fillMaxWidth())
                        } else {
                            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 4.dp)) {
                                items(shownConvs, key = { it.number }) { c ->
                                    Box(Modifier.animateItem()) {
                                    ConvRow(c, url, key, onLong = { chatOptionsFor = c },
                                        onAvatar = { if (isGroup(c.number)) { query = ""; openNumber = c.number; threadAvatar = c.avatar; threadName = c.name; msgs = emptyList(); showGroupInfo = true }
                                            else contactInfoTarget = Triple(c.number, c.name, c.avatar) }) { query = ""; openNumber = c.number; threadAvatar = c.avatar; threadName = c.name; presence = "unknown"; lastSeen = 0L; msgs = emptyList() }
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                        modifier = Modifier.padding(start = 82.dp, end = 16.dp)
                                    )
                                    }
                                }
                            }
                        }
                    }
                } else if (msgs.isEmpty()) {
                    EmptyState(Icons.Filled.Forum, "No messages yet",
                        "Send the first message below.",
                        modifier = Modifier.align(Alignment.Center))
                } else {
                    // newest message at the bottom
                    Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = threadListState,
                        reverseLayout = true,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        // newest first; a day label goes after the oldest message of each day, so it shows above it
                        val rows = buildList<Any> {
                            msgs.forEachIndexed { i, m ->
                                add(m)
                                val older = msgs.getOrNull(i + 1)
                                if (older == null || !sameDay(older.ts, m.ts)) add(m.ts)
                            }
                        }
                        if (presence == "composing" || presence == "recording") {
                            item(key = "typing") {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                                    Surface(color = inBubble(), shape = RoundedCornerShape(12.dp), shadowElevation = 1.dp) {
                                        Text(
                                            convTitle(openNumber ?: "", threadName) +
                                                if (presence == "recording") " is recording audio…" else " is typing…",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                                    }
                                }
                            }
                        }
                        val galleryMsgs = msgs.filter { it.mediaType == "image" || it.mediaType == "video" }.reversed()
                        items(rows, key = { if (it is Msg) "m" + it.id else "d$it" }) { r ->
                            if (r is Msg) {
                                Box(Modifier.then(
                                    if (r.id == highlightId) Modifier.background(WaGreen.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                                    else Modifier)) {
                                Bubble(r, url, key, showSender = isGroup(openNumber ?: ""),
                                    onOpenChat = { n -> openNumber = n; threadName = ""; threadAvatar = ""; presence = "unknown"; lastSeen = 0L; msgs = emptyList() },
                                    onLong = { actionMsg = r }, onTap = { actionMsg = r },
                                    onForward = { forwardMsg = r },
                                    onDeleteMsg = { msgToDelete = r },
                                    chatTitle = convTitle(openNumber ?: "", threadName),
                                    gallery = galleryMsgs,
                                    onForwardItem = { forwardMsg = it },
                                    onDeleteItem = { msgToDelete = it })
                                }
                            } else DayChip(dayLabel(r as Long))
                        }
                        if (threadHasMore) {
                            item(key = "load-older") {
                                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center) {
                                    OutlinedButton(enabled = !loadingOlder, shape = RoundedCornerShape(999.dp),
                                        onClick = {
                                            val num = openNumber ?: return@OutlinedButton
                                            val accId = sel
                                            val beforeId = msgs.lastOrNull()?.id ?: return@OutlinedButton
                                            loadingOlder = true
                                            scope.launch {
                                                try {
                                                    val r = withContext(Dispatchers.IO) {
                                                        JSONObject(call(url, key, "GET",
                                                            "/api/thread?account=$accId&number=$num&limit=100&before_id=$beforeId"))
                                                    }
                                                    // Chat/account may have changed during
                                                    // the load: never inject another
                                                    // chat's messages into this thread.
                                                    if (sel == accId && openNumber == num) {
                                                        val a = r.getJSONArray("messages")
                                                        val older = List(a.length()) { i -> parseMsg(a.getJSONObject(i)) }
                                                        val ids = msgs.map { it.id }.toSet()
                                                        msgs = msgs + older.filter { it.id !in ids }
                                                        threadHasMore = r.optBoolean("has_more", false)
                                                        threadTotal = r.optInt("total", msgs.size)
                                                    }
                                                } catch (e: CancellationException) { throw e
                                                } catch (e: Exception) {
                                                    if (sel == accId && openNumber == num)
                                                        error = e.message ?: "Could not load older messages"
                                                }
                                                loadingOlder = false
                                            }
                                        }) {
                                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (loadingOlder) "Loading…" else "Load older messages (${msgs.size} of $threadTotal)",
                                            maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        } else if (threadTotal > msgs.size) {
                            item(key = "all-loaded") {
                                Text("Showing ${msgs.size} of $threadTotal messages",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }
                    // v1.58: scroll-to-bottom button, only when scrolled up
                    val showScrollDown by remember { derivedStateOf { threadListState.firstVisibleItemIndex > 2 } }
                    if (showScrollDown) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 14.dp)
                                .size(48.dp).shadow(4.dp, CircleShape).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .a11yButton("Go to latest message")
                                .clickable { scope.launch { try { threadListState.animateScrollToItem(0) } catch (e: Exception) { } } },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Go to latest message",
                                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                        }
                    }
                    }
                }
            }
        }
    }

    // Startup overlay: never a blank splash. Shows stage + elapsed while the
    // on-phone server starts (first start extracts JS, can take a minute);
    // after 45s it becomes an error screen with Log + Retry. Polling keeps
    // running underneath and the overlay disappears by itself when ready.
    if (!serverReady) {
        val stage = remember(startupElapsed) {
            try {
                val f = File(LogUtil.dataDir(ctx), "status.json")
                if (f.isFile()) JSONObject(f.readText()).optString("state", "") else ""
            } catch (e: Exception) { "" }
        }
        val decision = StartupLogic.decide(startupElapsed, serverReady)
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                if (cur != null) {
                    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(16.dp),
                        horizontalArrangement = Arrangement.End) {
                        AccountPill(cur.name, avatarKey = cur.avatar, url = url, key = key, number = cur.number) { showAccounts = true }
                    }
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        Modifier.size(88.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF063E36)),
                        contentAlignment = Alignment.Center
                    ) {
                        BrandMark(88.dp)
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("MultiWA", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.height(14.dp))
                    if (decision == StartupLogic.ERROR) {
                        Icon(Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(30.dp),
                            tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(10.dp))
                        Text("WhatsApp engine is taking too long to start",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Spacer(Modifier.height(6.dp))
                        Text("Stage: " + stage.ifEmpty { "starting" } + " · " + startupElapsed + "s. It is still trying in the background. Open the log, or tap Retry.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    } else {
                        Text(
                            when (stage) {
                                "extracting" -> "Preparing WhatsApp engine…"
                                else -> "Starting WhatsApp on this phone…"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Spacer(Modifier.height(16.dp))
                        CircularProgressIndicator(color = WaGreen)
                        Spacer(Modifier.height(10.dp))
                        Text("First start after an update can take a minute. (" + startupElapsed + "s)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    Spacer(Modifier.height(24.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { showLog = true }, shape = RoundedCornerShape(999.dp)) {
                            Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp)); Text("Log", maxLines = 1, softWrap = false)
                        }
                        Button(onClick = { AgentNodeService.start(ctx); startupRetry++; tick++ },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109))) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp)); Text("Retry", maxLines = 1, softWrap = false)
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Runs on this phone — no computer needed", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text("MultiWA · by rajeshshop.in", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }

    if (attachMenu) {
        ModalBottomSheet(onDismissRequest = { attachMenu = false },
            containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Attach to ${cur?.name ?: "MultiWA"} chat",
                        style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { attachMenu = false }) {
                        Icon(Icons.Filled.Close, contentDescription = "Close")
                    }
                }
                Spacer(Modifier.height(12.dp))
                val tiles = listOf(
                    Triple(Icons.Filled.PhotoLibrary, "Gallery", Color(0xFF7C4DFF)),
                    Triple(Icons.Filled.PhotoCamera, "Camera", Color(0xFFD32F2F)),
                    Triple(Icons.Filled.Description, "Document", Color(0xFF1565C0)),
                    Triple(Icons.Filled.Headphones, "Audio", Color(0xFFEF6C00)),
                    Triple(Icons.Filled.LocationOn, "Location", Color(0xFF2E7D32)),
                    Triple(Icons.Filled.Person, "Contact", Color(0xFF00838F)),
                    Triple(Icons.Filled.Poll, "Poll", Color(0xFF6A4C93)),
                    Triple(Icons.Filled.StickyNote2, "Sticker", Color(0xFF1C695F))
                )
                tiles.chunked(4).forEach { rowTiles ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        rowTiles.forEach { (icon, label, tint) ->
                            Column(
                                Modifier.width(76.dp).clip(RoundedCornerShape(12.dp)).clickable {
                                    attachMenu = false
                                    try { when (label) {
                                        "Gallery" -> visualPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                                        "Camera" -> {
                                            val f = File(File(ctx.cacheDir, "shared").apply { mkdirs() },
                                "camera_" + System.currentTimeMillis() + ".jpg")
                                            val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                                            cameraUri = u; cameraPicker.launch(u)
                                        }
                                        "Document" -> picker.launch("*/*")
                                        "Audio" -> picker.launch("audio/*")
                                        "Location" -> tool = "location"
                                        "Contact" -> tool = "contact"
                                        "Poll" -> tool = "poll"
                                        else -> picker.launch("image/webp")
                                    } } catch (e: Exception) { error = "Could not open that. Try again." }
                                }.padding(vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(Modifier.size(56.dp).clip(CircleShape).background(tint),
                                    contentAlignment = Alignment.Center) {
                                    Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(26.dp))
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }
    if (tool == "location") {
        LocationDialog(
            onSend = { lat, lng, nm -> tool = ""; sendSpecial("location", JSONObject().put("lat", lat).put("lng", lng).put("name", nm)) },
            onClose = { tool = "" }
        )
    }
    if (tool == "contact") {
        ContactDialog(
            onSend = { nm, vc -> tool = ""; sendSpecial("contact", JSONObject().put("name", nm).put("vcard", vc)) },
            onClose = { tool = "" }
        )
    }
    if (tool == "poll") {
        PollDialog(
            onSend = { q, opts, multi -> tool = ""; sendSpecial("poll", JSONObject().put("q", q).put("options", JSONArray(opts)).put("multi", multi)) },
            onClose = { tool = "" }
        )
    }
    if (tool == "newgroup") {
        NewGroupDialog(url, key, sel, accountName = cur?.name ?: "",
            onAccount = { showAccounts = true },
            onCreate = { nm, nums ->
                tool = ""
                val accId = sel
                scope.launch { snack.showSnackbar("Creating group...", duration = SnackbarDuration.Short) }
                scope.launch {
                    try {
                        val r = runCommand(url, key, accId, "group_create", JSONObject().put("name", nm).put("numbers", JSONArray(nums)))
                        val id = r.optString("id", "")
                        if (id.isNotBlank() && sel == accId) { openNumber = id; threadName = nm; threadAvatar = ""; newChat = false; msgs = emptyList() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: "Could not create the group"
                    }
                }
            },
            onClose = { tool = "" }
        )
    }
    if (showGroupInfo && openNumber != null && isGroup(openNumber!!)) {
        GroupInfoSheet(
            url, key, sel, openNumber!!, accountName = cur?.name ?: "",
            onAccount = { showAccounts = true },
            mediaCount = msgs.count { it.mediaKey.isNotEmpty() },
            onClose = { showGroupInfo = false },
            onLeft = { showGroupInfo = false; openNumber = null; msgs = emptyList(); tick++ },
            onParticipant = { num, name -> contactInfoTarget = Triple(num, name, "") }
        )
    }
    profileFor?.let { id -> ProfileDialog(url, key, id) { profileFor = null } }

    if (showLog) LogDialog(
        statusText = (cur?.let { it.name + ": " + it.state + if (it.error.isNotEmpty()) " (" + it.error + ")" else "" } ?: "No account selected") +
            if (error.isNotEmpty()) "\n" + error else "",
        accountName = cur?.name ?: "", onAccount = { showAccounts = true },
        onClose = { showLog = false }
    )

    if (showPrivacy && cur != null) {
        PrivacyScreen(cur,
            onToggle = { field, value ->
                val accId = cur.id
                scope.launch {
                    try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/accounts/$accId", JSONObject().put(field, value)) }; tick++ }
                    catch (e: Exception) { error = e.message ?: "Failed" }
                }
            },
            onAccount = { showAccounts = true },
            onBack = { showPrivacy = false }, url = url, key = key)
    }

    contactInfoTarget?.let { (ciNum, ciName, ciAvatar) ->
        ContactInfoScreen(url, key, sel, cur?.name ?: "", ciNum, ciName, ciAvatar,
            if (openNumber == ciNum) msgs else emptyList(),
            onAccount = { showAccounts = true },
            onBack = { contactInfoTarget = null },
            onMessage = { // WhatsApp rule: Message opens that contact's chat
                contactInfoTarget = null; showContacts = false; newChat = false
                if (openNumber != ciNum) { openNumber = ciNum; threadName = ciName
                    threadAvatar = ciAvatar; presence = "unknown"; lastSeen = 0L; msgs = emptyList() }
            },
            onSearch = { contactInfoTarget = null; showMsgSearch = true },
            onBlock = { block ->
                val num = ciNum
                val accId = sel
                scope.launch {
                    try {
                        runCommand(url, key, accId, if (block) "block" else "unblock", JSONObject().put("number", num))
                        snack.showSnackbar(if (block) "+$num blocked" else "+$num unblocked")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Could not update block" }
                }
            },
            onDisappearing = { secs ->
                val num = ciNum
                val accId = sel
                scope.launch {
                    try {
                        runCommand(url, key, accId, "disappearing", JSONObject().put("number", num).put("seconds", secs))
                        snack.showSnackbar(if (secs > 0) "Disappearing on (24h)" else "Disappearing off")
                    } catch (e: Exception) { error = e.message ?: "Failed" }
                }
            })
    }

    if (showGroups) {
        GroupListScreen(convs, url, key, cur?.name ?: "",
            onAccount = { showAccounts = true },
            onBack = { showGroups = false },
            onOpen = { c ->
                showGroups = false; openNumber = c.number; threadAvatar = c.avatar
                threadName = c.name; presence = "unknown"; lastSeen = 0L; msgs = emptyList()
            },
            onNewGroup = { showGroups = false; tool = "newgroup" })
    }

    if (showPin) PinSettingsDialog { showPin = false }

    if (showMsgSearch) MessageSearchDialog(msgs, url, key, sel, openNumber ?: "",
        onPick = { m ->
            showMsgSearch = false
            if (m.number.isNotBlank() && m.number != openNumber) {
                openNumber = m.number; threadName = ""; threadAvatar = ""; msgs = emptyList(); tab = 0
            }
            highlightId = m.id
            scope.launch {
                delay(350)
                val idx = msgs.indexOfFirst { it.id == m.id }
                if (idx >= 0) try { threadListState.animateScrollToItem(idx) } catch (e: Exception) { }
                delay(2500); if (highlightId == m.id) highlightId = 0
            }
        }) { showMsgSearch = false }

    if (showContacts || newChat) {
        SelectContactScreen(url, key, sel, cur?.name ?: "", hideOnline = cur?.hideOnline == true || cur?.hideLastSeen == true,
            onAccount = { showAccounts = true },
            onBack = { showContacts = false; newChat = false },
            onPick = { num, name ->
                showContacts = false; openNumber = num; threadName = name; threadAvatar = ""
                presence = "unknown"; lastSeen = 0L; newChat = false; msgs = emptyList()
            },
            onProfile = { num, name, av -> contactInfoTarget = Triple(num, name, av) },
            onNewGroup = { showContacts = false; newChat = false; tool = "newgroup" },
            onBroadcast = { showContacts = false; newChat = false; promptKind = "broadcast" },
            onMessageNumber = { raw ->
                val digits = raw.filter { it.isDigit() }
                val normalized = if (digits.length == 10) "91$digits" else digits
                if (normalized.length < 11 || normalized.length > 15) {
                    error = "Enter a valid mobile number."
                } else scope.launch {
                    val accId = sel
                    sending = true
                    try {
                        val r = runCommand(url, key, accId, "check_number", JSONObject().put("number", normalized))
                        if (sel != accId) { /* account switched: do not open here */ }
                        else if (r.optBoolean("exists")) {
                            showContacts = false
                            openNumber = r.optString("number", normalized)
                            threadName = ""; threadAvatar = ""; presence = "unknown"; lastSeen = 0L
                            newChat = false; msgs = emptyList()
                        } else error = "This number is not on WhatsApp."
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Could not check the number" }
                    sending = false
                }
            },
            checking = sending)
    }

    if (showUpdate) UpdateDialog { showUpdate = false }

    if (showAccounts) {
        AccountManager(
            accounts = accounts, selected = sel, url = url, key = key,
            onSelect = { id ->
                if (id != sel) resetForAccountSwitch()
                sel = id; prefs.edit().putInt("sel", id).apply(); showAccounts = false
            },
            onAdd = { name ->
                val r = withContext(Dispatchers.IO) { JSONObject(call(url, key, "POST", "/api/accounts", JSONObject().put("name", name))) }
                resetForAccountSwitch()
                sel = r.getInt("id"); prefs.edit().putInt("sel", sel).apply(); tick++
                sel
            },
            onRename = { id, name ->
                scope.launch {
                    try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/accounts/$id", JSONObject().put("name", name)) }; tick++ }
                    catch (e: Exception) { error = e.message ?: "Could not rename" }
                }
            },
            onToggle = { id, field, value ->
                scope.launch {
                    try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/accounts/$id", JSONObject().put(field, value)) }; tick++ }
                    catch (e: Exception) { error = e.message ?: "Failed" }
                }
            },
            onCommand = { id, c ->
                scope.launch {
                    try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/accounts/$id/command", JSONObject().put("command", c)) }; tick++ }
                    catch (e: Exception) { error = e.message ?: "Command failed" }
                }
            },
            onDelete = { id ->
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { call(url, key, "DELETE", "/api/accounts/$id") }
                        if (sel == id) resetForAccountSwitch()
                        tick++
                    } catch (e: Exception) { error = e.message ?: "Could not delete" }
                }
            },
            onProfile = { id -> showAccounts = false; profileFor = id },
            onClose = { showAccounts = false },
            onPairing = { id, number ->
                val r = runCommand(url, key, id, "pairing_code", JSONObject().put("number", number))
                r.optString("code").ifEmpty { throw Exception("WhatsApp did not give a code. Try again.") }
            },
            onRestore = { showAccounts = false; showFirstRestore = true }
        )
    }

    chatToDelete?.let { num ->
        AlertDialog(
            onDismissRequest = { chatToDelete = null },
            icon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete chat?") },
            text = { Text("All messages and files with +$num on this account will be removed from the app. Your WhatsApp itself is not changed.") },
            confirmButton = {
                TextButton(onClick = {
                    chatToDelete = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                call(url, key, "POST", "/api/thread/delete", JSONObject().put("account", sel).put("number", num))
                            }
                            if (openNumber == num) { openNumber = null; msgs = emptyList(); threadAvatar = ""; presence = "unknown" }
                            convs = convs.filter { it.number != num }
                            tick++
                        } catch (e: Exception) { error = e.message ?: "Could not delete" }
                    }
                }) { Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(6.dp)); Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { chatToDelete = null }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
        )
    }

    actionMsg?.let { m ->
        val mine = m.dir == "out"
        val sentOk = m.status in listOf("sent", "delivered", "read")
        val clip = LocalClipboardManager.current
        fun react(e: String) {
            actionMsg = null
            val send = if (m.myReaction == e) "" else e
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        call(url, key, "POST", "/api/messages/react", JSONObject().put("id", m.id).put("emoji", send))
                    }
                    tick++
                } catch (ex: Exception) { error = ex.message ?: "Could not react" }
            }
        }
        fun star() {
            actionMsg = null
            scope.launch {
                try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/messages/star", JSONObject().put("id", m.id)) }; tick++ }
                catch (ex: Exception) { error = ex.message ?: "Could not star" }
            }
        }
        ModalBottomSheet(onDismissRequest = { actionMsg = null },
            containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
                // v1.61 WhatsApp-style: reaction pill first, then ONE
                // compact action list (no duplicate top icons).
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("1 selected", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
                    IconButton(onClick = { actionMsg = null }, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Close")
                    }
                }
                if (!m.deleted) {
                    Spacer(Modifier.height(8.dp))
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            listOf("\uD83D\uDC4D", "\u2764\uFE0F", "\uD83D\uDE02", "\uD83D\uDE2E", "\uD83D\uDE4F").forEach { e ->
                                TextButton(onClick = { react(e) }, contentPadding = PaddingValues(4.dp),
                                    modifier = Modifier.widthIn(min = 44.dp)) {
                                    Text(e, style = MaterialTheme.typography.titleLarge)
                                }
                            }
                            IconButton(onClick = { react("\uD83D\uDE22") }) {
                                Icon(Icons.Filled.Add, contentDescription = "More reactions")
                            }
                        }
                    }
                }
                if (mine) {
                    Spacer(Modifier.height(10.dp))
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Message info", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Text("Sent  " + istText(if (m.sentAt > 0) m.sentAt else if (m.status in listOf("sent","delivered","read")) m.ts else 0), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Delivered  " + istText(m.deliveredAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Read  " + istText(m.readAtReceipt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    val receiptRows = remember(m.receipts) {
                        runCatching { val arr = org.json.JSONArray(m.receipts)
                            List(arr.length()) { i -> val o = arr.getJSONObject(i)
                                "+" + o.optString("participant") + " - delivered " + istText(o.optLong("delivered_at")) + ", read " + istText(o.optLong("read_at")) }
                        }.getOrDefault(emptyList())
                    }
                    receiptRows.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                Spacer(Modifier.height(10.dp))
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        @Composable
                        fun MenuRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
                                    danger: Boolean = false, act: () -> Unit) {
                            Row(Modifier.fillMaxWidth().clickable { act() }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp),
                                    tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(12.dp))
                                Text(label, style = MaterialTheme.typography.titleMedium,
                                    color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        if (!m.deleted) {
                            MenuRow(Icons.AutoMirrored.Filled.Reply, "Reply") { actionMsg = null; editing = null; replyTo = m }
                            if (mine && sentOk && m.mediaKey.isEmpty() && m.body.isNotEmpty()) {
                                MenuRow(Icons.Filled.Edit, "Edit") { actionMsg = null; replyTo = null; editing = m; text = m.body }
                            }
                        }
                        MenuRow(Icons.AutoMirrored.Filled.Forward, "Forward") { forwardMsg = m; actionMsg = null }
                        MenuRow(Icons.Filled.Star, if (m.starred) "Unstar" else "Star") { star() }
                        if (m.body.isNotEmpty()) {
                            MenuRow(Icons.Filled.ContentCopy, "Copy") { try { clip.setText(AnnotatedString(m.body)) } catch (e: Exception) { }; actionMsg = null }
                        }
                        MenuRow(Icons.Filled.Delete, "Delete for me", danger = true) { actionMsg = null; msgToDelete = m }
                        // Anytime, any age (Rajesh, 2026-12-22): no app-side
                        // time/status limit on delete-for-everyone. WhatsApp
                        // itself may refuse very old messages - the confirm
                        // dialog says so honestly, we still try.
                        if (mine && !m.deleted) {
                            MenuRow(Icons.Filled.DeleteSweep, "Delete for everyone", danger = true) {
                                actionMsg = null; msgToRevoke = m
                            }
                        }
                    }
                }
            }
        }
    }

    forwardMsg?.let { m ->
        ForwardPickerDialog(url, key, sel, convs,
            onPick = { num ->
                forwardMsg = null
                scope.launch { try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/messages/forward", JSONObject().put("id", m.id).put("number", num)) }; tick++; snack.showSnackbar("Forwarded") } catch (ex: Exception) { error = ex.message ?: "Could not forward" } }
            },
            onClose = { forwardMsg = null })
    }
    chatOptionsFor?.let { c ->
        ChatOptionsSheet(c,
            onPin = { chatOptionsFor = null
                scope.launch { try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/chat/meta", JSONObject().put("account", sel).put("number", c.number).put("pinned", !c.pinned)) }; tick++ } catch (e: Exception) { error = e.message ?: "Failed" } } },
            onArchive = { chatOptionsFor = null
                scope.launch { try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/chat/meta", JSONObject().put("account", sel).put("number", c.number).put("archived", !c.archived)) }; tick++ } catch (e: Exception) { error = e.message ?: "Failed" } } },
            onMute = { chatOptionsFor = null
                scope.launch { try { withContext(Dispatchers.IO) { call(url, key, "POST", "/api/chat/meta", JSONObject().put("account", sel).put("number", c.number).put("muted", !c.muted)) }; tick++; snack.showSnackbar(if (c.muted) "Notifications on" else "Muted") } catch (e: Exception) { error = e.message ?: "Failed" } } },
            onDelete = { chatOptionsFor = null; chatToDelete = c.number },
            onClose = { chatOptionsFor = null })
    }
    if (showStarred) StarredScreen(url, key, sel, cur?.name ?: "",
        onAccount = { showAccounts = true }, onBack = { showStarred = false },
        onOpen = { m ->
            showStarred = false; tab = 0; openNumber = m.number; threadName = ""
            threadAvatar = ""; msgs = emptyList(); highlightId = m.id
            scope.launch { delay(600); val idx = msgs.indexOfFirst { it.id == m.id }
                if (idx >= 0) try { threadListState.animateScrollToItem(idx) } catch (e: Exception) { }
                delay(2500); if (highlightId == m.id) highlightId = 0 }
        })
    if (showBlocked) BlockedScreen(url, key, sel, cur?.name ?: "",
        onAccount = { showAccounts = true }, onBack = { showBlocked = false })
    if (showCommunities) CommunitiesScreen(url, key, sel, cur?.name ?: "",
        onAccount = { showAccounts = true }, onBack = { showCommunities = false })
    if (showBroadcastLists) BroadcastListsScreen(url, key, sel, cur?.name ?: "",
        onAccount = { showAccounts = true }, onBack = { showBroadcastLists = false })
    if (promptKind.isNotEmpty()) {
        AlertDialog(onDismissRequest = { promptKind = "" },
            icon = { Icon(when (promptKind) { "broadcast" -> Icons.Filled.Campaign; "community" -> Icons.Filled.Groups; else -> Icons.Filled.Podcasts }, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(when (promptKind) { "broadcast" -> "Broadcast message"; "community" -> "New community"; "channel" -> "New channel"; else -> promptKind }) },
            text = { Column(Modifier.imePadding().verticalScroll(rememberScrollState())) {
                OutlinedTextField(promptText, { promptText = it }, label = { Text(if (promptKind == "broadcast") "Numbers (comma separated)" else "Name") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(promptText2, { promptText2 = it }, label = { Text(if (promptKind == "broadcast") "Message" else "Description (optional)") }, modifier = Modifier.fillMaxWidth())
            } },
            confirmButton = { TextButton(enabled = promptText.isNotBlank(), onClick = {
                val kind = promptKind; val t1 = promptText; val t2 = promptText2; promptKind = ""; promptText = ""; promptText2 = ""
                scope.launch { try {
                    if (kind == "broadcast") {
                        val nums = JSONArray(t1.split(",").map { it.trim() }.filter { it.isNotEmpty() })
                        withContext(Dispatchers.IO) { call(url, key, "POST", "/api/broadcast", JSONObject().put("account", sel).put("numbers", nums).put("message", t2)) }
                        snack.showSnackbar("Broadcast queued")
                    } else {
                        runCommand(url, key, sel, if (kind == "community") "community_create" else "channel_create",
                            JSONObject().put("name", t1).put("description", t2))
                        snack.showSnackbar(if (kind == "community") "Community created" else "Channel created")
                    }
                    tick++
                } catch (ex: Exception) { error = ex.message ?: "Failed" } }
            }) { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Done") } },
            dismissButton = { TextButton(onClick = { promptKind = "" }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } })
    }
    msgToRevoke?.let { m ->
        AlertDialog(
            onDismissRequest = { msgToRevoke = null },
            icon = { Icon(Icons.Filled.DeleteSweep, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete for everyone?") },
            text = { Text("MultiWA will ask WhatsApp to remove this message for everyone, however old it is. WhatsApp may refuse very old messages - if it does, the message comes back here with the reason, it is not faked.") },
            confirmButton = {
                TextButton(onClick = {
                    msgToRevoke = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { call(url, key, "POST", "/api/messages/revoke", JSONObject().put("id", m.id)) }
                            tick++
                        } catch (ex: Exception) { error = ex.message ?: "Could not delete for everyone" }
                    }
                }) { Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(6.dp)); Text("Delete for everyone", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { msgToRevoke = null }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
        )
    }
    msgToDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { msgToDelete = null },
            icon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete for me?") },
            text = { Text("It is removed from this app only. If it was already sent, the other person still has it.") },
            confirmButton = {
                TextButton(onClick = {
                    msgToDelete = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { call(url, key, "POST", "/api/messages/delete", JSONObject().put("id", m.id)) }
                            msgs = msgs.filter { it.id != m.id }
                        } catch (e: Exception) { error = e.message ?: "Could not delete" }
                    }
                }) { Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(6.dp)); Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { msgToDelete = null }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
        )
    }

    if (showBatteryPrompt && !locked) {
        AlertDialog(
            onDismissRequest = { showBatteryPrompt = false },
            icon = { Icon(Icons.Filled.BatteryChargingFull, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Allow background running?") },
            text = { Text("Without this, Android stops MultiWA in the background and messages arrive late. Tap Allow, then choose Allow / Unrestricted on the next screen. You can also do this anytime in Settings -> Background running.") },
            confirmButton = {
                TextButton(onClick = {
                    showBatteryPrompt = false
                    try {
                        ctx.startActivity(android.content.Intent(
                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:" + ctx.packageName)))
                    } catch (ignored: Throwable) { }
                }) { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Allow") }
            },
            dismissButton = { TextButton(onClick = { showBatteryPrompt = false }) {
                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text("Not now") } }
        )
    }

}
