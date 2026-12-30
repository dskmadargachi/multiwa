package com.example.messenger

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.shape.RoundedCornerShape as StatusRoundedShape
import androidx.compose.material.icons.filled.DonutLarge
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class StatusItem(
    val id: Int, val mine: Boolean, val sender: String, val title: String, val avatar: String,
    val body: String, val mediaKey: String, val mediaType: String, val mediaMime: String,
    val bg: String, val ts: Long, val state: String
)

private val statusColors = listOf("#075E54", "#128C7E", "#D32F2F", "#6A1B9A", "#1565C0", "#EF6C00")
private val statusTime = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault())

private fun bgColor(hex: String): Color =
    try { Color(android.graphics.Color.parseColor(hex)) } catch (e: Exception) { Color(0xFF075E54) }

private fun parseStatus(j: JSONObject): StatusItem {
    fun s(k: String) = if (j.isNull(k)) "" else j.optString(k, "")
    val sender = s("sender")
    val title = s("name").ifBlank { s("sender_name") }.ifBlank { if (sender.isNotBlank()) "+$sender" else "Contact" }
    return StatusItem(
        j.getInt("id"), j.getString("direction") == "out", sender, title, s("avatar"),
        s("body"), s("media_key"), s("media_type"), s("media_mime"), s("media_name"), j.getLong("created_at"), s("status")
    )
}

// ------------------------------------------------------------------ the Status tab

@Composable
fun StatusScreen(url: String, key: String, account: Int, accountName: String = "",
    accountAvatar: String = "", accountNumber: String = "",
    active: Boolean = true,
    onProfile: (number: String, name: String, avatar: String) -> Unit = { _, _, _ -> }) {
    val scope = rememberCoroutineScope()
    var items by remember(account) { mutableStateOf(listOf<StatusItem>()) }
    var error by remember { mutableStateOf("") }
    var viewing by remember { mutableStateOf<List<List<StatusItem>>?>(null) }
    var viewingStart by remember { mutableIntStateOf(0) }
    var posting by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(account, url, tick, key, active) {
        if (!active || key.isBlank()) return@LaunchedEffect
        while (true) {
            try {
                val arr = withContext(Dispatchers.IO) {
                    JSONObject(call(url, key, "GET", "/api/statuses?account=$account")).getJSONArray("statuses")
                }
                items = List(arr.length()) { parseStatus(arr.getJSONObject(it)) }
                    // v1.58: never show the same status twice, and never
                    // show placeholder/false rows as a status.
                    .filter { it.state != "deleted" && it.body != "Message could not be loaded yet (waiting for WhatsApp to re-send it)" &&
                        (it.body.isNotBlank() || it.mediaKey.isNotBlank()) }
                    // v1.59: local post + WhatsApp echo seconds later are
                    // ONE status even when ids/media keys differ; the
                    // echo with empty media was the black second status.
                    .fold(mutableListOf<StatusItem>()) { kept, it ->
                        if (kept.none { k -> k.body == it.body && k.mediaType == it.mediaType &&
                            kotlin.math.abs(k.ts - it.ts) < 180000 &&
                            (k.mine == it.mine || k.mine || it.mine) }) kept.add(it)
                        kept
                    }
                error = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not load statuses"
            }
            delay(6000)
        }
    }

    val mine = items.filter { it.mine }
    val others = items.filter { !it.mine }.groupBy { it.sender.ifBlank { it.title.ifBlank { "unknown" } } }.values.sortedByDescending { it.last().ts }
    val ctx = LocalContext.current
    var viewedTick by remember { mutableIntStateOf(0) }
    // Viewed is per status item (id + time), expiring after 24h: a
    // sender's NEW status tomorrow must show as recent again (was:
    // sender marked viewed forever).
    val viewedIds = remember(account, viewedTick) {
        val prefs = ctx.getSharedPreferences("cfg", android.content.Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val raw = prefs.getStringSet("viewed_status_items_$account", emptySet()) ?: emptySet()
        val fresh = raw.filter { entry ->
            val ts = entry.substringAfterLast('@').toLongOrNull() ?: 0L
            now - ts < 24 * 3600 * 1000
        }.toSet()
        if (fresh.size != raw.size)
            prefs.edit().putStringSet("viewed_status_items_$account", fresh).apply()
        fresh.map { it.substringBefore('@') }.toSet()
    }
    fun isViewed(list: List<StatusItem>) = list.all { it.id.toString() in viewedIds }
    val recent = others.filter { !isViewed(it) }
    val viewed = others.filter { isViewed(it) }
    fun openStatus(list: List<StatusItem>) {
        // v1.44: viewer gets ALL contact groups (recent then viewed) so
        // swipe / auto-advance moves to the NEXT CONTACT, WhatsApp-style.
        val groups = recent + viewed
        viewingStart = groups.indexOf(list).coerceAtLeast(0)
        viewing = groups.ifEmpty { listOf(list) }
        // Viewed is marked per item as it is actually shown (viewer), not
        // for the whole sender on open.
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(
                    Modifier.fillMaxWidth().clickable { if (mine.isNotEmpty()) { viewingStart = 0; viewing = listOf(mine) } else posting = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        Box(Modifier.border(2.5.dp, if (mine.isEmpty()) MaterialTheme.colorScheme.outlineVariant else WaGreen, CircleShape).padding(3.dp)) {
                            Avatar(accountNumber.ifBlank { accountName }, accountAvatar, url, key, size = 50.dp,
                                initials = initialsOf(accountName.ifBlank { "My status" }))
                        }
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(22.dp).clip(CircleShape)
                                .background(WaGreen)
                                .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Add status",
                                tint = Color(0xFF002109), modifier = Modifier.size(14.dp))
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text("My status", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (mine.isEmpty()) "Tap to add status update"
                            else "${mine.size} update" + (if (mine.size > 1) "s" else "") + " - " + statusTime.format(Date(mine.last().ts)) +
                                (if (mine.last().state == "pending" || mine.last().state == "sending") " (sending)" else "") +
                                (if (mine.last().state == "failed") " (failed)" else ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(start = 86.dp, end = 16.dp))
                Text(
                    "Recent updates", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
                if (error.isNotEmpty()) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
            if (others.isEmpty()) {
                item {
                    EmptyState(Icons.Filled.DonutLarge, "No status updates yet",
                        "Status updates from your contacts appear here for 24 hours.",
                        modifier = Modifier.fillMaxWidth())
                }
            }
            items(recent, key = { "r" + it.first().sender + "|" + it.first().title }) { list ->
                Box(Modifier.animateItem()) { StatusRow(list, url, key, viewed = false, onProfile = onProfile) { openStatus(list) } }
            }
            if (viewed.isNotEmpty()) {
                item {
                    Text("Viewed updates", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                }
                items(viewed, key = { "v" + it.first().sender + "|" + it.first().title }) { list ->
                    Box(Modifier.animateItem()) { StatusRow(list, url, key, viewed = true, onProfile = onProfile) { openStatus(list) } }
                }
            }
        }
        // v1.58: ONE status button (edit + camera both opened the same
        // dialog - duplicate). The dialog itself offers text and photo.
        Box(Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            GreenFab(Icons.Filled.Add, "Add status", onClick = { posting = true })
        }
    }

    val deleteStatus: (StatusItem) -> Unit = { item ->
        scope.launch {
            try {
                withContext(Dispatchers.IO) { call(url, key, "POST", "/api/messages/delete", JSONObject().put("id", item.id)) }
                viewing = null; tick++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not delete"
            }
        }
    }
    viewing?.let { groups ->
        StatusViewerDialog(groups, viewingStart, url, key, account,
            onDelete = if (groups.firstOrNull()?.firstOrNull()?.mine == true) deleteStatus else null,
            onClose = { viewing = null; viewedTick++ },
            onProfile = { num, name, av -> viewing = null; onProfile(num, name, av) })
    }
    if (posting) PostStatusDialog(url, key, account, onDone = { posting = false; tick++ }, onClose = { posting = false })
}

@Composable
private fun StatusRow(list: List<StatusItem>, url: String, key: String, viewed: Boolean,
    onProfile: (String, String, String) -> Unit = { _, _, _ -> }, onClick: () -> Unit) {
    val first = list.last()
    Row(
        Modifier.fillMaxWidth()
            .a11yButton("Status from " + first.title + ", ${list.size} update" +
                (if (list.size > 1) "s" else "") + if (viewed) ", viewed" else ", not viewed")
            .clickable { onClick() }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.border(2.5.dp, if (viewed) MaterialTheme.colorScheme.outlineVariant else WaGreen, CircleShape).padding(3.dp)) {
            Avatar(first.sender, first.avatar, url, key, 48.dp, initials = initialsOf(first.title.removePrefix("+")),
                onClick = if (!first.mine && first.sender.isNotBlank())
                    ({ onProfile(first.sender, first.title, first.avatar) }) else null)
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(first.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${list.size} update" + (if (list.size > 1) "s" else "") + " - " + statusTime.format(Date(first.ts)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant,
        modifier = Modifier.padding(start = 86.dp, end = 16.dp))
}


// ------------------------------------------------------------------ viewer (story style)

@Composable
fun StatusViewerDialog(groups: List<List<StatusItem>>, startGroup: Int = 0, url: String, key: String, account: Int = 0, onDelete: ((StatusItem) -> Unit)?, onClose: () -> Unit,
    onProfile: (String, String, String) -> Unit = { _, _, _ -> }) {
    var groupIndex by remember { mutableIntStateOf(startGroup.coerceIn(0, (groups.size - 1).coerceAtLeast(0))) }
    val list = groups[groupIndex.coerceIn(0, groups.size - 1)]
    var index by remember { mutableIntStateOf(0) }
    var playSession by remember { mutableIntStateOf(0) }
    val item = list[index.coerceIn(0, list.size - 1)]
    // Next/prev cross contact boundaries (owner order): finishing one
    // contact's statuses flows into the next contact, swipe included.
    fun next() { playSession++
        if (index < list.size - 1) index++
        else if (groupIndex < groups.size - 1) { groupIndex++; index = 0 }
        else onClose()
    }
    fun prev() { playSession++
        if (index > 0) index--
        else if (groupIndex > 0) {
            val target = groupIndex - 1
            index = (groups[target].size - 1).coerceAtLeast(0)
            groupIndex = target
        }
    }
    fun nextContact() { if (groupIndex < groups.size - 1) { groupIndex++; index = 0 } else onClose() }
    fun prevContact() { if (groupIndex > 0) { groupIndex--; index = 0 } }

    // Photos/text stay 5s; video moves on when it ends. Auto-advance
    // pauses while a reply is being typed so the text is not lost.
    var replyDraft by remember(item.sender) { mutableStateOf("") }
    var contentReady by remember(item.id, playSession) { mutableStateOf(item.mediaKey.isEmpty()) }
    val viewerCtx = LocalContext.current
    LaunchedEffect(item.id) {
        if (!item.mine && account != 0) {
            val prefs = viewerCtx.getSharedPreferences("cfg", android.content.Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val set = (prefs.getStringSet("viewed_status_items_$account", emptySet()) ?: emptySet()) +
                "${item.id}@$now"
            prefs.edit().putStringSet("viewed_status_items_$account", set).apply()
        }
    }
    // Keyed by item.id: crossing to the next contact at the same index
    // must start a fresh timer. Starts only once content is on screen,
    // pauses while replying or while media is loading/failed.
    LaunchedEffect(item.id, playSession, replyDraft.isBlank(), contentReady) {
        if (item.mediaType != "video" && replyDraft.isBlank() && contentReady) {
            delay(5000)
            next()
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(Modifier.fillMaxSize().background(if (item.mediaKey.isEmpty()) bgColor(item.bg) else Color.Black)
            .pointerInput(groupIndex) {
                var drag = 0f
                detectHorizontalDragGestures(
                    onDragStart = { drag = 0f },
                    onHorizontalDrag = { _, amount -> drag += amount },
                    onDragEnd = {
                        // Swipe left = next contact, right = previous contact.
                        if (drag < -90f) nextContact() else if (drag > 90f) prevContact()
                    }
                )
            }) {
            val currentItemId by rememberUpdatedState(item.id)
            // key(playSession): back/replay creates a FRESH player and
            // timer instead of reusing the finished VideoView (which
            // stayed black/paused at the end).
            androidx.compose.runtime.key(item.id, playSession) {
                StatusContent(item, url, key, onDone = { next() },
                    onReady = { id -> if (id == currentItemId) contentReady = true })
            }

            val none = remember { MutableInteractionSource() }
            Row(Modifier.fillMaxWidth().fillMaxHeight(0.78f)) {
                Box(Modifier.weight(1f).fillMaxHeight().clickable(interactionSource = none, indication = null) { prev() })
                Box(Modifier.weight(2f).fillMaxHeight().clickable(interactionSource = none, indication = null) { next() })
            }

            Column(Modifier.statusBarsPadding().padding(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    list.indices.forEach { i ->
                        Box(
                            Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp))
                                .background(if (i <= index) Color.White else Color.White.copy(alpha = 0.35f))
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White) }
                    Avatar(item.sender.ifBlank { item.title }, item.avatar, url, key, 40.dp, initials = initialsOf(item.title.removePrefix("+")),
                        onClick = if (!item.mine && item.sender.isNotBlank())
                            ({ onProfile(item.sender, item.title, item.avatar) }) else null)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (item.mine) "My status" else item.title, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(statusTime.format(Date(item.ts)), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium)
                    }
                    if (item.mediaKey.isNotEmpty()) {
                        val dlCtx = LocalContext.current
                        val dlScope = rememberCoroutineScope()
                        var savedStatus by remember(item.mediaKey) { mutableStateOf(false) }
                        IconButton(onClick = {
                            dlScope.launch {
                                try {
                                    val bytes = withContext(Dispatchers.IO) { callBytes(url, key, "/api/media/" + item.mediaKey) }
                                    withContext(Dispatchers.IO) {
                                        val video = item.mediaType == "video"
                                        val ext = if (video) "mp4" else "jpg"
                                        val mime = item.mediaMime.ifBlank { if (video) "video/mp4" else "image/jpeg" }
                                        val name = "multiwa_status_" + System.currentTimeMillis() + "." + ext
                                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                                            val values = android.content.ContentValues().apply {
                                                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                                                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
                                                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                                                    if (video) "Movies/MultiWA" else "Pictures/MultiWA")
                                            }
                                            val collection = if (video)
                                                android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                                                else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                                            val uri = dlCtx.contentResolver.insert(collection, values)
                                                ?: throw Exception("save failed")
                                            (dlCtx.contentResolver.openOutputStream(uri)
                                                ?: throw Exception("save failed")).use { it.write(bytes) }
                                        } else {
                                            openFileBytes(dlCtx, bytes, name, mime)
                                        }
                                    }
                                    savedStatus = true
                                    android.widget.Toast.makeText(dlCtx, "Status saved to gallery", android.widget.Toast.LENGTH_SHORT).show()
                                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                                    android.widget.Toast.makeText(dlCtx, "Could not save status", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) { Icon(if (savedStatus) Icons.Filled.CheckCircle else Icons.Filled.Download, contentDescription = if (savedStatus) "Status saved" else "Download status", tint = Color.White) }
                    }
                    if (onDelete != null) {
                        IconButton(onClick = { onDelete(item) }) { Icon(Icons.Filled.Delete, contentDescription = "Delete status", tint = Color.White) }
                    }
                }
            }
            if (!item.mine && item.sender.isNotBlank() && account != 0) {
                var reply by remember(item.sender) { mutableStateOf(replyDraft) }
                var sent by remember(item.id) { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .navigationBarsPadding().padding(12.dp), // v1.58: no imePadding - dialog resize already lifts it (was jumping up double)
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        reply, { reply = it; replyDraft = it }, singleLine = true,
                        placeholder = { Text(if (sent) "Reply sent" else "Reply to status…", color = Color.White.copy(alpha = 0.7f)) },
                        shape = StatusRoundedShape(999.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.Black.copy(alpha = 0.45f),
                            unfocusedContainerColor = Color.Black.copy(alpha = 0.45f),
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedBorderColor = Color.White.copy(alpha = 0.5f),
                            unfocusedBorderColor = Color.White.copy(alpha = 0.5f),
                            cursorColor = Color.White
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        Modifier.size(52.dp).clip(CircleShape).background(WaGreen)
                            .clickable(enabled = reply.isNotBlank()) {
                                val text = reply; reply = ""; replyDraft = ""
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            call(url, key, "POST", "/api/messages",
                                                JSONObject().put("account", account).put("number", item.sender).put("message", text))
                                        }
                                        sent = true
                                    } catch (e: CancellationException) { throw e } catch (e: Exception) { reply = text; replyDraft = text }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send reply",
                            tint = Color(0xFF002109), modifier = Modifier.size(24.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusContent(item: StatusItem, url: String, key: String, onDone: () -> Unit,
    onReady: (Int) -> Unit = {}) {
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        when {
            item.mediaKey.isEmpty() -> {
                Box(Modifier.align(Alignment.Center).padding(32.dp)) {
                    LinkifiedText(item.body, onOpenChat = {}, textColor = Color.White,
                        fontSize = 26.sp, textAlign = TextAlign.Center,
                        linkColorOverride = Color(0xFF8FE3B0))
                }
            }
            item.mediaType == "video" -> {
                var file by remember(item.mediaKey) { mutableStateOf<File?>(null) }
                var failed by remember(item.mediaKey) { mutableStateOf(false) }
                var attempt by remember(item.mediaKey) { mutableIntStateOf(0) }
                var loadPct by remember(item.mediaKey) { mutableIntStateOf(0) }
                LaunchedEffect(item.mediaKey, attempt) {
                    failed = false; loadPct = 0
                    try {
                        file = downloadToCache(ctx, url, key, item.mediaKey, "mp4") { loadPct = it }
                        onReady(item.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (attempt == 0) attempt = 1 else failed = true
                    }
                }
                val f = file
                if (f != null && !failed) VideoSurface(f, Modifier.fillMaxSize(), controls = false, onDone = onDone, onError = {
                    // a corrupt/partial cache file would fail forever: drop it and fetch once more
                    try { f.delete() } catch (e: Exception) { }
                    file = null
                    if (attempt == 0) attempt = 1 else failed = true
                })
                else if (failed) Text("This status video expired or could not be loaded", color = Color.White, modifier = Modifier.align(Alignment.Center))
                else MediaLoading("Loading status", loadPct, Modifier.align(Alignment.Center))
            }
            else -> {
                var bmp by remember(item.mediaKey) { mutableStateOf<Bitmap?>(null) }
                var loadPct by remember(item.mediaKey) { mutableIntStateOf(0) }
                var failed by remember(item.mediaKey) { mutableStateOf(false) }
                var attempt by remember(item.mediaKey) { mutableIntStateOf(0) }
                LaunchedEffect(item.mediaKey, attempt) {
                    failed = false; loadPct = 0
                    try {
                        val b = withContext(Dispatchers.IO) { decodeScaled(callBytesProgress(url, key, "/api/media/" + item.mediaKey) { loadPct = it }, 1600) }
                        if (b != null) { bmp = b; onReady(item.id) } else failed = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed = true
                    }
                }
                val b = bmp
                if (b != null) Image(b.asImageBitmap(),
                    contentDescription = "Status photo from " + item.title +
                        (if (item.body.isNotBlank()) ". Caption: " + item.body else ""),
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                else if (failed) Text("Photo unavailable", color = Color.White, modifier = Modifier.align(Alignment.Center))
                else MediaLoading("Loading status", loadPct, Modifier.align(Alignment.Center))
            }
        }
        if (item.mediaKey.isNotEmpty() && item.body.isNotBlank()) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.5f)).padding(16.dp),
                contentAlignment = Alignment.Center) {
                LinkifiedText(item.body, onOpenChat = {}, textColor = Color.White,
                    textAlign = TextAlign.Center, linkColorOverride = Color(0xFF8FE3B0))
            }
        }
    }
}

// ------------------------------------------------------------------ posting

@Composable
fun PostStatusDialog(url: String, key: String, account: Int, onDone: () -> Unit, onClose: () -> Unit) {
    // v1.61 WhatsApp-style status composer: full-screen preview,
    // caption bar at the bottom, audience chip, round send button.
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var bg by remember { mutableStateOf(statusColors[0]) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var previewUri by remember { mutableStateOf<Uri?>(null) }
    var previewBmp by remember { mutableStateOf<Bitmap?>(null) }

    fun post() {
        val uri = previewUri
        scope.launch {
            busy = true; err = ""
            try {
                withContext(Dispatchers.IO) {
                    val body = JSONObject().put("account", account).put("text", text)
                    if (uri != null) {
                        val bytes = readUriCapped(ctx, uri, 20L * 1024 * 1024)
                        val mime = ctx.contentResolver.getType(uri) ?: "image/jpeg"
                        val video = mime.startsWith("video")
                        val mkey = uploadBytes(url, key, if (video) "status.mp4" else "status.jpg", mime, bytes)
                        body.put("media_key", mkey).put("media_type", if (video) "video" else "image").put("media_mime", mime)
                    } else {
                        body.put("bg", bg)
                    }
                    call(url, key, "POST", "/api/status/post", body)
                }
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                err = e.message ?: "Could not post"; busy = false
            }
        }
    }
    fun picked(uri: Uri?) {
        if (uri != null) {
            previewUri = uri; previewBmp = null; err = ""
            scope.launch {
                try {
                    previewBmp = withContext(Dispatchers.IO) {
                        decodeScaled(readUriCapped(ctx, uri, 20L * 1024 * 1024), 900)
                    }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.message ?: "File could not be read" }
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked(it) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) picked(cameraUri)
    }

    Dialog(onDismissRequest = { if (!busy) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            // Preview area
            val bmp = previewBmp
            if (previewUri != null && bmp != null) {
                Image(bmp.asImageBitmap(), contentDescription = "Status preview",
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            } else if (previewUri != null) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.DonutLarge, contentDescription = null, tint = Color.White,
                        modifier = Modifier.size(44.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("Video selected", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Text("Add a caption below, then send.", color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Box(Modifier.fillMaxSize().background(bgColor(bg)), contentAlignment = Alignment.Center) {
                    OutlinedTextField(
                        text, { text = it }, placeholder = {
                            Text("Type a status", color = Color.White.copy(alpha = 0.7f),
                                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        },
                        textStyle = MaterialTheme.typography.headlineMedium.copy(
                            color = Color.White, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent,
                            cursorColor = Color.White),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp)
                    )
                }
            }
            // Top bar
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (!busy) onClose() }) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
                }
                Text("New status", color = Color.White, style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (previewUri != null) IconButton(onClick = { previewUri = null; previewBmp = null }, enabled = !busy) {
                    Icon(Icons.Filled.Delete, contentDescription = "Remove photo or video", tint = Color.White)
                }
            }
            // Bottom: tools, audience, caption + send
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (err.isNotEmpty()) Text(err, color = Color(0xFFFFB4AB), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Camera / Gallery / Text, WhatsApp-style round tools
                    @Composable
                    fun Tool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, act: () -> Unit) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(46.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f))
                                .clickable(enabled = !busy) { act() }, contentAlignment = Alignment.Center) {
                                Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                            Text(label, color = Color.White, fontSize = 11.sp)
                        }
                    }
                    Tool(Icons.Filled.PhotoCamera, "Camera") {
                        try {
                            val f = File(File(ctx.cacheDir, "shared").apply { mkdirs() },
                                "status_" + System.currentTimeMillis() + ".jpg")
                            val u = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                            cameraUri = u; camera.launch(u)
                        } catch (e: Exception) { err = "Camera could not open on this phone." }
                    }
                    Tool(Icons.Filled.AddPhotoAlternate, "Gallery") {
                        try { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
                        catch (e: Exception) { err = "Gallery could not open." }
                    }
                    Tool(Icons.Filled.DonutLarge, "Text") { previewUri = null; previewBmp = null }
                    Spacer(Modifier.weight(1f))
                    if (previewUri == null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            statusColors.forEach { c ->
                                Box(Modifier.size(28.dp).clip(CircleShape).background(bgColor(c))
                                    .border(if (c == bg) 2.5.dp else 1.dp,
                                        if (c == bg) Color.White else Color.White.copy(alpha = 0.4f), CircleShape)
                                    .clickable { bg = c })
                            }
                        }
                    }
                }
                // Audience (follows WhatsApp status privacy, shown tidy)
                Row(Modifier.align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.16f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = WaGreen,
                        modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Status (My contacts)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (previewUri != null) {
                        OutlinedTextField(
                            text, { text = it }, placeholder = { Text("Add a caption…") },
                            maxLines = 3, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                                focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent),
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Text("Visible for 24 hours", color = Color.White.copy(alpha = 0.8f),
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(bottom = 14.dp))
                    }
                    Box(Modifier.size(52.dp).clip(CircleShape)
                        .background(if (!busy && (text.isNotBlank() || previewUri != null)) WaGreen else Color.White.copy(alpha = 0.35f))
                        .clickable(enabled = !busy && (text.isNotBlank() || previewUri != null)) { post() },
                        contentAlignment = Alignment.Center) {
                        if (busy) androidx.compose.material3.CircularProgressIndicator(
                            Modifier.size(24.dp), color = Color(0xFF002109), strokeWidth = 2.5.dp)
                        else Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Post status",
                            tint = Color(0xFF002109), modifier = Modifier.size(24.dp))
                    }
                }
            }
        }
    }
}
