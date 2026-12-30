package com.example.messenger

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TimerOff
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// Stitch design (v1.14): shared pieces so every screen matches the design
// element-for-element: teal/dark header 64dp, account pill on every screen,
// 16dp page margin, 12dp cards, pill search/buttons, green FAB/badges.

fun initialsOf(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> "M"
        parts.size == 1 -> parts[0].take(2).uppercase()
        else -> (parts[0].take(1) + parts[1].take(1)).uppercase()
    }
}

fun maskNumber(number: String): String {
    val d = number.filter { it.isDigit() }
    return if (d.length >= 7) "+${d.take(2)} ••••• ${d.takeLast(3)}" else ""
}

fun prettyNumber(number: String): String {
    val d = number.filter { it.isDigit() }
    return if (d.length == 12 && d.startsWith("91")) "+91 " + d.substring(2, 7) + " " + d.substring(7)
    else if (d.isEmpty()) "" else "+$d"
}

@Composable
fun DesignHeader(
    title: String,
    subtitle: String = "",
    accountName: String = "",
    onAccount: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    forumIcon: Boolean = false,
    accountAvatar: String = "", accountUrl: String = "", accountKey: String = "", accountNumber: String = "",
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        Modifier.fillMaxWidth().background(topBarColor()).statusBarsPadding()
            .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = topBarText())
            }
            Spacer(Modifier.width(4.dp))
        }
        if (forumIcon) {
            // Same launcher-icon tile: deep teal + white/mint M.
            Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF063E36)),
                contentAlignment = Alignment.Center) { BrandMark(32.dp) }
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = topBarTitle(), style = MaterialTheme.typography.titleLarge, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, color = topBarText().copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (accountName.isNotEmpty() && onAccount != null) {
            AccountPill(accountName, avatarKey = accountAvatar, url = accountUrl, key = accountKey, number = accountNumber, onClick = onAccount)
            Spacer(Modifier.width(4.dp))
        }
        actions()
    }
}

@Composable
fun SearchPill(value: String, onValue: (String) -> Unit, placeholder: String = "Search") {
    // v1.62: custom pill. The old 46dp OutlinedTextField clipped the
    // placeholder/text vertically (owner screenshot). Fixed 48dp row,
    // text vertically centred with full line height, nothing clipped.
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .height(48.dp).clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Search, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(placeholder,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 15.sp, lineHeight = 20.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = value, onValueChange = onValue, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp, lineHeight = 20.sp),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) IconButton(onClick = { onValue("") },
            modifier = Modifier.size(38.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "Clear search",
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
        }
    }
}

@Composable
fun UnreadBadge(count: Int) {
    if (count <= 0) return
    Box(
        Modifier.defaultMinSize(minWidth = 20.dp, minHeight = 20.dp).clip(CircleShape)
            .background(WaGreen).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(if (count > 99) "99+" else count.toString(), color = Color(0xFF002109),
            fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun GreenFab(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.92f else 1f,
        androidx.compose.animation.core.tween(120), label = "fabPress")
    FloatingActionButton(
        onClick = onClick, interactionSource = interaction, containerColor = WaGreen, contentColor = Color(0xFF002109),
        shape = RoundedCornerShape(16.dp), modifier = modifier.size(52.dp).graphicsLayer { scaleX = scale; scaleY = scale }
    ) { Icon(icon, contentDescription = label, modifier = Modifier.size(24.dp)) }
}

// ---------------------------------------------------------------- Privacy
@Composable
fun PrivacyScreen(
    account: Acc,
    onToggle: (String, Boolean) -> Unit,
    onAccount: () -> Unit,
    onBack: () -> Unit,
    url: String = "", key: String = ""
) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            DesignHeader("Privacy", accountName = account.name, onAccount = onAccount, onBack = onBack, accountAvatar = account.avatar, accountUrl = url, accountKey = key, accountNumber = account.number)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (account.privacyError.isNotEmpty()) {
                    Surface(color = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.VisibilityOff, contentDescription = null,
                                tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(10.dp))
                            Text(account.privacyError, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Text("Privacy controls apply to the active account (${account.name}).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                val rows = listOf(
                    Triple("Hide online", "Others will not see when you are online", account.hideOnline to "hide_online"),
                    Triple("Hide last seen", "Prevent contacts from seeing your last active time", account.hideLastSeen to "hide_last_seen"),
                    Triple("Hide read receipts (blue tick)", "Others will not see blue ticks when you read messages", (!account.readReceipts) to "hide_read"),
                    Triple("Hide double tick", "Show only a single tick until you reply", account.hideDoubleTick to "hide_double_tick"),
                    Triple("Keep deleted messages", "Save messages permanently even after the sender deletes them", account.keepDeleted to "keep_deleted"),
                    Triple("Keep view-once media", "Keep view-once photos and videos permanently with a Kept badge", account.keepViewOnce to "keep_view_once")
                )
                val rowIcons = listOf(
                    Icons.Filled.VisibilityOff, Icons.Filled.Schedule, Icons.Filled.DoneAll,
                    Icons.Filled.Done, Icons.Filled.DeleteSweep, Icons.Filled.Bookmark
                )
                // Optimistic switches: flip instantly, server confirms
                // on the next poll (a failed apply shows the error above
                // and the switch returns to the real value).
                var optimistic by remember(account.id) { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
                rows.forEachIndexed { idx, (title, sub, state) ->
                    val shown = optimistic[state.second] ?: state.first
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(rowIcons[idx], contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(sub, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(checked = shown, modifier = Modifier.graphicsLayer { scaleX = 0.85f; scaleY = 0.85f }, onCheckedChange = { v ->
                            optimistic = optimistic + (state.second to v)
                            if (state.second == "hide_read") onToggle("read_receipts", !v)
                            else onToggle(state.second, v)
                        })
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 32.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text("Hide read receipts and Hide double tick are linked: hiding read receipts " +
                    "also stops blue ticks, and WhatsApp may still show delivered (double) ticks " +
                    "from your main phone. Hide double tick works from this app; your main " +
                    "WhatsApp phone can still show the double tick.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ---------------------------------------------------------------- Engine Log
@Composable
fun LogScreen(statusText: String, accountName: String, onAccount: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var refresh by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    val logText = remember(refresh) {
        "MultiWA v" + currentVersion(ctx).second + "\n" + statusText + "\n\n" + LogUtil.logTail(ctx)
    }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            DesignHeader("Engine Log", accountName = accountName, onAccount = onAccount, onBack = onBack)
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { try { clipboard.setText(AnnotatedString(logText)); copied = true } catch (e: Exception) { } },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109))) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text(if (copied) "Copied" else "Copy Log", maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = { refresh++; copied = false }, shape = RoundedCornerShape(999.dp)) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("Refresh", maxLines = 1, softWrap = false)
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp).padding(bottom = 16.dp)
            ) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(logText, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp,
                        modifier = Modifier.padding(12.dp).verticalScroll(rememberScrollState()))
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Contact info
@Composable
fun ContactInfoScreen(
    url: String, key: String, account: Int, accountName: String,
    number: String, name: String, avatar: String, msgs: List<Msg>,
    onAccount: () -> Unit, onBack: () -> Unit, onMessage: () -> Unit, onSearch: () -> Unit,
    onBlock: (Boolean) -> Unit, onDisappearing: (Int) -> Unit
) {
    var avatarKey by remember(number) { mutableStateOf(avatar) }
    var about by remember(number) { mutableStateOf("") }
    var aboutLoaded by remember(number) { mutableStateOf(false) }
    var showDisappearing by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    var showMediaGrid by remember { mutableStateOf(false) }
    var serverMedia by remember(number) { mutableStateOf<List<Msg>?>(null) }
    var mediaCount by remember(number) { mutableIntStateOf(-1) }
    var isBlocked by remember(number) { mutableStateOf<Boolean?>(null) }
    var presence by remember(number) { mutableStateOf("unknown") }
    var lastSeen by remember(number) { mutableStateOf(0L) }
    LaunchedEffect(number) {
        while (true) {
            try {
                val pj = withContext(Dispatchers.IO) {
                    JSONObject(call(url, key, "GET", "/api/presence?account=$account&number=$number"))
                }
                presence = pj.optString("state", "unknown")
                lastSeen = if (pj.isNull("last_seen")) 0L else pj.optLong("last_seen", 0L)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { /* presence is best-effort */ }
            kotlinx.coroutines.delay(10000)
        }
    }
    val media = serverMedia ?: msgs.filter { it.mediaKey.isNotEmpty() }
    LaunchedEffect(number) {
        try {
            val j = withContext(Dispatchers.IO) {
                JSONObject(call(url, key, "GET", "/api/chat/media?account=$account&number=$number"))
            }
            mediaCount = j.optInt("count", 0)
            val a = j.optJSONArray("messages")
            if (a != null) serverMedia = List(a.length()) { parseMsg(a.getJSONObject(it)) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { /* fall back to loaded msgs */ }
        try {
            val r = runCommand(url, key, account, "blocklist")
            val a = r.optJSONArray("numbers")
            isBlocked = a != null && List(a.length()) { a.optString(it) }.contains(number)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { isBlocked = null }
    }
    val title = convTitle(number, name)
    var aboutError by remember(number) { mutableStateOf("") }
    var aboutTick by remember(number) { mutableIntStateOf(0) }
    LaunchedEffect(number, aboutTick) {
        aboutLoaded = false; aboutError = ""
        try {
            val cached = withContext(Dispatchers.IO) { JSONObject(call(url, key, "GET", "/api/contact/about?account=$account&number=$number")) }
            if (cached.optString("about").isNotBlank()) about = cached.optString("about")
        } catch (_: Exception) {}
        try {
            val r = runCommand(url, key, account, "contact_about", JSONObject().put("number", number))
            if (r.optString("error").isNotBlank()) aboutError = r.optString("error")
            else about = r.optString("about", "")
            // Fresh picture fetch: a stale local file must not open as
            // "expired" when the thumbnail still shows.
            try {
                val fr = runCommand(url, key, account, "avatar_fetch", JSONObject().put("number", number))
                val mk = fr.optString("media_key", "")
                if (mk.isNotEmpty()) avatarKey = mk
            } catch (e: CancellationException) { throw e } catch (e: Exception) { /* keep cached */ }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { aboutError = "About could not load. Tap Refresh." }
        aboutLoaded = true
    }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            DesignHeader("Contact info", accountName = accountName, onAccount = onAccount, onBack = onBack)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(number, avatarKey, url, key, size = 96.dp, initials = initialsOf(title), openFullOnTap = true)
                Spacer(Modifier.height(12.dp))
                Text(title, style = MaterialTheme.typography.headlineLarge)
                Text(prettyNumber(number), fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                val presenceLine = when {
                    presence == "composing" -> "typing…"
                    presence == "recording" -> "recording audio…"
                    presence == "available" -> "online"
                    presence == "offline" && lastSeen > 0 -> lastSeenText(lastSeen)
                    else -> ""
                }
                if (presenceLine.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (presence == "available" || presence == "composing" || presence == "recording") {
                            Box(Modifier.size(9.dp).clip(CircleShape).background(WaGreen))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(presenceLine, style = MaterialTheme.typography.bodyMedium,
                            color = if (presence == "available") WaGreen
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onMessage, shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = Color(0xFF002109))) {
                        Icon(Icons.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Message", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(onClick = onSearch, shape = RoundedCornerShape(999.dp)) {
                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Search", maxLines = 1, softWrap = false)
                    }
                }
                if (avatarKey.isNotEmpty()) {
                    val picCtx = LocalContext.current
                    val picScope = rememberCoroutineScope()
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = {
                        picScope.launch {
                            try {
                                val bytes = withContext(Dispatchers.IO) { callBytes(url, key, "/api/media/" + avatarKey) }
                                withContext(Dispatchers.IO) {
                                    val name = "multiwa_profile_" + System.currentTimeMillis() + ".jpg"
                                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                                        val values = android.content.ContentValues().apply {
                                            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                                            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                                            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MultiWA")
                                        }
                                        val uri = picCtx.contentResolver.insert(
                                            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                                            ?: throw Exception("save failed")
                                        (picCtx.contentResolver.openOutputStream(uri)
                                            ?: throw Exception("save failed")).use { it.write(bytes) }
                                    } else {
                                        openFileBytes(picCtx, bytes, name, "image/jpeg")
                                    }
                                }
                                android.widget.Toast.makeText(picCtx, "Profile picture saved to gallery", android.widget.Toast.LENGTH_SHORT).show()
                            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                                android.widget.Toast.makeText(picCtx, "Could not save profile picture", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }, shape = RoundedCornerShape(999.dp)) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Download profile picture", maxLines = 1, softWrap = false)
                    }
                }
                Spacer(Modifier.height(24.dp))
                Column(Modifier.fillMaxWidth()) {
                    Text("About", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(if (!aboutLoaded && about.isBlank()) "Loading…" else about.ifBlank { if (aboutError.isNotBlank()) aboutError else "About not available (hidden)" },
                        style = MaterialTheme.typography.bodyLarge)
                    TextButton(onClick = { aboutTick++ }) { Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Refresh about") }
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth().clickable { showMediaGrid = true }
                        .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PermMedia, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(14.dp))
                        Text("Media, links, and docs", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text("${if (mediaCount >= 0) mediaCount else media.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(Icons.Filled.ChevronRight, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (media.isNotEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            media.takeLast(12).reversed().forEach { m ->
                                Box(Modifier.size(64.dp).clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center) {
                                    MediaView(m, url, key)
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().clickable { showDisappearing = true }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(14.dp))
                        Text("Disappearing messages", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Icon(Icons.Filled.ChevronRight, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (isBlocked == true) {
                        Row(Modifier.fillMaxWidth().clickable { onBlock(false); isBlocked = false }
                            .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Chat, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(14.dp))
                            Text("Unblock $title", style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().clickable { confirmBlock = true }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(14.dp))
                            Text("Block $title", color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (isBlocked == null) Text("Block status could not be checked (account offline?).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (showMediaGrid) {
        AlertDialog(onDismissRequest = { showMediaGrid = false },
            icon = { Icon(Icons.Filled.PermMedia, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Media (${if (mediaCount >= 0) mediaCount else media.size})") },
            text = {
                if (media.isEmpty()) Text("No media in this chat yet.")
                else LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    items(media.chunked(3)) { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(bottom = 8.dp)) {
                            row.forEach { m ->
                                Box(Modifier.size(96.dp).clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center) {
                                    MediaView(m, url, key)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showMediaGrid = false }) {
                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text("Close") } })
    }
    if (showDisappearing) {
        AlertDialog(onDismissRequest = { showDisappearing = false },
            icon = { Icon(Icons.Filled.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Disappearing messages") },
            text = {
                Column {
                    TextButton(onClick = { showDisappearing = false; onDisappearing(86400) }) { Icon(Icons.Filled.Timer, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("24 hours") }
                    TextButton(onClick = { showDisappearing = false; onDisappearing(0) }) { Icon(Icons.Filled.TimerOff, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Off") }
                }
            },
            confirmButton = { TextButton(onClick = { showDisappearing = false }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } })
    }
    if (confirmBlock) {
        AlertDialog(onDismissRequest = { confirmBlock = false },
            icon = { Icon(Icons.Filled.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Block $title?") },
            text = { Text("Blocked contacts cannot message or call you on WhatsApp.") },
            confirmButton = { TextButton(onClick = { confirmBlock = false; onBlock(true); isBlocked = true }) {
                Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(6.dp)); Text("Block", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmBlock = false }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } })
    }
}

// ---------------------------------------------------------------- Groups list
@Composable
fun GroupListScreen(
    convs: List<Conv>, url: String, key: String, accountName: String,
    onAccount: () -> Unit, onBack: () -> Unit, onOpen: (Conv) -> Unit, onNewGroup: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableIntStateOf(0) } // 0 All, 1 Unread
    val groups = convs.filter { isGroup(it.number) }.distinctBy { it.number }
    val shown = groups.filter {
        (filter == 0 || it.unread > 0) &&
            (query.isBlank() || convTitle(it.number, it.name).contains(query, ignoreCase = true) ||
                it.body.contains(query, ignoreCase = true))
    }.sortedByDescending { it.ts }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                DesignHeader("Groups", accountName = accountName, onAccount = onAccount, onBack = onBack)
                SearchPill(query, { query = it })
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = filter == 0, onClick = { filter = 0 },
                        label = { Text("All (${groups.size})", maxLines = 1, softWrap = false) })
                    FilterChip(selected = filter == 1, onClick = { filter = 1 },
                        label = { Text("Unread (${groups.count { it.unread > 0 }})", maxLines = 1, softWrap = false) })
                }
                if (shown.isEmpty()) {
                    EmptyState(Icons.Filled.Groups, "No groups yet",
                        "Groups on this account will appear here. Tap New Group to create one.",
                        modifier = Modifier.fillMaxWidth())
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        items(shown, key = { it.number }) { c ->
                            ConvRow(c, url, key, onLong = {}) { onOpen(c) }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(start = 82.dp, end = 16.dp))
                        }
                    }
                }
                Text("MultiWA · by rajeshshop.in", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp))
            }
            ExtendedFloatingActionButton(
                onClick = onNewGroup, containerColor = WaGreen, contentColor = Color(0xFF002109),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).navigationBarsPadding()
            ) {
                Icon(Icons.Filled.GroupAdd, contentDescription = null)
                Spacer(Modifier.width(8.dp)); Text("New Group", maxLines = 1, softWrap = false)
            }
        }
    }
}
