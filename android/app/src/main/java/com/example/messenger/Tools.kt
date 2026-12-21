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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

@Composable
fun SpecialCard(m: Msg, onOpenChat: (String) -> Unit) {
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
                TextButton(onClick = {
                    try {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lng?q=$lat,$lng(" + Uri.encode(name.ifBlank { "Location" }) + ")")))
                    } catch (e: Exception) {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=$lat,$lng")))
                    }
                }) { Icon(Icons.Filled.Map, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Open in Maps") }
            }
        }
        "contact" -> {
            val name = data.optString("name", "Contact")
            val num = Regex("TEL[^:]*:([+\\d\\s-]+)").find(data.optString("vcard", ""))?.groupValues?.get(1)?.trim() ?: ""
            Column {
                SpecialHeader(Icons.Filled.Person, Color(0xFF1565C0), name, num)
                if (digitsOf(num).length >= 10) TextButton(onClick = { onOpenChat(digitsOf(num)) }) { Icon(Icons.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Message") }
            }
        }
        "poll" -> {
            val q = data.optString("q", "Poll")
            val opts = data.optJSONArray("options") ?: JSONArray()
            Column {
                SpecialHeader(Icons.Filled.Poll, Color(0xFFEF6C00), q, "Poll")
                for (i in 0 until opts.length()) {
                    Surface(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.padding(top = 6.dp).fillMaxWidth()
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.RadioButtonUnchecked, contentDescription = null,
                                modifier = Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Text(opts.optString(i))
                        }
                    }
                }
                Text(
                    "Poll (votes are not shown in this app)",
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
                        else permission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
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
                onClick = { onSend(lat!!, lng!!, name.trim()) }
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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
fun NewGroupDialog(onCreate: (String, List<String>) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var numbers by remember { mutableStateOf("") }
    val list = numbers.split(Regex("[,;\\s]+")).map { digitsOf(it) }.filter { it.length in 10..15 }
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Filled.Groups, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("New group") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Group name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    numbers, { numbers = it }, label = { Text("Phone numbers") }, minLines = 2,
                    placeholder = { Text("9876543210, 9123456789") }, modifier = Modifier.fillMaxWidth()
                )
                Text("${list.size} valid number(s). People whose privacy settings block group invites cannot be added.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank() && list.isNotEmpty(), onClick = { onCreate(name.trim(), list) }) { Icon(Icons.Filled.Groups, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Create") } },
        dismissButton = { TextButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupInfoSheet(url: String, key: String, account: Int, group: String, onClose: () -> Unit, onLeft: () -> Unit) {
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

    ModalBottomSheet(onDismissRequest = onClose, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(data?.optString("name", "Group") ?: "Group", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (meAdmin) IconButton(onClick = { renameText = data?.optString("name", "") ?: ""; renaming = true }) {
                    Icon(Icons.Filled.Edit, contentDescription = "Rename group")
                }
            }
            if (data == null && err.isEmpty()) Text("Loading...", color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            val desc = data?.optString("desc", "") ?: ""
            if (desc.isNotBlank()) Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))

            if (data != null) {
                Text("${people.length()} members", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                val rows = List(people.length()) { people.getJSONObject(it) }
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(rows, key = { it.optString("number") }) { p ->
                        val num = p.optString("number")
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    (p.optString("name", "").ifBlank { "+$num" }) + if (num == me) " (you)" else "",
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                if (p.optString("name", "").isNotBlank()) Text("+$num", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (p.optBoolean("admin", false)) Surface(color = KeptGreen, shape = RoundedCornerShape(6.dp)) {
                                Text("Admin", style = MaterialTheme.typography.labelSmall, color = Color.White,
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
                                            menuFor = null; act("group_remove", JSONObject().put("numbers", JSONArray().put(num)))
                                        }, leadingIcon = { Icon(Icons.Filled.GroupRemove, contentDescription = null, tint = MaterialTheme.colorScheme.error) })
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }

                if (meAdmin) {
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
                            val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("Group invite link", link))
                            note = "Invite link copied: $link"
                        }
                    }) { Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy invite link") }
                    TextButton(enabled = !busy, onClick = { confirmLeave = true }) { Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(6.dp)); Text("Leave group", color = MaterialTheme.colorScheme.error) }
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
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }

    LaunchedEffect(account) {
        try {
            val r = runCommand(url, key, account, "profile_get")
            name = r.optString("name", ""); about = r.optString("about", ""); number = r.optString("number", "")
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
                    val bytes = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
                    if (bytes.size > 5 * 1024 * 1024) throw Exception("Picture too large (max 5 MB)")
                    val mkey = withContext(Dispatchers.IO) { uploadBytes(url, key, "profile.jpg", ctx.contentResolver.getType(uri) ?: "image/jpeg", bytes) }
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

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        icon = { Icon(Icons.Filled.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("My profile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!loaded && err.isEmpty()) Text("Loading...", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (number.isNotBlank()) Text("Phone number: +$number", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(name, { name = it }, label = { Text("Name (max 25)") }, singleLine = true, enabled = loaded && !busy, modifier = Modifier.fillMaxWidth())
                Row { TextButton(enabled = loaded && !busy && name.isNotBlank(), onClick = { save("profile_name", JSONObject().put("name", name), "Name updated.") }) { Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Save name") } }
                OutlinedTextField(about, { about = it }, label = { Text("About") }, enabled = loaded && !busy, modifier = Modifier.fillMaxWidth())
                Row { TextButton(enabled = loaded && !busy, onClick = { save("profile_status", JSONObject().put("text", about), "About updated.") }) { Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Save about") } }
                TextButton(enabled = loaded && !busy, onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Icon(Icons.Filled.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Change profile picture") }
                if (busy) Text("Working...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onClose, enabled = !busy) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Close") } }
    )
}
