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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Search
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
    return out.sortedBy { it.name.lowercase() }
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
