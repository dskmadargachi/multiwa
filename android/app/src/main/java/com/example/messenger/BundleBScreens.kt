package com.example.messenger

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Bundle B screens: starred, blocked, communities/channels, broadcast
// lists, forward picker, chat long-press options. All data comes from
// the on-phone local server / Baileys relay commands.

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatOptionsSheet(c: Conv, onPin: () -> Unit, onArchive: () -> Unit,
    onMute: () -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text(convTitle(c.number, c.name), style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            @Composable
            fun OptionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
                    danger: Boolean = false, act: () -> Unit) {
                Row(Modifier.fillMaxWidth().clickable { act() }.padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp),
                        tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(14.dp))
                    Text(label, style = MaterialTheme.typography.bodyLarge,
                        color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
            }
            OptionRow(Icons.Filled.PushPin, if (c.pinned) "Unpin chat" else "Pin chat") { onPin() }
            OptionRow(Icons.Filled.Archive, if (c.archived) "Unarchive chat" else "Archive chat") { onArchive() }
            OptionRow(Icons.Filled.VisibilityOff, if (c.muted) "Unmute notifications" else "Mute notifications") { onMute() }
            OptionRow(Icons.Filled.Delete, "Delete chat", danger = true) { onDelete() }
        }
    }
}

@Composable
fun StarredScreen(url: String, key: String, account: Int, accountName: String,
    onAccount: () -> Unit, onBack: () -> Unit, onOpen: (Msg) -> Unit) {
    var starred by remember(account) { mutableStateOf<List<Pair<Msg, String>>?>(null) }
    var err by remember { mutableStateOf("") }
    LaunchedEffect(account) {
        try {
            val j = withContext(Dispatchers.IO) {
                JSONObject(call(url, key, "GET", "/api/starred?account=$account"))
            }
            val a = j.optJSONArray("messages") ?: JSONArray()
            starred = List(a.length()) { i ->
                val o = a.getJSONObject(i); parseMsg(o) to o.optString("chat_name", "")
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { err = e.message ?: "Could not load starred messages"; starred = emptyList() }
    }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            DesignHeader("Starred messages", accountName = accountName, onAccount = onAccount, onBack = onBack)
            val list = starred
            when {
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = WaGreen)
                }
                list.isEmpty() -> EmptyState(Icons.Filled.Star, "No starred messages",
                    if (err.isNotEmpty()) err else "Long-press a message and tap the star to keep it here.",
                    modifier = Modifier.fillMaxWidth())
                else -> LazyColumn(Modifier.weight(1f)) {
                    items(list, key = { it.first.id }) { (m, chatName) ->
                        Column(Modifier.fillMaxWidth().clickable { onOpen(m) }
                            .padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Star, contentDescription = null,
                                    tint = WaGreen, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(convTitle(m.number, chatName), fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(chatListTime(m.ts), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(m.body.ifEmpty { m.mediaType.ifEmpty { "Media" } },
                                maxLines = 3, overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(start = 42.dp, end = 16.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun BlockedScreen(url: String, key: String, account: Int, accountName: String,
    onAccount: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var numbers by remember(account) { mutableStateOf<List<String>?>(null) }
    var err by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(account, reload) {
        try {
            val r = runCommand(url, key, account, "blocklist")
            val a = r.optJSONArray("numbers") ?: JSONArray()
            numbers = List(a.length()) { a.optString(it) }.filter { it.isNotBlank() }
            err = ""
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { err = e.message ?: "Could not load blocked contacts"; numbers = emptyList() }
    }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            DesignHeader("Blocked contacts", accountName = accountName, onAccount = onAccount, onBack = onBack)
            val list = numbers
            when {
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = WaGreen)
                }
                list.isEmpty() -> EmptyState(Icons.Filled.Block, "No blocked contacts",
                    if (err.isNotEmpty()) err else "Contacts you block on WhatsApp will appear here.",
                    modifier = Modifier.fillMaxWidth())
                else -> LazyColumn(Modifier.weight(1f)) {
                    items(list, key = { it }) { num ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Avatar(num, "", url, key, size = 48.dp, initials = num.takeLast(2))
                            Spacer(Modifier.width(14.dp))
                            Text(prettyNumber(num), Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            OutlinedButton(shape = RoundedCornerShape(999.dp), onClick = {
                                scope.launch {
                                    try {
                                        runCommand(url, key, account, "unblock", JSONObject().put("number", num))
                                        reload++
                                    } catch (e: CancellationException) { throw e }
                                    catch (e: Exception) { err = e.message ?: "Could not unblock" }
                                }
                            }) {
                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp)); Text("Unblock", maxLines = 1, softWrap = false)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(start = 82.dp, end = 16.dp))
                    }
                }
            }
            if (err.isNotEmpty() && !numbers.isNullOrEmpty()) Text(err,
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp))
        }
    }
}

@Composable
fun CommunitiesScreen(url: String, key: String, account: Int, accountName: String,
    onAccount: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var communities by remember(account) { mutableStateOf<List<Pair<String, String>>?>(null) }
    var err by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var channelLink by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(account, reload) {
        try {
            val r = runCommand(url, key, account, "community_list")
            val a = r.optJSONArray("communities") ?: JSONArray()
            communities = List(a.length()) { i ->
                val o = a.getJSONObject(i)
                o.optString("name", "Community") to o.optString("desc", "")
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { err = e.message ?: "Could not load communities"; communities = emptyList() }
    }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            DesignHeader("Communities & channels", accountName = accountName, onAccount = onAccount, onBack = onBack)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Communities", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val list = communities
                when {
                    list == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(12.dp)); Text("Loading communities…")
                    }
                    list.isEmpty() -> Text("No communities on this account yet.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> list.forEach { (name, desc) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Groups, contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                if (desc.isNotBlank()) Text(desc, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                OutlinedTextField(newName, { newName = it }, label = { Text("New community name") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(enabled = !busy && newName.isNotBlank(), modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = WaGreen, contentColor = androidx.compose.ui.graphics.Color(0xFF002109)),
                    onClick = {
                        busy = true; err = ""; note = ""
                        scope.launch {
                            try {
                                runCommand(url, key, account, "community_create",
                                    JSONObject().put("name", newName.trim()).put("description", ""))
                                newName = ""; note = "Community created."; reload++
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { err = e.message ?: "Could not create community" }
                            busy = false
                        }
                    }) {
                    Icon(Icons.Filled.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text("Create community", maxLines = 1, softWrap = false)
                }
                Spacer(Modifier.height(8.dp))
                Text("Channels", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("WhatsApp does not give linked devices a list of followed channels. " +
                    "You can follow a channel from its link, and create a new channel from the chat list menu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(channelLink, { channelLink = it },
                    label = { Text("Channel link (whatsapp.com/channel/…)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(enabled = !busy && channelLink.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(999.dp),
                    onClick = {
                        busy = true; err = ""; note = ""
                        scope.launch {
                            try {
                                val r = runCommand(url, key, account, "channel_follow_invite",
                                    JSONObject().put("link", channelLink.trim()))
                                channelLink = ""
                                note = "Following channel: " + r.optString("name", "Channel")
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { err = e.message ?: "Could not follow that channel" }
                            busy = false
                        }
                    }) {
                    Icon(Icons.Filled.Podcasts, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text("Follow channel", maxLines = 1, softWrap = false)
                }
                if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall)
                if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

data class BroadcastList(val id: Int, val name: String, val numbers: List<String>)

@Composable
fun BroadcastListsScreen(url: String, key: String, account: Int, accountName: String,
    onAccount: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var lists by remember(account) { mutableStateOf<List<BroadcastList>?>(null) }
    var err by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var numbersText by remember { mutableStateOf("") }
    var editingId by remember { mutableIntStateOf(0) }
    var messageFor by remember { mutableStateOf<BroadcastList?>(null) }
    var messageText by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(account, reload) {
        try {
            val j = withContext(Dispatchers.IO) {
                JSONObject(call(url, key, "GET", "/api/broadcast-lists?account=$account"))
            }
            val a = j.optJSONArray("lists") ?: JSONArray()
            lists = List(a.length()) { i ->
                val o = a.getJSONObject(i)
                val nums = o.optJSONArray("numbers") ?: JSONArray()
                BroadcastList(o.optInt("id"), o.optString("name"),
                    List(nums.length()) { nums.optString(it) })
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { err = e.message ?: "Could not load broadcast lists"; lists = emptyList() }
    }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            DesignHeader("Broadcast lists", accountName = accountName, onAccount = onAccount, onBack = onBack)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("A broadcast sends the same message to each person separately, like WhatsApp. " +
                    "Only people who saved your number receive it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                val list = lists
                when {
                    list == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(12.dp)); Text("Loading lists…")
                    }
                    list.isEmpty() -> Text("No broadcast lists yet. Make your first list below.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> list.forEach { bl ->
                        Surface(color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(12.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Campaign, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(bl.name, fontWeight = FontWeight.SemiBold,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${bl.numbers.size} people", style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = {
                                        editingId = bl.id; name = bl.name
                                        numbersText = bl.numbers.joinToString(", ")
                                    }) { Icon(Icons.Filled.Edit, contentDescription = "Edit list") }
                                    IconButton(onClick = {
                                        scope.launch {
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    call(url, key, "DELETE", "/api/broadcast-lists?id=${bl.id}")
                                                }
                                                reload++
                                            } catch (e: Exception) { err = e.message ?: "Could not delete" }
                                        }
                                    }) { Icon(Icons.Filled.Delete, contentDescription = "Delete list",
                                        tint = MaterialTheme.colorScheme.error) }
                                }
                                Button(onClick = { messageFor = bl; messageText = "" },
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = WaGreen,
                                        contentColor = androidx.compose.ui.graphics.Color(0xFF002109))) {
                                    Icon(Icons.Filled.Campaign, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Send broadcast", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(if (editingId != 0) "Edit list" else "New list",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(name, { name = it }, label = { Text("List name") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(numbersText, { numbersText = it },
                    label = { Text("Numbers (comma separated)") }, minLines = 2,
                    placeholder = { Text("9876543210, 9123456789") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy && name.isNotBlank() && numbersText.isNotBlank(),
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = WaGreen,
                            contentColor = androidx.compose.ui.graphics.Color(0xFF002109)),
                        onClick = {
                            busy = true; err = ""
                            scope.launch {
                                try {
                                    val nums = JSONArray(numbersText.split(Regex("[,;\\s]+"))
                                        .map { it.filter { c -> c.isDigit() } }
                                        .filter { it.length in 10..15 })
                                    withContext(Dispatchers.IO) {
                                        call(url, key, "POST", "/api/broadcast-lists", JSONObject()
                                            .put("account", account).put("name", name.trim())
                                            .put("numbers", nums)
                                            .apply { if (editingId != 0) put("id", editingId) })
                                    }
                                    name = ""; numbersText = ""; editingId = 0; reload++
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { err = e.message ?: "Could not save list" }
                                busy = false
                            }
                        }) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (editingId != 0) "Save list" else "Create list", maxLines = 1, softWrap = false)
                    }
                    if (editingId != 0) OutlinedButton(shape = RoundedCornerShape(999.dp),
                        onClick = { editingId = 0; name = ""; numbersText = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Cancel", maxLines = 1, softWrap = false)
                    }
                }
                if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall)
                if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    messageFor?.let { bl ->
        AlertDialog(onDismissRequest = { messageFor = null },
            icon = { Icon(Icons.Filled.Campaign, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Broadcast to ${bl.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${bl.numbers.size} people will get this as a normal message.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(messageText, { messageText = it }, label = { Text("Message") },
                        minLines = 3, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = messageText.isNotBlank() && !busy, onClick = {
                    val text = messageText; messageFor = null; busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                call(url, key, "POST", "/api/broadcast", JSONObject()
                                    .put("account", account)
                                    .put("numbers", JSONArray(bl.numbers))
                                    .put("message", text))
                            }
                            note = "Broadcast queued to ${bl.numbers.size} people."
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { err = e.message ?: "Broadcast failed" }
                        busy = false
                    }
                }) {
                    Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("Send")
                }
            },
            dismissButton = {
                TextButton(onClick = { messageFor = null }) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("Cancel")
                }
            })
    }
}

@Composable
fun ForwardPickerDialog(url: String, key: String, account: Int, convs: List<Conv>,
    onPick: (String) -> Unit, onClose: () -> Unit) {
    var contacts by remember(account) { mutableStateOf<List<SyncedContact>>(emptyList()) }
    var filter by remember { mutableStateOf("") }
    var numberText by remember { mutableStateOf("") }
    LaunchedEffect(account) {
        contacts = try { fetchSyncedContacts(url, key, account) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }
    val chats = convs.distinctBy { it.number }
    val q = filter.trim()
    val shownChats = chats.filter {
        q.isBlank() || convTitle(it.number, it.name).contains(q, ignoreCase = true) || it.number.contains(q)
    }
    val shownContacts = contacts.filter {
        chats.none { c -> c.number == it.number } &&
            (q.isBlank() || it.name.contains(q, ignoreCase = true) || it.number.contains(q))
    }
    AlertDialog(onDismissRequest = onClose,
        icon = { Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Forward to") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(filter, { filter = it }, singleLine = true,
                    label = { Text("Search chats and contacts") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                    items(shownChats, key = { "c" + it.number }) { c ->
                        Row(Modifier.fillMaxWidth().clickable { onPick(c.number) }
                            .padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(c.number, c.avatar, url, key, size = 44.dp,
                                initials = initialsOf(convTitle(c.number, c.name)))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(convTitle(c.number, c.name), fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (isGroup(c.number)) "Group" else prettyNumber(c.number),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    items(shownContacts, key = { "p" + it.number }) { c ->
                        Row(Modifier.fillMaxWidth().clickable { onPick(c.number) }
                            .padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(c.number, c.avatar, url, key, size = 44.dp, initials = initialsOf(c.name))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.name, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(prettyNumber(c.number), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(numberText, { numberText = it.filter { c -> c.isDigit() }.take(15) },
                        singleLine = true, label = { Text("Or type a number") },
                        modifier = Modifier.weight(1f))
                    TextButton(enabled = numberText.length >= 10, onClick = {
                        onPick(if (numberText.length == 10) "91$numberText" else numberText)
                    }) {
                        Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("Forward")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text("Cancel")
            }
        })
}
