package com.example.messenger

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Quick replies: saved common replies, stored only on this phone
// (app-private preferences, never sent to any server). Tap one in a chat
// to drop it into the message box; edit before sending if needed.

private const val QR_PREFS = "quick_replies"
private const val QR_KEY = "items"

fun loadQuickReplies(ctx: Context): List<String> = try {
    val raw = ctx.getSharedPreferences(QR_PREFS, Context.MODE_PRIVATE).getString(QR_KEY, null)
    if (raw.isNullOrBlank()) emptyList()
    else JSONArray(raw).let { arr -> List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() } }
} catch (e: Exception) { emptyList() }

fun saveQuickReplies(ctx: Context, items: List<String>) {
    try {
        ctx.getSharedPreferences(QR_PREFS, Context.MODE_PRIVATE).edit()
            .putString(QR_KEY, JSONArray(items).toString()).apply()
    } catch (e: Exception) { /* keep UI working */ }
}

@Composable
fun QuickRepliesDialog(onPick: (String) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf(loadQuickReplies(ctx)) }
    var draft by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Filled.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Quick replies") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (items.isEmpty()) {
                    Text(
                        "No saved replies yet. Add common replies below, then tap one " +
                            "to put it in the message box.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(items) { item ->
                            Row(
                                Modifier.fillMaxWidth().clickable { onPick(item) }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Bolt, contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(10.dp))
                                Text(item, modifier = Modifier.weight(1f),
                                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                                IconButton(onClick = {
                                    items = items - item
                                    saveQuickReplies(ctx, items)
                                }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete reply",
                                        modifier = Modifier.size(20.dp))
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        draft, { draft = it },
                        label = { Text("New quick reply") },
                        maxLines = 3,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        enabled = draft.isNotBlank(),
                        onClick = {
                            val v = draft.trim()
                            if (v.isNotEmpty() && v !in items) {
                                items = items + v
                                saveQuickReplies(ctx, items)
                            }
                            draft = ""
                        }
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add", maxLines = 1, softWrap = false)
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

// Message search inside the open chat: searches the messages already loaded
// for this thread (text bodies), newest first, with date and direction.
@Composable
fun MessageSearchDialog(msgs: List<Msg>, url: String = "", key: String = "",
    account: Int = 0, openNumber: String = "",
    onPick: (Msg) -> Unit = {}, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var serverResults by remember { mutableStateOf<List<Pair<Msg, String>>?>(null) }
    // Search ALL messages on the phone (not only the loaded 100), in
    // this chat first; tapping a result jumps to that message.
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2 || url.isBlank() || account == 0) { serverResults = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(350)
        try {
            val j = withContext(Dispatchers.IO) {
                org.json.JSONObject(call(url, key, "GET",
                    "/api/search?account=$account&q=" + java.net.URLEncoder.encode(q, "UTF-8")))
            }
            val a = j.optJSONArray("messages")
            serverResults = if (a == null) emptyList() else List(a.length()) { i ->
                val o = a.getJSONObject(i); parseMsg(o) to o.optString("chat_name", "")
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { serverResults = null }
    }
    val local = remember(query, msgs) {
        if (query.isBlank()) emptyList()
        else msgs.filter { it.body.contains(query.trim(), ignoreCase = true) }
    }
    val results = serverResults?.map { it.first } ?: local
    val chatNames = serverResults?.associate { it.first.id to it.second } ?: emptyMap()
    val fmt = remember { SimpleDateFormat("d MMM, h:mm a", Locale.US) }
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Search messages") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    query, { query = it },
                    singleLine = true,
                    label = { Text("Search all messages") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth()
                )
                when {
                    query.isBlank() -> Text(
                        "Type a word to find messages in all chats on this account. Tap a result to jump to it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    results.isEmpty() -> Text(
                        "No messages match \"$query\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    else -> {
                        Text(
                            "${results.size} message${if (results.size == 1) "" else "s"} found",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                            items(results, key = { it.id }) { m ->
                                Column(Modifier.fillMaxWidth().clickable { onPick(m) }
                                    .padding(vertical = 8.dp)) {
                                    Text(m.body, maxLines = 4, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        (chatNames[m.id]?.takeIf { it.isNotBlank() }
                                            ?: convTitle(m.number, "")) + " · " +
                                            (if (m.dir == "out") "You · " else "Them · ") +
                                            fmt.format(Date(m.ts)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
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
