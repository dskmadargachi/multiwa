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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.DonutLarge
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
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
fun StatusScreen(url: String, key: String, account: Int) {
    val scope = rememberCoroutineScope()
    var items by remember(account) { mutableStateOf(listOf<StatusItem>()) }
    var error by remember { mutableStateOf("") }
    var viewing by remember { mutableStateOf<List<StatusItem>?>(null) }
    var posting by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(account, url, tick) {
        while (true) {
            try {
                val arr = withContext(Dispatchers.IO) {
                    JSONObject(call(url, key, "GET", "/api/statuses?account=$account")).getJSONArray("statuses")
                }
                items = List(arr.length()) { parseStatus(arr.getJSONObject(it)) }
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
    val others = items.filter { !it.mine }.groupBy { it.sender }.values.sortedByDescending { it.last().ts }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(
                    Modifier.fillMaxWidth().clickable { if (mine.isNotEmpty()) viewing = mine else posting = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        Box(
                            Modifier.size(56.dp).clip(CircleShape)
                                .background(
                                    if (mine.isEmpty()) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.primaryContainer
                                )
                                .border(2.dp, if (mine.isEmpty()) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.primary, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.DonutLarge, contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                        }
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(22.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Add status",
                                tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text("My status", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (mine.isEmpty()) "Tap to add a status update"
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
            items(others, key = { it.first().sender }) { list ->
                val first = list.last()
                Row(
                    Modifier.fillMaxWidth().clickable { viewing = list }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, CircleShape).padding(3.dp)) {
                        Avatar(first.sender, first.avatar, url, key, 52.dp, initials = first.title.removePrefix("+").take(1).uppercase())
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(first.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${list.size} update" + (if (list.size > 1) "s" else "") + " - " + statusTime.format(Date(first.ts)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(start = 86.dp, end = 16.dp))
            }
        }
        FloatingActionButton(
            onClick = { posting = true },
            containerColor = fabColor(), contentColor = Color.White,
            shape = RoundedCornerShape(19.dp),
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).size(60.dp)
        ) { Icon(Icons.Filled.Edit, contentDescription = "New status", modifier = Modifier.size(26.dp)) }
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
    viewing?.let { list ->
        StatusViewerDialog(list, url, key, onDelete = if (list.first().mine) deleteStatus else null, onClose = { viewing = null })
    }
    if (posting) PostStatusDialog(url, key, account, onDone = { posting = false; tick++ }, onClose = { posting = false })
}

// ------------------------------------------------------------------ viewer (story style)

@Composable
fun StatusViewerDialog(list: List<StatusItem>, url: String, key: String, onDelete: ((StatusItem) -> Unit)?, onClose: () -> Unit) {
    var index by remember { mutableIntStateOf(0) }
    val item = list[index.coerceIn(0, list.size - 1)]
    fun next() { if (index < list.size - 1) index++ else onClose() }
    fun prev() { if (index > 0) index-- }

    // photos and text stay for 5 seconds; a video moves on when it ends
    LaunchedEffect(index) {
        if (item.mediaType != "video") {
            delay(5000)
            next()
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(Modifier.fillMaxSize().background(if (item.mediaKey.isEmpty()) bgColor(item.bg) else Color.Black)) {
            StatusContent(item, url, key, onDone = { next() })

            val none = remember { MutableInteractionSource() }
            Row(Modifier.fillMaxSize()) {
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
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text(if (item.mine) "My status" else item.title, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(statusTime.format(Date(item.ts)), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium)
                    }
                    if (onDelete != null) {
                        IconButton(onClick = { onDelete(item) }) { Icon(Icons.Filled.Delete, contentDescription = "Delete status", tint = Color.White) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusContent(item: StatusItem, url: String, key: String, onDone: () -> Unit) {
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        when {
            item.mediaKey.isEmpty() -> {
                Text(
                    item.body, color = Color.White, fontSize = 26.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp)
                )
            }
            item.mediaType == "video" -> {
                var file by remember(item.mediaKey) { mutableStateOf<File?>(null) }
                var failed by remember(item.mediaKey) { mutableStateOf(false) }
                LaunchedEffect(item.mediaKey) {
                    try {
                        file = downloadToCache(ctx, url, key, item.mediaKey, "mp4")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed = true
                    }
                }
                val f = file
                if (f != null && !failed) VideoSurface(f, Modifier.fillMaxSize(), controls = false, onDone = onDone, onError = { failed = true })
                else Text(if (failed) "Video unavailable" else "Loading...", color = Color.White, modifier = Modifier.align(Alignment.Center))
            }
            else -> {
                var bmp by remember(item.mediaKey) { mutableStateOf<Bitmap?>(null) }
                var failed by remember(item.mediaKey) { mutableStateOf(false) }
                LaunchedEffect(item.mediaKey) {
                    try {
                        val b = withContext(Dispatchers.IO) { decodeScaled(callBytes(url, key, "/api/media/" + item.mediaKey), 1600) }
                        if (b != null) bmp = b else failed = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed = true
                    }
                }
                val b = bmp
                if (b != null) Image(b.asImageBitmap(), contentDescription = "Status photo", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                else Text(if (failed) "Photo unavailable" else "Loading...", color = Color.White, modifier = Modifier.align(Alignment.Center))
            }
        }
        if (item.mediaKey.isNotEmpty() && item.body.isNotBlank()) {
            Text(
                item.body, color = Color.White, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.5f)).padding(16.dp)
            )
        }
    }
}

// ------------------------------------------------------------------ posting

@Composable
fun PostStatusDialog(url: String, key: String, account: Int, onDone: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var bg by remember { mutableStateOf(statusColors[0]) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }

    fun post(uri: Uri?) {
        scope.launch {
            busy = true; err = ""
            try {
                withContext(Dispatchers.IO) {
                    val body = JSONObject().put("account", account).put("text", text)
                    if (uri != null) {
                        val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                        if (bytes.size > 20 * 1024 * 1024) throw Exception("File too large (max 20 MB)")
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

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) post(uri) }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        icon = { Icon(Icons.Filled.DonutLarge, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("New status") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    text, { text = it }, placeholder = { Text("Type a status, or a caption for a photo") },
                    minLines = 3, maxLines = 6, modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    statusColors.forEach { c ->
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(bgColor(c))
                                .border(if (c == bg) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                .clickable { bg = c }
                        )
                    }
                }
                TextButton(
                    onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                    enabled = !busy
                ) { Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add a photo or video instead") }
                if (busy) Text("Posting...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Text(
                    "Your status is shown to people you have chatted with, and lasts 24 hours.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { TextButton(onClick = { post(null) }, enabled = !busy && text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Post") } },
        dismissButton = { TextButton(onClick = onClose, enabled = !busy) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
    )
}
