package com.example.messenger

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

fun contactsVcf(contacts: List<SyncedContact>): String {
    val sb = StringBuilder()
    for (c in contacts.distinctBy { it.number }) {
        val num = c.number.filter { it.isDigit() }
        if (num.length < 10) continue // never invent a number (LID-only etc.)
        val name = c.name.replace("\\", "\\\\").replace("\n", " ").replace(";", "\\;").replace(",", "\\,")
        sb.append("BEGIN:VCARD\r\nVERSION:3.0\r\nFN:").append(name)
            .append("\r\nTEL;TYPE=CELL:+").append(num).append("\r\nEND:VCARD\r\n")
    }
    return sb.toString()
}

fun contactsCsv(contacts: List<SyncedContact>): String {
    fun esc(v: String) = "\"" + v.replace("\"", "\"\"") + "\""
    val sb = StringBuilder("Name,Phone\r\n")
    for (c in contacts.distinctBy { it.number }) {
        val num = c.number.filter { it.isDigit() }
        if (num.length < 10) continue
        sb.append(esc(c.name)).append(",").append(esc("+" + num)).append("\r\n")
    }
    return sb.toString()
}

// Contacts list from Baileys synced contacts only: WhatsApp syncs saved /
// push names from the primary phone to this linked device
// (messaging-history.set, contacts.upsert/update). MultiWA never reads the
// phone address book and needs no contacts permission.

data class SyncedContact(val name: String, val number: String, val avatar: String)

/** Display-name priority: saved name > push/notify name > number. */
fun contactDisplayName(saved: String, notify: String, number: String): String = when {
    saved.isNotBlank() -> saved
    notify.isNotBlank() -> notify
    else -> "+$number"
}

suspend fun fetchSyncedContacts(url: String, key: String, sel: Int): List<SyncedContact> {
    if (sel == 0) return emptyList()
    val text = withContext(Dispatchers.IO) { call(url, key, "GET", "/api/contacts?account=$sel") }
    val arr = JSONObject(text).optJSONArray("contacts") ?: return emptyList()
    val out = mutableListOf<SyncedContact>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val number = o.optString("number")
        if (number.isBlank()) continue
        val name = contactDisplayName(
            o.optString("saved_name"), o.optString("notify_name"), number
        )
        out += SyncedContact(name, number, if (o.isNull("avatar")) "" else o.optString("avatar"))
    }
    return out.distinctBy { it.number }.sortedBy { it.name.lowercase() }
}

@Composable
private fun ContactRows(
    contacts: List<SyncedContact>, url: String, key: String,
    maxHeight: androidx.compose.ui.unit.Dp,
    onPick: (number: String, name: String) -> Unit
) {
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = maxHeight)) {
        items(contacts, key = { it.number }) { c ->
            Row(
                Modifier.fillMaxWidth().clickable { onPick(c.number, c.name) }
                    .padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Avatar(c.number, c.avatar, url, key,
                    initials = c.name.removePrefix("+").take(1).uppercase().ifEmpty { "?" })
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("+" + c.number, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, softWrap = false)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

private const val EMPTY_CONTACTS_TEXT =
    "No synced contacts yet. Contacts appear here after the account is " +
        "linked and WhatsApp finishes syncing names from your main phone. " +
        "You can still chat by typing a number."

/** Compact contacts section inside the New chat screen. */
@Composable
fun SyncedContactsSection(
    url: String, key: String, sel: Int,
    onPick: (number: String, name: String) -> Unit
) {
    var contacts by remember(sel) { mutableStateOf<List<SyncedContact>?>(null) }
    var filter by remember { mutableStateOf("") }
    LaunchedEffect(sel) {
        contacts = try { fetchSyncedContacts(url, key, sel) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { emptyList() }
    }
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Contacts, contentDescription = null,
                    modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Contacts", fontWeight = FontWeight.SemiBold,
                    maxLines = 1, softWrap = false)
            }
            val list = contacts
            when {
                list == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Loading contacts…")
                }
                list.isEmpty() -> Text(
                    EMPTY_CONTACTS_TEXT,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> {
                    val shown = list.filter {
                        filter.isBlank() ||
                            it.name.contains(filter.trim(), ignoreCase = true) ||
                            it.number.contains(filter.trim())
                    }
                    OutlinedTextField(
                        filter, { filter = it },
                        singleLine = true,
                        label = { Text("Search contacts") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "${shown.size} contact${if (shown.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (shown.isEmpty()) Text(
                        "No contacts match \"$filter\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    ) else ContactRows(shown, url, key, 340.dp, onPick)
                }
            }
        }
    }
}

/** Full separate list of all synced contact names (three-dot → Contacts). */
@Composable
fun ContactsDialog(
    url: String, key: String, sel: Int,
    onPick: (number: String, name: String) -> Unit,
    onClose: () -> Unit
) {
    var contacts by remember(sel) { mutableStateOf<List<SyncedContact>?>(null) }
    var filter by remember { mutableStateOf("") }
    LaunchedEffect(sel) {
        contacts = try { fetchSyncedContacts(url, key, sel) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { emptyList() }
    }
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Filled.Contacts, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Contacts") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val list = contacts
                when {
                    list == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Loading contacts…")
                    }
                    list.isEmpty() -> Text(
                        EMPTY_CONTACTS_TEXT,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    else -> {
                        val shown = list.filter {
                            filter.isBlank() ||
                                it.name.contains(filter.trim(), ignoreCase = true) ||
                                it.number.contains(filter.trim())
                        }
                        OutlinedTextField(
                            filter, { filter = it },
                            singleLine = true,
                            label = { Text("Search contacts") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "${shown.size} contact${if (shown.size == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (shown.isEmpty()) Text(
                            "No contacts match \"$filter\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ) else ContactRows(shown, url, key, 460.dp) { num, name ->
                            onPick(num, name); onClose()
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Close", maxLines = 1, softWrap = false)
            }
        }
    )
}

// ------------------------------------------------------------------ Select contact (Stitch)
@Composable
fun SelectContactScreen(
    url: String, key: String, sel: Int, accountName: String,
    onAccount: () -> Unit, onBack: () -> Unit,
    onPick: (number: String, name: String) -> Unit,
    onProfile: (number: String, name: String, avatar: String) -> Unit = { _, _, _ -> },
    onNewGroup: () -> Unit, onBroadcast: () -> Unit,
    onMessageNumber: (String) -> Unit, checking: Boolean = false
) {
    var contacts by remember(sel) { mutableStateOf<List<SyncedContact>?>(null) }
    var filter by remember { mutableStateOf("") }
    var showNumber by remember { mutableStateOf(false) }
    var numberText by remember { mutableStateOf("") }
    LaunchedEffect(sel) {
        contacts = try { fetchSyncedContacts(url, key, sel) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { emptyList() }
    }
    val list = contacts ?: emptyList()
    val shown = list.filter {
        filter.isBlank() || it.name.contains(filter.trim(), ignoreCase = true) || it.number.contains(filter.trim())
    }
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(Modifier.fillMaxSize()) {
            val dlCtx = LocalContext.current
            val dlScope = rememberCoroutineScope()
            var dlFormat by remember { mutableStateOf("vcf") }
            val saveContacts = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("*/*")) { uri ->
                if (uri != null) dlScope.launch {
                    try {
                        val text = if (dlFormat == "csv") contactsCsv(list) else contactsVcf(list)
                        withContext(Dispatchers.IO) {
                            dlCtx.contentResolver.openOutputStream(uri)?.use {
                                it.write(text.toByteArray(Charsets.UTF_8))
                            } ?: throw Exception("Could not open that file")
                        }
                        android.widget.Toast.makeText(dlCtx,
                            "Contacts saved (${list.size})", android.widget.Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(dlCtx,
                            "Could not save contacts", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            DesignHeader("Select contact",
                subtitle = if (contacts == null) "Loading…" else "${list.size} contacts" +
                    if (accountName.isNotBlank()) " · $accountName" else "",
                accountName = accountName, onAccount = onAccount, onBack = onBack) {
                if (list.isNotEmpty()) {
                    androidx.compose.material3.IconButton(onClick = {
                        dlFormat = "vcf"
                        try { saveContacts.launch("multiwa-contacts-" +
                            accountName.ifBlank { "account" }.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".vcf") }
                        catch (e: Exception) { }
                    }) {
                        Icon(Icons.Filled.Download, contentDescription = "Download contacts (VCF)",
                            tint = topBarText())
                    }
                }
            }
            if (list.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = {
                            dlFormat = "vcf"
                            try { saveContacts.launch("multiwa-contacts-" +
                                accountName.ifBlank { "account" }.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".vcf") }
                            catch (e: Exception) { }
                        },
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp)) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Download VCF", maxLines = 1, softWrap = false)
                    }
                    androidx.compose.material3.OutlinedButton(
                        onClick = {
                            dlFormat = "csv"
                            try { saveContacts.launch("multiwa-contacts-" +
                                accountName.ifBlank { "account" }.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".csv") }
                            catch (e: Exception) { }
                        },
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp)) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Download CSV", maxLines = 1, softWrap = false)
                    }
                    androidx.compose.material3.OutlinedButton(
                        onClick = {
                            try {
                                val file = java.io.File(dlCtx.cacheDir, "multiwa-contacts.vcf")
                                file.writeText(contactsVcf(list), Charsets.UTF_8)
                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                    dlCtx, dlCtx.packageName + ".fileprovider", file)
                                val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                    type = "text/x-vcard"
                                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                dlCtx.startActivity(android.content.Intent.createChooser(
                                    intent, "Share contacts (${accountName.ifBlank { "MultiWA" }})"))
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(dlCtx,
                                    "Could not share contacts", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp)) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share", maxLines = 1, softWrap = false)
                    }
                }
            }
            SearchPill(filter, { filter = it })
            LazyColumn(Modifier.weight(1f)) {
                item {
                    @Composable
                    fun ActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
                                  sub: String = "", act: () -> Unit) {
                        Row(
                            Modifier.fillMaxWidth().clickable { act() }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(WaGreen),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(icon, contentDescription = null,
                                    tint = androidx.compose.ui.graphics.Color(0xFF002109),
                                    modifier = Modifier.size(24.dp))
                            }
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(label, style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold)
                                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    ActionRow(Icons.Filled.GroupAdd, "New group") { onNewGroup() }
                    ActionRow(Icons.Filled.Campaign, "New broadcast") { onBroadcast() }
                    ActionRow(Icons.Filled.Dialpad, "Message a number",
                        "Start chat without saving contact") { showNumber = !showNumber }
                    if (showNumber) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            OutlinedTextField(
                                numberText, { numberText = it.filter { c -> c.isDigit() }.take(15) },
                                singleLine = true, label = { Text("Mobile number") },
                                placeholder = { Text("9876543210") },
                                supportingText = { Text("10-digit number: +91 is added automatically") },
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone),
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            androidx.compose.material3.Button(
                                enabled = !checking && numberText.length >= 10,
                                onClick = { onMessageNumber(numberText) },
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp),
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                    containerColor = WaGreen,
                                    contentColor = androidx.compose.ui.graphics.Color(0xFF002109))
                            ) {
                                Icon(Icons.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(if (checking) "Checking..." else "Start chat",
                                    maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    Text("Contacts on WhatsApp", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                    if (contacts == null) {
                        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
                            Spacer(Modifier.width(12.dp)); Text("Loading contacts…")
                        }
                    } else if (list.isEmpty()) {
                        Text(EMPTY_CONTACTS_TEXT, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp))
                    } else if (shown.isEmpty()) {
                        Text("No contacts match \"$filter\".", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
                items(shown, key = { it.number }) { c ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(c.number, c.name) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(c.number, c.avatar, url, key, size = 48.dp, initials = initialsOf(c.name), onClick = { onProfile(c.number, c.name, c.avatar) })
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(prettyNumber(c.number), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(start = 82.dp, end = 16.dp))
                }
            }
        }
    }
}
