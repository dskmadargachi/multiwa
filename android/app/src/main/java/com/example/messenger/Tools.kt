package com.example.messenger

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Poll
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.InputChip
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.RemoveModerator
import androidx.compose.material.icons.filled.GroupRemove
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Phone
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Sends a one-off command to the relay (groups, block, profile) and waits for its answer. */
suspend fun runCommand(url: String, key: String, account: Int, kind: String, payload: JSONObject = JSONObject()): JSONObject {
    val id = withContext(Dispatchers.IO) {
        JSONObject(call(url, key, "POST", "/api/commands", JSONObject().put("account", account).put("kind", kind).put("payload", payload))).getInt("id")
    }
    repeat(45) {
        delay(700)
        val r = withContext(Dispatchers.IO) { JSONObject(call(url, key, "GET", "/api/commands/$id")) }
        when (r.optString("status")) {
            "done" -> return if (r.isNull("result")) JSONObject() else r.getJSONObject("result")
            "failed" -> throw Exception(if (r.isNull("error")) "Failed" else r.getString("error"))
        }
    }
    throw Exception("No answer from the relay. Is it running?")
}

private fun digitsOf(s: String): String {
    val d = s.filter { it.isDigit() }
    return if (d.length == 10) "91$d" else d
}

// ------------------------------------------------------------------ cards for location / contact / poll

@Composable
private fun SpecialHeader(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(42.dp).clip(CircleShape).background(tint),
            contentAlignment = Alignment.Center
        ) { Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(21.dp)) }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.widthIn(max = 205.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SpecialCard(m: Msg, onOpenChat: (String) -> Unit, onLong: () -> Unit = {}, url: String = "", key: String = "") {
    val ctx = LocalContext.current
    val data = remember(m.body) { try { JSONObject(m.body) } catch (e: Exception) { JSONObject() } }
    when (m.mediaType) {
        "location" -> {
            val lat = data.optDouble("lat", 0.0)
            val lng = data.optDouble("lng", 0.0)
            val name = data.optString("name", "")
            Column {
                SpecialHeader(Icons.Filled.LocationOn, Color(0xFFD32F2F),
                    name.ifBlank { "Location" }, "%.5f, %.5f".format(Locale.US, lat, lng))
                // combinedClickable, not TextButton: a button eats the
                // bubble long-press over its area.
                Row(Modifier.combinedClickable(onClick = {
                    try {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lng?q=$lat,$lng(" + Uri.encode(name.ifBlank { "Location" }) + ")")))
                    } catch (e: Exception) {
                        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=$lat,$lng"))) } catch (e2: Exception) { }
                    }
                }, onLongClick = onLong).padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Icon(Icons.Filled.Map, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(6.dp))
                    Text("Open in Maps", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        "contact" -> {
            val name = data.optString("name", "Contact")
            val num = Regex("TEL[^:]*:([+\\d\\s-]+)").find(data.optString("vcard", ""))?.groupValues?.get(1)?.trim() ?: ""
            Column {
                SpecialHeader(Icons.Filled.Person, Color(0xFF1565C0), name, num)
                if (digitsOf(num).length >= 10) Row(Modifier.combinedClickable(onClick = { onOpenChat(digitsOf(num)) }, onLongClick = onLong).padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Icon(Icons.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(6.dp))
                    Text("Message", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        "poll" -> {
            val q = data.optString("q", "Poll")
            val opts = data.optJSONArray("options") ?: JSONArray()
            val multi = data.optBoolean("multi", false)
            val votes = remember(m.pollVotes) {
                try { JSONObject(m.pollVotes.ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
            }
            val mine = remember(m.myPollVote) {
                try {
                    val a = JSONArray(m.myPollVote.ifBlank { "[]" })
                    List(a.length()) { a.optString(it) }.toSet()
                } catch (e: Exception) { emptySet() }
            }
            val scope = rememberCoroutineScope()
            var note by remember(m.id) { mutableStateOf("") }
            fun countFor(opt: String): Int {
                var n = 0
                val it = votes.keys()
                while (it.hasNext()) {
                    val arr = votes.optJSONArray(it.next()) ?: continue
                    for (j in 0 until arr.length()) if (arr.optString(j) == opt) n++
                }
                return n
            }
            val totalVotes = votes.length()
            Column {
                SpecialHeader(Icons.Filled.Poll, Color(0xFFEF6C00), q,
                    if (totalVotes > 0) "Poll · $totalVotes vote" + if (totalVotes > 1) "s" else "" else "Poll")
                for (i in 0 until opts.length()) {
                    val opt = opts.optString(i)
                    val picked = opt in mine
                    val count = countFor(opt)
                    Surface(
                        color = if (picked) WaGreen.copy(alpha = 0.18f)
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.padding(top = 6.dp).fillMaxWidth()
                            .combinedClickable(onClick = {
                                if (url.isBlank()) return@combinedClickable
                                val next = if (multi) {
                                    if (picked) mine - opt else mine + opt
                                } else setOf(opt)
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            call(url, key, "POST", "/api/messages/poll-vote",
                                                JSONObject().put("id", m.id).put("options", JSONArray(next.toList())))
                                        }
                                        note = "Vote sent"
                                    } catch (e: CancellationException) { throw e }
                                    catch (e: Exception) { note = e.message ?: "Vote failed" }
                                }
                            }, onLongClick = onLong)
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (picked) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                contentDescription = if (picked) "Your vote" else null,
                                modifier = Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Text(opt, Modifier.weight(1f))
                            if (count > 0) Text("$count", fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text(
                    note.ifBlank { if (multi) "Tap options to vote (more than one allowed)" else "Tap an option to vote" },
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}

// ------------------------------------------------------------------ attach: location / contact / poll dialogs

@Composable
fun LocationDialog(onSend: (Double, Double, String) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf("") }
    var latText by remember { mutableStateOf("") }
    var lngText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }

    fun fetch() {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
        val provider = when {
            lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) -> android.location.LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER) -> android.location.LocationManager.NETWORK_PROVIDER
            else -> null
        }
        if (provider == null) { err = "Turn on location in your phone settings."; return }
        busy = true; err = ""
        try {
            val last = lm.getLastKnownLocation(provider)
            val fresh = last != null && System.currentTimeMillis() - last.time < 2 * 60 * 1000
            if (fresh) {
                busy = false
                latText = "%.6f".format(Locale.US, last!!.latitude); lngText = "%.6f".format(Locale.US, last.longitude)
            } else {
                val handler = android.os.Handler(android.os.Looper.getMainLooper())
                var done = false
                lateinit var listener: android.location.LocationListener
                val timeout = Runnable {
                    if (!done) {
                        done = true; busy = false
                        try { lm.removeUpdates(listener) } catch (e: Exception) { }
                        err = "Could not get your location. Try again, ideally outdoors."
                    }
                }
                listener = object : android.location.LocationListener {
                    override fun onLocationChanged(loc: android.location.Location) {
                        if (done) return
                        done = true; busy = false
                        handler.removeCallbacks(timeout)
                        try { lm.removeUpdates(this) } catch (e: Exception) { }
                        latText = "%.6f".format(Locale.US, loc.latitude); lngText = "%.6f".format(Locale.US, loc.longitude)
                    }
                    override fun onProviderEnabled(p: String) {}
                    override fun onProviderDisabled(p: String) {}
                    @Suppress("OVERRIDE_DEPRECATION")
                    override fun onStatusChanged(p: String?, status: Int, extras: android.os.Bundle?) {}
                }
                @Suppress("DEPRECATION")
                lm.requestSingleUpdate(provider, listener, android.os.Looper.getMainLooper())
                handler.postDelayed(timeout, 20000)
            }
        } catch (e: SecurityException) {
            busy = false; err = "Location permission is needed."
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) fetch() else err = "Location permission is needed."
    }
    val lat = latText.toDoubleOrNull()
    val lng = lngText.toDoubleOrNull()

    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Filled.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Send location") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) fetch()
                        else try { permission.launch(Manifest.permission.ACCESS_FINE_LOCATION) } catch (e: Exception) { err = "Location permission could not be asked." }
                    }
                ) { Icon(Icons.Filled.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (busy) "Finding you..." else "Use my current location") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(latText, { latText = it }, label = { Text("Latitude") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    OutlinedTextField(lngText, { lngText = it }, label = { Text("Longitude") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                }
                OutlinedTextField(name, { name = it }, label = { Text("Place name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0,
                onClick = { val la = lat; val ln = lng; if (la != null && ln != null) onSend(la, ln, name.trim()) }
            ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Send") }
        },
        dismissButton = { TextButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
    )
}

@Composable
fun ContactDialog(onSend: (String, String) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    val digits = digitsOf(number)
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Filled.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Send a contact") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(number, { number = it }, label = { Text("Phone number") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && digits.length in 10..15,
                onClick = {
                    val n = name.trim()
                    onSend(n, "BEGIN:VCARD\nVERSION:3.0\nFN:$n\nTEL;type=CELL;waid=$digits:+$digits\nEND:VCARD")
                }
            ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Send") }
        },
        dismissButton = { TextButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
    )
}

@Composable
fun PollDialog(onSend: (String, List<String>, Boolean) -> Unit, onClose: () -> Unit) {
    var question by remember { mutableStateOf("") }
    val options = remember { mutableStateListOf("", "") }
    var multi by remember { mutableStateOf(false) }
    val filled = options.map { it.trim() }.filter { it.isNotEmpty() }
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Filled.Poll, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Create a poll") },
        text = {
            // Scrollable: 12 options overflowed the dialog with no way to
            // reach the lower fields or the Send button.
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()).imePadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(question, { question = it }, label = { Text("Question") }, modifier = Modifier.fillMaxWidth())
                options.forEachIndexed { i, o ->
                    OutlinedTextField(o, { options[i] = it }, label = { Text("Option ${i + 1}") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (options.size < 12) TextButton(onClick = { options.add("") }) { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add option") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(multi, { multi = it })
                    Text("Allow more than one answer")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = question.isNotBlank() && filled.size >= 2, onClick = { onSend(question.trim(), filled, multi) }) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Send") }
        },
        dismissButton = { TextButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
    )
}

// ------------------------------------------------------------------ groups

@Composable
fun NewGroupDialog(url: String, key: String, sel: Int, accountName: String = "",
    onAccount: () -> Unit = {}, onCreate: (String, List<String>) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var numbers by remember { mutableStateOf("") }
    var contacts by remember(sel) { mutableStateOf<List<SyncedContact>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var filter by remember { mutableStateOf("") }
    LaunchedEffect(sel) {
        contacts = try { fetchSyncedContacts(url, key, sel) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }
    val typed = numbers.split(Regex("[,;\\s]+")).map { digitsOf(it) }.filter { it.length in 10..15 }
    val all = (selected + typed).distinct()
    val shown = contacts.filter {
        filter.isBlank() || it.name.contains(filter.trim(), ignoreCase = true) || it.number.contains(filter.trim())
    }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().imePadding()) {
            Column(Modifier.fillMaxSize()) {
                DesignHeader("New Group", subtitle = "${all.size} of 1024 selected",
                    accountName = accountName, onAccount = onAccount, onBack = onClose)
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(56.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.AddAPhoto, contentDescription = "Group photo",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(26.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    OutlinedTextField(name, { name = it }, label = { Text("Group subject") },
                        singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
                }
                if (selected.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        selected.forEach { num ->
                            val c = contacts.find { it.number == num }
                            InputChip(selected = true, onClick = { selected = selected - num },
                                label = { Text(c?.name ?: prettyNumber(num), maxLines = 1, softWrap = false) },
                                trailingIcon = { Icon(Icons.Filled.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp)) })
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                SearchPill(filter, { filter = it }, placeholder = "Search contacts")
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 96.dp)) {
                    if (shown.isEmpty()) {
                        item {
                            Text("No synced contacts to pick. Add members by number below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                    }
                    items(shown, key = { it.number }) { c ->
                        val isSel = c.number in selected
                        Row(Modifier.fillMaxWidth().clickable {
                                selected = if (isSel) selected - c.number else selected + c.number
                            }.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Avatar(c.number, c.avatar, url, key, size = 48.dp, initials = initialsOf(c.name))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.name, style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(prettyNumber(c.number), style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(if (isSel) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                contentDescription = if (isSel) "Selected" else "Not selected",
                                tint = if (isSel) WaGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(26.dp))
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(start = 82.dp, end = 16.dp))
                    }
                    item {
                        Column(Modifier.padding(16.dp)) {
                            OutlinedTextField(
                                numbers, { numbers = it }, label = { Text("Add by phone numbers") }, minLines = 2,
                                placeholder = { Text("9876543210, 9123456789") },
                                shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            Text("${all.size} member(s) selected. People whose privacy settings block group invites cannot be added.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(12.dp))
                            Text("MultiWA · by rajeshshop.in", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            ExtendedFloatingActionButton(
                onClick = { if (name.isNotBlank() && all.isNotEmpty()) onCreate(name.trim(), all) },
                containerColor = if (name.isNotBlank() && all.isNotEmpty()) WaGreen else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = Color(0xFF002109), shape = RoundedCornerShape(16.dp),
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).navigationBarsPadding()
            ) {
                Icon(Icons.Filled.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp)); Text("Create Group", maxLines = 1, softWrap = false)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupInfoSheet(url: String, key: String, account: Int, group: String, accountName: String = "", onAccount: () -> Unit = {}, mediaCount: Int = 0, onClose: () -> Unit, onLeft: () -> Unit, onParticipant: (String, String) -> Unit = { _, _ -> }) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var err by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var addNumber by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var confirmLeave by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var removeFor by remember { mutableStateOf<String?>(null) }
    val groupPicPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            busy = true; err = ""; note = ""
            try {
                val bytes = readUriCapped(ctx, uri, 5L * 1024 * 1024)
                val mkey = withContext(Dispatchers.IO) {
                    uploadBytes(url, key, "group.jpg", ctx.contentResolver.getType(uri) ?: "image/jpeg", bytes)
                }
                runCommand(url, key, account, "group_picture",
                    JSONObject().put("group", group).put("media_key", mkey))
                note = "Group photo updated."; reload++
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { err = e.message ?: "Could not change group photo" }
            busy = false
        }
    }
    var memberQuery by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }

    LaunchedEffect(reload) {
        try {
            info = runCommand(url, key, account, "group_info", JSONObject().put("group", group))
            err = ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            err = e.message ?: "Could not load the group"
        }
    }

    fun act(kind: String, payload: JSONObject, done: (JSONObject) -> Unit = {}) {
        scope.launch {
            busy = true; err = ""; note = ""
            try {
                val r = runCommand(url, key, account, kind, payload.put("group", group))
                done(r)
                reload++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                err = e.message ?: "Failed"
            }
            busy = false
        }
    }

    val data = info
    val meAdmin = data?.optBoolean("me_admin", false) ?: false
    val me = data?.optString("me", "") ?: ""
    val people = data?.optJSONArray("participants") ?: JSONArray()

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            DesignHeader("Group Info", accountName = accountName, onAccount = onAccount, onBack = onClose) {
                if (meAdmin) IconButton(onClick = { renameText = data?.optString("name", "") ?: ""; renaming = true }) {
                    Icon(Icons.Filled.Edit, contentDescription = "Rename group", tint = topBarText())
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                val groupAvatar = data?.optString("avatar_key", "") ?: ""
                Box(contentAlignment = Alignment.BottomEnd) {
                    if (groupAvatar.isNotBlank()) {
                        Avatar(group, groupAvatar, url, key, size = 96.dp, initials = "G", openFullOnTap = true)
                    } else {
                        Box(Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Groups, contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(48.dp))
                        }
                    }
                    if (meAdmin) Box(
                        Modifier.size(32.dp).clip(CircleShape).background(WaGreen)
                            .clickable(enabled = !busy) {
                                try { groupPicPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                                catch (e: Exception) { err = "Photo picker could not open." }
                            },
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.PhotoCamera, contentDescription = "Change group photo",
                            tint = Color(0xFF002109), modifier = Modifier.size(17.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(data?.optString("name", "Group") ?: "Group", style = MaterialTheme.typography.headlineLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Text("Group · ${people.length()} participants", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                val desc = data?.optString("desc", "") ?: ""
                if (desc.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(desc, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                if (data == null && err.isEmpty()) Text("Loading...", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp))
                if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                Spacer(Modifier.height(16.dp))
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PermMedia, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(14.dp))
                        Text("Media, links, and docs", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text("$mediaCount", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(Icons.Filled.ChevronRight, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            if (data != null) {
                Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${people.length()} participants", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                }
                SearchPill(memberQuery, { memberQuery = it }, placeholder = "Search participants")
                if (meAdmin) {
                    Row(Modifier.fillMaxWidth().clickable { showAdd = !showAdd }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp).clip(CircleShape).background(WaGreen),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.PersonAdd, contentDescription = null,
                                tint = Color(0xFF002109), modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        Text("Add participants", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    }
                }
                val rows = List(people.length()) { people.getJSONObject(it) }.distinctBy { it.optString("number") }.filter { p ->
                    memberQuery.isBlank() || p.optString("name", "").contains(memberQuery, ignoreCase = true) ||
                        p.optString("number").contains(memberQuery)
                }
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(rows, key = { it.optString("number") }) { p ->
                        val num = p.optString("number")
                        Row(Modifier.fillMaxWidth()
                            .clickable(enabled = num != me) { onParticipant(num, p.optString("name", "")) }
                            .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(num, "", url, key, size = 48.dp,
                                initials = initialsOf(p.optString("name", "").ifBlank { num }),
                                onClick = if (num != me) ({ onParticipant(num, p.optString("name", "")) }) else null)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (num == me) "You" + if (accountName.isNotBlank()) " ($accountName)" else ""
                                    else p.optString("name", "").ifBlank { prettyNumber(num) },
                                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(prettyNumber(num), style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (p.optBoolean("admin", false)) Surface(color = KeptGreen, shape = RoundedCornerShape(6.dp)) {
                                Text("Group Admin", style = MaterialTheme.typography.labelSmall, color = Color.White,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                            if (meAdmin && num != me) {
                                androidx.compose.foundation.layout.Box {
                                    IconButton(onClick = { menuFor = num }, enabled = !busy) { Icon(Icons.Filled.MoreVert, contentDescription = "Member options") }
                                    DropdownMenu(expanded = menuFor == num, onDismissRequest = { menuFor = null }) {
                                        if (p.optBoolean("admin", false)) {
                                            DropdownMenuItem(text = { Text("Remove admin") }, onClick = {
                                                menuFor = null; act("group_demote", JSONObject().put("numbers", JSONArray().put(num)))
                                            }, leadingIcon = { Icon(Icons.Filled.RemoveModerator, contentDescription = null) })
                                        } else {
                                            DropdownMenuItem(text = { Text("Make admin") }, onClick = {
                                                menuFor = null; act("group_promote", JSONObject().put("numbers", JSONArray().put(num)))
                                            }, leadingIcon = { Icon(Icons.Filled.AdminPanelSettings, contentDescription = null) })
                                        }
                                        DropdownMenuItem(text = { Text("Remove from group", color = MaterialTheme.colorScheme.error) }, onClick = {
                                            menuFor = null; removeFor = num
                                        }, leadingIcon = { Icon(Icons.Filled.GroupRemove, contentDescription = null, tint = MaterialTheme.colorScheme.error) })
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }

                if (meAdmin && showAdd) {
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            addNumber, { addNumber = it }, label = { Text("Add a member (phone number)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(enabled = !busy && digitsOf(addNumber).length in 10..15, onClick = {
                            val n = digitsOf(addNumber)
                            act("group_add", JSONObject().put("numbers", JSONArray().put(n))) { addNumber = ""; note = "Member added." }
                        }) { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add") }
                    }
                }
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = !busy, onClick = {
                        act("group_invite", JSONObject()) { r ->
                            val link = r.optString("link", "")
                            if (link.isBlank() || link.endsWith("/")) {
                                err = "WhatsApp did not give an invite link (are you an admin?)"
                            } else {
                                val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cb.setPrimaryClip(ClipData.newPlainText("Group invite link", link))
                                note = "Invite link copied: $link"
                            }
                        }
                    }) { Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy invite link") }
                }
                Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { confirmLeave = true }
                    .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null,
                        tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    Text("Exit group", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
                }
                Spacer(Modifier.height(16.dp))
                Text("MultiWA · by rajeshshop.in", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            }
        }
    }

    if (renaming) {
        AlertDialog(
            onDismissRequest = { renaming = false },
            icon = { Icon(Icons.Filled.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Rename group") },
            text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(enabled = renameText.isNotBlank(), onClick = {
                    renaming = false; act("group_rename", JSONObject().put("name", renameText.trim()))
                }) { Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
        )
    }
    removeFor?.let { num ->
        AlertDialog(
            onDismissRequest = { removeFor = null },
            icon = { Icon(Icons.Filled.GroupRemove, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Remove from group?") },
            text = { Text(prettyNumber(num) + " will be removed from this group.") },
            confirmButton = {
                TextButton(onClick = {
                    removeFor = null
                    act("group_remove", JSONObject().put("numbers", JSONArray().put(num)))
                }) { Icon(Icons.Filled.GroupRemove, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(6.dp)); Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removeFor = null }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
        )
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            icon = { Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Leave this group?") },
            text = { Text("You stop receiving its messages. You can be added again by an admin.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    scope.launch {
                        busy = true
                        try { runCommand(url, key, account, "group_leave", JSONObject().put("group", group)); onLeft() }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { err = e.message ?: "Could not leave"; busy = false }
                    }
                }) { Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(6.dp)); Text("Leave", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
        )
    }
}

// ------------------------------------------------------------------ my profile

@Composable
fun ProfileDialog(url: String, key: String, account: Int, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var about by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var avatarKey by remember { mutableStateOf("") }
    var pickedPreview by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }

    LaunchedEffect(account) {
        try {
            val r = runCommand(url, key, account, "profile_get")
            name = r.optString("name", "").take(25); about = r.optString("about", "").take(139)
            number = r.optString("number", ""); avatarKey = r.optString("avatar", "")
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            err = e.message ?: "Could not load the profile"
        }
    }

    fun save(kind: String, payload: JSONObject, ok: String) {
        scope.launch {
            busy = true; err = ""; msg = ""
            try { runCommand(url, key, account, kind, payload); msg = ok }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { err = e.message ?: "Failed" }
            busy = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true; err = ""; msg = ""
                try {
                    val bytes = readUriCapped(ctx, uri, 5L * 1024 * 1024)
                    pickedPreview = decodeScaled(bytes, 320)
                    // v1.63 ROOT CAUSE: raw PNG/large/EXIF photos were
                    // rejected by WhatsApp silently. Send a square
                    // 640x640 JPEG exactly like WhatsApp does.
                    val jpeg = withContext(Dispatchers.Default) {
                        val bmp = decodeScaled(bytes, 1280)
                            ?: throw Exception("Could not read that photo")
                        val side = minOf(bmp.width, bmp.height)
                        val square = android.graphics.Bitmap.createBitmap(bmp,
                            (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
                        val scaled = android.graphics.Bitmap.createScaledBitmap(square, 640, 640, true)
                        val out = java.io.ByteArrayOutputStream()
                        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
                        out.toByteArray()
                    }
                    val mkey = withContext(Dispatchers.IO) { uploadBytes(url, key, "profile.jpg", "image/jpeg", jpeg) }
                    runCommand(url, key, account, "profile_picture", JSONObject().put("media_key", mkey))
                    msg = "Profile picture updated."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    err = e.message ?: "Failed"
                }
                busy = false
            }
        }
    }

    // v1.61 WhatsApp-style profile: full screen, photo circle with
    // camera badge, Name / About / Phone rows like WhatsApp.
    var editingName by remember { mutableStateOf(false) }
    var editingAbout by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = { if (!busy) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().background(topBarColor()).statusBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (!busy) onClose() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = topBarText())
                    }
                    Text("Profile", color = topBarText(), style = MaterialTheme.typography.titleLarge,
                        fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding()) {
                    Spacer(Modifier.height(22.dp))
                    Box(Modifier.align(Alignment.CenterHorizontally)) {
                        val prev = pickedPreview
                        if (prev != null) {
                            androidx.compose.foundation.Image(prev.asImageBitmap(),
                                contentDescription = "New profile picture preview",
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier.size(150.dp).clip(CircleShape))
                        } else {
                            Avatar(number.ifBlank { name }, avatarKey, url, key, size = 150.dp,
                                initials = initialsOf(name.ifBlank { number.ifBlank { "Me" } }))
                        }
                        Box(Modifier.align(Alignment.BottomEnd).size(44.dp).clip(CircleShape)
                            .background(WaGreen)
                            .clickable(enabled = loaded && !busy) {
                                try { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                                catch (e: Exception) { err = "Photo picker could not open." }
                            }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.PhotoCamera, contentDescription = "Change profile picture",
                                tint = Color(0xFF002109), modifier = Modifier.size(22.dp))
                        }
                    }
                    if (!loaded && err.isEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.CenterHorizontally))
                    }
                    Spacer(Modifier.height(26.dp))
                    // Name row
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Person, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(18.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Name", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (editingName) {
                                OutlinedTextField(name, { name = it.take(25) }, singleLine = true,
                                    enabled = loaded && !busy, modifier = Modifier.fillMaxWidth(),
                                    supportingText = { Text("${name.length}/25") })
                            } else {
                                Text(name.ifBlank { "Add your name" }, style = MaterialTheme.typography.bodyLarge)
                                Text("This is not your username or PIN. This name will be visible to your WhatsApp contacts.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (editingName) {
                            TextButton(enabled = loaded && !busy && name.isNotBlank(), onClick = {
                                editingName = false
                                save("profile_name", JSONObject().put("name", name), "Name updated.")
                            }) { Text("Save") }
                        } else {
                            IconButton(onClick = { editingName = true }, enabled = loaded && !busy) {
                                Icon(Icons.Filled.Edit, contentDescription = "Edit name",
                                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(start = 60.dp, end = 20.dp))
                    // About row
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Info, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(18.dp))
                        Column(Modifier.weight(1f)) {
                            Text("About", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (editingAbout) {
                                OutlinedTextField(about, { about = it.take(139) },
                                    enabled = loaded && !busy, modifier = Modifier.fillMaxWidth(),
                                    supportingText = { Text("${about.length}/139") })
                            } else {
                                Text(about.ifBlank { "Hey there! I am using WhatsApp." },
                                    style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                        if (editingAbout) {
                            TextButton(enabled = loaded && !busy, onClick = {
                                editingAbout = false
                                save("profile_status", JSONObject().put("text", about), "About updated.")
                            }) { Text("Save") }
                        } else {
                            IconButton(onClick = { editingAbout = true }, enabled = loaded && !busy) {
                                Icon(Icons.Filled.Edit, contentDescription = "Edit about",
                                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(start = 60.dp, end = 20.dp))
                    // Phone row
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Phone, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(18.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Phone", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(if (number.isNotBlank()) maskNumber(number) else "—",
                                style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    if (busy) Text("Working…", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp))
                    if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp))
                    if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp))
                }
            }
        }
    }
}
