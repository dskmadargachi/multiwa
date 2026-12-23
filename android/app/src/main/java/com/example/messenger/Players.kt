package com.example.messenger

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.activity.ComponentActivity

/** Downloads a stored file once into the app cache and returns it (the Worker decrypts it for us). */
suspend fun downloadToCache(ctx: Context, url: String, key: String, mediaKey: String, ext: String, force: Boolean = false,
    onProgress: (Int) -> Unit = {}): File =
    withContext(Dispatchers.IO) {
        val safeKey = mediaKey.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val safeExt = ext.replace(Regex("[^A-Za-z0-9]"), "").ifEmpty { "bin" }
        val f = File(ctx.cacheDir, "media_$safeKey.$safeExt")
        if (force) { try { f.delete() } catch (e: Exception) { } }
        if (!f.exists() || f.length() < 1024L) {
            val bytes = callBytesProgress(url, key, "/api/media/$mediaKey", onProgress)
            if (bytes.size < 1024) throw Exception("media file too small (${bytes.size} bytes)")
            // Unique tmp per download: concurrent same-media downloads must
            // not race on one .tmp file.
            val tmp = File(ctx.cacheDir,
                "media_$safeKey." + System.nanoTime() + ".tmp")
            try {
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(f)) {
                    if (!f.exists() || f.length() < 1024L) f.writeBytes(bytes)
                    tmp.delete()
                }
            } finally { try { if (tmp.exists()) tmp.delete() } catch (e: Exception) { } }
        } else onProgress(100)
        f
    }

/** Cache hygiene: old shared/camera/media files must not grow forever.
 * Deletes files older than 7 days and caps downloaded-media cache at
 * ~150 MB (oldest first). Update APKs are left to the updater. */
fun pruneCaches(ctx: Context) {
    try {
        val now = System.currentTimeMillis()
        val week = 7L * 24 * 3600 * 1000
        fun pruneDir(dir: File, keep: (File) -> Boolean) {
            dir.listFiles()?.forEach { f ->
                if (f.isFile && !keep(f) && now - f.lastModified() > week)
                    try { f.delete() } catch (e: Exception) { }
            }
        }
        pruneDir(ctx.cacheDir) { it.name.endsWith(".apk") }
        pruneDir(File(ctx.cacheDir, "shared")) { false }
        // Partial update downloads older than a day are dead weight.
        File(ctx.cacheDir, "updates").listFiles()?.forEach { f ->
            if (f.name.endsWith(".part") && now - f.lastModified() > 24L * 3600 * 1000)
                try { f.delete() } catch (e: Exception) { }
        }
        val media = ctx.cacheDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("media_") }
            ?.sortedBy { it.lastModified() } ?: emptyList()
        var total = media.sumOf { it.length() }
        val cap = 150L * 1024 * 1024
        for (f in media) {
            if (total <= cap) break
            val len = f.length()
            if (try { f.delete() } catch (e: Exception) { false }) total -= len
        }
    } catch (e: Exception) { }
}

/** Loading state with real % (never a blank/black screen after a tap). */
@Composable
fun MediaLoading(label: String, pct: Int, modifier: Modifier = Modifier) {
    Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (pct in 0..99) {
            CircularProgressIndicator(progress = { pct / 100f }, color = Color.White,
                trackColor = Color.White.copy(alpha = 0.25f), modifier = Modifier.size(56.dp), strokeWidth = 5.dp)
            Spacer(Modifier.height(12.dp))
            Text("$label $pct%", color = Color.White, fontWeight = FontWeight.SemiBold)
        } else {
            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(48.dp), strokeWidth = 4.dp)
            Spacer(Modifier.height(12.dp))
            Text(label, color = Color.White)
        }
    }
}

/**
 * Ask the on-phone server to re-download this message's media from WhatsApp
 * (Baileys, with re-upload request) when the local file is missing. Returns
 * the new media key, or null when no re-download info was stored (old
 * messages) or WhatsApp no longer has the file. Polls the command result.
 */
suspend fun refetchMedia(url: String, key: String, messageId: Int): String? {
    if (messageId <= 0) return null
    return withContext(Dispatchers.IO) {
        try {
            val start = org.json.JSONObject(call(url, key, "POST", "/api/media/refetch",
                org.json.JSONObject().put("message_id", messageId)))
            start.optString("media_key").ifEmpty { null }?.let { return@withContext it }
            val cmdId = start.optInt("command_id", 0)
            if (cmdId <= 0) return@withContext null
            repeat(30) {
                delay(2000)
                val r = org.json.JSONObject(call(url, key, "GET", "/api/commands/$cmdId"))
                when (r.optString("status")) {
                    "done" -> return@withContext r.optJSONObject("result")?.optString("media_key")?.ifEmpty { null }
                    "failed" -> return@withContext null
                }
            }
            null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }
}

fun fmtMs(ms: Int): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

private fun extFor(mime: String, fallback: String): String = when {
    mime.contains("ogg") || mime.contains("opus") -> "ogg"
    mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> if (fallback == "mp4") "mp4" else "m4a"
    mime.contains("mpeg") && mime.startsWith("audio") -> "mp3"
    mime.contains("webm") -> "webm"
    mime.contains("quicktime") -> "mov"
    mime.contains("x-matroska") -> "mkv"
    mime.contains("3gpp") -> "3gp"
    else -> fallback
}

// ---------------------------------------------------------------- image viewer

@Composable
fun ImageViewerDialog(mediaKey: String, url: String, key: String,
    title: String = "", subtitle: String = "", caption: String = "",
    onForward: () -> Unit = {}, onDelete: () -> Unit = {}, fallback: Bitmap? = null,
    messageId: Int = 0, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var bmp by remember(mediaKey) { mutableStateOf<Bitmap?>(null) }
    var bytes by remember(mediaKey) { mutableStateOf<ByteArray?>(null) }
    var failed by remember(mediaKey) { mutableStateOf(false) }
    var attempt by remember(mediaKey) { mutableIntStateOf(0) }
    var saved by remember(mediaKey) { mutableStateOf(false) }
    var loadPct by remember(mediaKey) { mutableIntStateOf(0) }
    var scale by remember(mediaKey) { mutableFloatStateOf(1f) }
    var offset by remember(mediaKey) { mutableStateOf(Offset.Zero) }

    // ROOT CAUSE of "Could not load the full photo" (2026-12-22): this load
    // ran callBytes() directly in LaunchedEffect = main thread, so Android
    // threw NetworkOnMainThreadException every time, even though the photo
    // file was on the phone (the chat thumbnail, loaded on IO, showed fine).
    // Load on IO with retries; if the local file is really gone, ask Baileys
    // to re-download it from WhatsApp before giving up.
    LaunchedEffect(mediaKey, attempt) {
        failed = false; loadPct = 0
        var mk = mediaKey
        for (tryNo in 0..2) {
            try {
                val b = withContext(Dispatchers.IO) { callBytesProgress(url, key, "/api/media/$mk") { loadPct = it } }
                val d = withContext(Dispatchers.IO) { decodeScaled(b, 2048) }
                if (d != null) { bytes = b; bmp = d; return@LaunchedEffect }
                throw Exception("photo decode failed")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (tryNo == 1) {
                    // local file missing/corrupt: one Baileys re-download try
                    val fresh = refetchMedia(url, key, messageId)
                    if (fresh != null) mk = fresh
                }
                if (tryNo < 2) delay(800)
            }
        }
        failed = true
    }
    fun save() {
        val b = bytes ?: return
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val name = "multiwa_" + System.currentTimeMillis() + ".jpg"
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        val values = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MultiWA")
                        }
                        val uri = ctx.contentResolver.insert(
                            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                            ?: throw Exception("save failed")
                        (ctx.contentResolver.openOutputStream(uri)
                            ?: throw Exception("save failed")).use { it.write(b) }
                    } else {
                        openFileBytes(ctx, b, name, "image/jpeg")
                    }
                }
                saved = true
            } catch (e: CancellationException) { throw e } catch (e: Exception) { saved = false }
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val b = bmp ?: fallback
            if (b != null) {
                Image(
                    b.asImageBitmap(),
                    contentDescription = "Photo" +
                        (if (title.isNotBlank()) " from $title" else "") +
                        (if (subtitle.isNotBlank()) ", $subtitle" else "") +
                        (if (caption.isNotBlank()) ". Caption: $caption" else ""),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = { scale = 1f; offset = Offset.Zero })
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 6f)
                                offset = if (scale <= 1f) Offset.Zero else offset + pan
                            }
                        }
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y)
                )
            } else {
                Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (failed) Text("This photo could not be loaded. It may have expired on WhatsApp.", color = Color.White)
                    else MediaLoading("Loading photo", loadPct)
                    if (failed) TextButton(onClick = { attempt++ }) { Text("Try again", color = Color.White) }
                }
            }
            // Top bar: back, name + date only. Forward/Save/Delete live once,
            // as labeled buttons in the bottom bar (no duplicate icon set).
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f)).statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text(title.ifBlank { "Photo" }, color = Color.White, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text(subtitle, color = Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // Bottom bar (design): counter, caption, Forward / Save / Delete
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f)).navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                val sizeText = bytes?.let { " · %.1f MB".format(it.size / 1024.0 / 1024.0) } ?: ""
                Text((if (bmp == null && fallback != null) (if (failed) "Showing saved thumbnail - full photo could not be loaded" else "Loading full photo...") else "1 of 1$sizeText") + if (saved) " · Saved to gallery" else "",
                    color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium)
                if (caption.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(caption, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = onForward) {
                        Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Forward", color = Color.White, maxLines = 1, softWrap = false)
                    }
                    TextButton(onClick = { save() }) {
                        Icon(Icons.Filled.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Save", color = Color.White, maxLines = 1, softWrap = false)
                    }
                    TextButton(onClick = onDelete) {
                        Icon(Icons.Filled.Delete, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Delete", color = Color.White, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}


// ---------------------------------------------------------------- gallery

/**
 * Swipe gallery for one chat (Rajesh, 2026-12-22): opening any photo/video
 * lets him slide through every photo and video of that chat, with a
 * counter. Zoomed photo (double-tap) pauses paging so pan works; at normal
 * size swipe moves to the next item. Only the settled video page plays.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaGalleryDialog(items: List<Msg>, startId: Int, url: String, key: String,
    title: String = "", onForward: (Msg) -> Unit = {}, onDelete: (Msg) -> Unit = {},
    onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val start = items.indexOfFirst { it.id == startId }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = start) { items.size }
    var zoomed by remember { mutableStateOf(false) }
    var savedId by remember { mutableIntStateOf(0) }
    LaunchedEffect(pager.settledPage) { zoomed = false }
    val cur = items.getOrNull(pager.currentPage.coerceIn(0, items.lastIndex.coerceAtLeast(0)))
        ?: return

    fun saveCurrent() {
        val m = cur
        scope.launch {
            try {
                var mk = m.mediaKey
                if (mk.isEmpty()) mk = refetchMedia(url, key, m.id) ?: throw Exception("no file")
                val bytes = withContext(Dispatchers.IO) { callBytes(url, key, "/api/media/$mk") }
                val isVideo = m.mediaType == "video"
                withContext(Dispatchers.IO) {
                    val name = "multiwa_" + System.currentTimeMillis() + if (isVideo) ".mp4" else ".jpg"
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        val values = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, if (isVideo) "video/mp4" else "image/jpeg")
                            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, if (isVideo) "Movies/MultiWA" else "Pictures/MultiWA")
                        }
                        val uri = ctx.contentResolver.insert(
                            if (isVideo) android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                            else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                            ?: throw Exception("save failed")
                        (ctx.contentResolver.openOutputStream(uri)
                            ?: throw Exception("save failed")).use { it.write(bytes) }
                    } else {
                        openFileBytes(ctx, bytes, name, if (isVideo) "video/mp4" else "image/jpeg")
                    }
                }
                savedId = m.id
            } catch (e: CancellationException) { throw e } catch (e: Exception) { savedId = -m.id }
        }
    }

    Dialog(onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(state = pager, userScrollEnabled = !zoomed,
                modifier = Modifier.fillMaxSize()) { page ->
                val m = items.getOrNull(page) ?: return@HorizontalPager
                if (m.mediaType == "video") {
                    GalleryVideoPage(m, url, key, active = pager.settledPage == page)
                } else {
                    GalleryImagePage(m, url, key) { z -> if (pager.currentPage == page) zoomed = z }
                }
            }
            // Top bar
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f)).statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text(title.ifBlank { "Media" }, color = Color.White, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(dayLabel(cur.ts) + ", " + timeFmt.format(java.util.Date(cur.ts)),
                        color = Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
                Text("${pager.currentPage + 1} of ${items.size}", color = Color.White,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 10.dp))
            }
            // Prev/next arrows: swipe works, arrows help on video pages too
            if (!zoomed && items.size > 1 && pager.currentPage > 0) {
                IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } },
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 4.dp)
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape)) {
                    Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous", tint = Color.White)
                }
            }
            if (!zoomed && items.size > 1 && pager.currentPage < items.lastIndex) {
                IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape)) {
                    Icon(Icons.Filled.ChevronRight, contentDescription = "Next", tint = Color.White)
                }
            }
            // Bottom bar: counter, caption, Forward / Save / Delete (current item)
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f)).navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("${pager.currentPage + 1} of ${items.size}" +
                    if (savedId == cur.id) " · Saved to gallery"
                    else if (savedId == -cur.id) " · Could not save" else "",
                    color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium)
                if (cur.body.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(cur.body, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = { onForward(cur) }) {
                        Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Forward", color = Color.White, maxLines = 1, softWrap = false)
                    }
                    TextButton(onClick = { saveCurrent() }) {
                        Icon(Icons.Filled.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Save", color = Color.White, maxLines = 1, softWrap = false)
                    }
                    TextButton(onClick = { onDelete(cur) }) {
                        Icon(Icons.Filled.Delete, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Delete", color = Color.White, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryImagePage(m: Msg, url: String, key: String, onZoomed: (Boolean) -> Unit) {
    var bmp by remember(m.id) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(m.id) { mutableStateOf(false) }
    var attempt by remember(m.id) { mutableIntStateOf(0) }
    var loadPct by remember(m.id) { mutableIntStateOf(0) }
    var scale by remember(m.id) { mutableFloatStateOf(1f) }
    var offset by remember(m.id) { mutableStateOf(Offset.Zero) }
    LaunchedEffect(m.id, attempt) {
        failed = false; loadPct = 0
        var mk = m.mediaKey
        if (mk.isEmpty()) mk = refetchMedia(url, key, m.id) ?: ""
        for (tryNo in 0..2) {
            if (mk.isEmpty()) break
            try {
                val b = withContext(Dispatchers.IO) { callBytesProgress(url, key, "/api/media/$mk") { loadPct = it } }
                val d = withContext(Dispatchers.IO) { decodeScaled(b, 2048) }
                if (d != null) { bmp = d; return@LaunchedEffect }
                throw Exception("photo decode failed")
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (tryNo == 1) refetchMedia(url, key, m.id)?.let { mk = it }
                if (tryNo < 2) delay(800)
            }
        }
        failed = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) {
            var mod = Modifier.fillMaxSize()
                .pointerInput(m.id) {
                    detectTapGestures(onDoubleTap = {
                        scale = if (scale > 1f) 1f else 2.5f
                        if (scale <= 1f) offset = Offset.Zero
                        onZoomed(scale > 1f)
                    })
                }
            // Pan/pinch only while zoomed, otherwise it would eat the
            // pager swipe (the old viewer had no pager, so this was free).
            if (scale > 1f) mod = mod.pointerInput(m.id, scale > 1f) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    offset = if (scale <= 1f) Offset.Zero else offset + pan
                    onZoomed(scale > 1f)
                }
            }
            Image(b.asImageBitmap(),
                contentDescription = "Photo" +
                    (if (m.dir == "out") " sent by you" else if (m.senderName.isNotBlank()) " from " + m.senderName else "") +
                    ", " + dayLabel(m.ts) +
                    (if (m.body.isNotBlank()) ". Caption: " + m.body else ""),
                contentScale = ContentScale.Fit,
                modifier = mod.graphicsLayer(scaleX = scale, scaleY = scale,
                    translationX = offset.x, translationY = offset.y))
        } else {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (failed) Text("This photo could not be loaded. It may have expired on WhatsApp.", color = Color.White)
                else MediaLoading("Loading photo", loadPct)
                if (failed) TextButton(onClick = { attempt++ }) { Text("Try again", color = Color.White) }
            }
        }
    }
}

@Composable
private fun GalleryVideoPage(m: Msg, url: String, key: String, active: Boolean) {
    val ctx = LocalContext.current
    var file by remember(m.id) { mutableStateOf<File?>(null) }
    var failed by remember(m.id) { mutableStateOf(false) }
    var attempt by remember(m.id) { mutableIntStateOf(0) }
    var loadPct by remember(m.id) { mutableIntStateOf(0) }
    LaunchedEffect(m.id, attempt, active) {
        if (!active) return@LaunchedEffect
        failed = false; loadPct = 0
        var mk = m.mediaKey
        if (mk.isEmpty()) mk = refetchMedia(url, key, m.id) ?: ""
        for (tryNo in 0..2) {
            if (mk.isEmpty()) break
            try {
                file = downloadToCache(ctx, url, key, mk, extFor(m.mediaMime, "mp4"), force = tryNo > 0) { loadPct = it }
                return@LaunchedEffect
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (tryNo == 1) refetchMedia(url, key, m.id)?.let { mk = it }
                if (tryNo < 2) delay(800)
            }
        }
        failed = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val f = file
        if (active && f != null && !failed) {
            VideoSurface(f, Modifier.fillMaxSize(), controls = true, onError = {
                try { f.delete() } catch (e: Exception) { }
                file = null
                if (attempt == 0) attempt = 1 else failed = true
            })
        } else if (failed) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("This video could not be loaded. It may have expired on WhatsApp.", color = Color.White)
                TextButton(onClick = { file = null; attempt++ }) { Text("Try again", color = Color.White) }
            }
        } else {
            MediaLoading("Loading video", loadPct)
        }
    }
}

// ---------------------------------------------------------------- video

/** A video from a local file. [onDone] is called when it ends, [onError] when it cannot be played. */
@Composable
fun VideoSurface(file: File, modifier: Modifier = Modifier, controls: Boolean = true, onDone: () -> Unit = {}, onError: () -> Unit = {}) {
    var view by remember { mutableStateOf<VideoView?>(null) }
    val surfaceCtx = LocalContext.current
    DisposableEffect(file.absolutePath, surfaceCtx) {
        val activity = surfaceCtx as? ComponentActivity
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE)
                try { if (view?.isPlaying == true) view?.pause() } catch (e: Exception) { }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose {
            activity?.lifecycle?.removeObserver(observer)
            try { view?.stopPlayback() } catch (e: Exception) { }
        }
    }
    // key(file): a new file must create a NEW VideoView. Without it the
    // factory ran once and the next status/gallery video kept playing
    // the previous file.
    androidx.compose.runtime.key(file.absolutePath) {
    AndroidView(
        modifier = modifier,
        factory = { c ->
            val vv = VideoView(c)
            if (controls) {
                val mc = MediaController(c)
                mc.setAnchorView(vv)
                vv.setMediaController(mc)
            }
            vv.setOnPreparedListener { vv.start() }
            vv.setOnCompletionListener { onDone() }
            vv.setOnErrorListener { _, _, _ -> onError(); true }
            vv.setVideoPath(file.absolutePath)
            view = vv
            vv
        }
    )
    }
}

@Composable
fun VideoPlayerDialog(mediaKey: String, mime: String, url: String, key: String,
    messageId: Int = 0, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var file by remember(mediaKey) { mutableStateOf<File?>(null) }
    var failed by remember(mediaKey) { mutableStateOf(false) }
    var attempt by remember(mediaKey) { mutableIntStateOf(0) }
    var loadPct by remember(mediaKey) { mutableIntStateOf(0) }

    // Same care as status video: a corrupt/partial cache file must not fail
    // forever - drop it, fetch fresh; if the local file is gone, one Baileys
    // re-download from WhatsApp; only then show the honest failure + retry.
    LaunchedEffect(mediaKey, attempt) {
        failed = false; loadPct = 0
        var mk = mediaKey
        for (tryNo in 0..2) {
            try {
                file = downloadToCache(ctx, url, key, mk, extFor(mime, "mp4"), force = tryNo > 0) { loadPct = it }
                return@LaunchedEffect
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (tryNo == 1) {
                    val fresh = refetchMedia(url, key, messageId)
                    if (fresh != null) mk = fresh
                }
                if (tryNo < 2) delay(800)
            }
        }
        failed = true
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val f = file
            if (f != null && !failed) {
                VideoSurface(f, Modifier.fillMaxSize(), controls = true, onError = {
                    // corrupt cache / bad codec: one fresh fetch, then honest failure
                    try { f.delete() } catch (e: Exception) { }
                    file = null
                    if (attempt == 0) attempt = 1 else failed = true
                })
            } else if (failed) {
                Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("This video could not be loaded. It may have expired on WhatsApp.", color = Color.White)
                    TextButton(onClick = { file = null; attempt++ }) { Text("Try again", color = Color.White) }
                    if (f != null) {
                        TextButton(onClick = { openFileBytes(ctx, f.readBytes(), f.name, mime.ifEmpty { "video/*" }) }) {
                            Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Open with another app")
                        }
                    }
                }
            } else {
                MediaLoading("Loading video", loadPct, Modifier.align(Alignment.Center))
            }
            IconButton(onClick = onClose, modifier = Modifier.statusBarsPadding().align(Alignment.TopStart)) {
                Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
            }
        }
    }
}

// ---------------------------------------------------------------- audio

// Only one voice note / audio plays at a time: starting one pauses the
// previous (before v1.41 several could play over each other).
object AudioPlayback {
    private var pauseCurrent: (() -> Unit)? = null
    private var currentKey: String = ""
    fun started(key: String, pause: () -> Unit) {
        if (currentKey != key) try { pauseCurrent?.invoke() } catch (e: Exception) { }
        currentKey = key; pauseCurrent = pause
    }
    fun released(key: String) {
        if (currentKey == key) { currentKey = ""; pauseCurrent = null }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AudioPlayer(mediaKey: String, mime: String, isVoice: Boolean, url: String, key: String, onLong: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var player by remember(mediaKey) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(mediaKey) { mutableStateOf(false) }
    var loading by remember(mediaKey) { mutableStateOf(false) }
    var failed by remember(mediaKey) { mutableStateOf(false) }
    var pos by remember(mediaKey) { mutableIntStateOf(0) }
    var dur by remember(mediaKey) { mutableIntStateOf(0) }
    var speed by remember(mediaKey) { mutableFloatStateOf(1f) }
    var cachedFile by remember(mediaKey) { mutableStateOf<File?>(null) }
    var loadPct by remember(mediaKey) { mutableIntStateOf(0) }
    // Same media in two bubbles = two players; identity is per instance.
    val instanceId = remember { java.util.UUID.randomUUID().toString() }

    fun pauseSelf() {
        try { if (player?.isPlaying == true) player?.pause() } catch (e: Exception) { }
        playing = false
    }
    fun applySpeed(mp: MediaPlayer) {
        try {
            mp.playbackParams = mp.playbackParams.setSpeed(speed)
        } catch (e: Exception) { /* some devices refuse while paused */ }
    }
    fun failAndReset() {
        // Release the broken player AND drop the cached file, so the next
        // tap really retries (fresh download) instead of failing forever
        // on the same corrupt cache / dead MediaPlayer.
        try { player?.release() } catch (e: Exception) { }
        player = null; playing = false; loading = false; failed = true
        try { cachedFile?.delete() } catch (e: Exception) { }
        cachedFile = null
        AudioPlayback.released(instanceId)
    }

    DisposableEffect(mediaKey, instanceId) {
        val activity = ctx as? ComponentActivity
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) pauseSelf()
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose {
            activity?.lifecycle?.removeObserver(observer)
            try { player?.release() } catch (e: Exception) { }
            player = null
            AudioPlayback.released(instanceId)
        }
    }
    LaunchedEffect(playing) {
        while (playing) {
            player?.let { pos = try { it.currentPosition } catch (e: Exception) { pos } }
            delay(250)
        }
    }

    fun toggle() {
        val p = player
        if (p != null && !failed) {
            try {
                if (p.isPlaying) { p.pause(); playing = false }
                else {
                    AudioPlayback.started(instanceId) { pauseSelf() }
                    applySpeed(p); p.start(); playing = true
                }
            } catch (e: Exception) { failAndReset() }
            return
        }
        scope.launch {
            loading = true; failed = false
            try {
                val f = downloadToCache(ctx, url, key, mediaKey, extFor(mime, "m4a")) { loadPct = it }
                cachedFile = f
                val mp = MediaPlayer()
                mp.setDataSource(f.absolutePath)
                mp.setOnPreparedListener {
                    dur = it.duration
                    AudioPlayback.started(instanceId) { pauseSelf() }
                    applySpeed(it); it.start(); playing = true; loading = false
                }
                mp.setOnCompletionListener {
                    playing = false; pos = 0
                    try { it.seekTo(0) } catch (e: Exception) { }
                    AudioPlayback.released(instanceId)
                }
                mp.setOnErrorListener { _, _, _ -> failAndReset(); true }
                mp.prepareAsync()
                player = mp
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failAndReset()
            }
        }
    }

    Row(Modifier.widthIn(min = 240.dp).combinedClickable(onClick = {}, onLongClick = onLong), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .background(WaGreen)
                .a11yButton(when {
                    failed -> "Retry playing " + if (isVoice) "voice message" else "audio"
                    playing -> "Pause"
                    else -> "Play " + if (isVoice) "voice message" else "audio"
                })
                .combinedClickable(enabled = !loading, onClick = { toggle() }, onLongClick = onLong),
            contentAlignment = Alignment.Center
        ) {
            if (loading) CircularProgressIndicator(
                progress = { (loadPct.coerceIn(0, 100)) / 100f },
                color = Color(0xFF002109), trackColor = Color(0xFF002109).copy(alpha = 0.25f),
                modifier = Modifier.size(26.dp), strokeWidth = 3.dp)
            else Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Color(0xFF002109), modifier = Modifier.size(25.dp))
        }
        Spacer(Modifier.size(6.dp))
        Column(Modifier.weight(1f)) {
            Slider(
                value = if (dur > 0) pos.toFloat() / dur else 0f,
                onValueChange = { f -> pos = (f * dur).toInt() },
                onValueChangeFinished = {
                    try { player?.seekTo(pos) } catch (e: Exception) { }
                },
                enabled = player != null && dur > 0 && !failed
            )
            Text(
                when {
                    failed -> "Cannot play - tap play to retry"
                    loading -> if (loadPct in 1..99) "Loading $loadPct%" else "Loading..."
                    dur > 0 -> fmtMs(pos) + " / " + fmtMs(dur)
                    else -> if (isVoice) "Voice message" else "Audio"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        // Speed control: 1x -> 1.5x -> 2x -> 1x (shown once loaded).
        if (player != null && !failed) {
            TextButton(
                onClick = {
                    speed = when (speed) { 1f -> 1.5f; 1.5f -> 2f; else -> 1f }
                    player?.let { applySpeed(it) }
                },
                modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
            ) {
                Text(when (speed) { 1f -> "1x"; 1.5f -> "1.5x"; else -> "2x" },
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            }
        }
    }
}
