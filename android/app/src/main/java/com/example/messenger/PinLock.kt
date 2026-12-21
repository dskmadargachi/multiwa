package com.example.messenger

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.security.MessageDigest
import java.security.SecureRandom

// App PIN lock. The PIN itself is never stored: only a salted SHA-256 hash
// in app-private SharedPreferences on this phone. It is never sent to the
// server or included in any backup. Forgot PIN = clear app data (which
// removes local chats; server backup can restore them after re-link).
object PinLock {
    private const val PREFS = "cfg"
    private const val HASH = "pin_hash"
    private const val SALT = "pin_salt"
    const val RESUME_LOCK_MS = 60_000L // lock again after 1 minute in background

    fun isSet(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(HASH, "").isNullOrEmpty().not()

    fun hash(saltHex: String, pin: String): String {
        val d = MessageDigest.getInstance("SHA-256")
        return d.digest((saltHex + ":" + pin).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun set(ctx: Context, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SALT, salt).putString(HASH, hash(salt, pin)).apply()
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(HASH).remove(SALT).apply()
    }

    fun verify(ctx: Context, pin: String): Boolean {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val salt = p.getString(SALT, "") ?: ""
        val stored = p.getString(HASH, "") ?: ""
        if (salt.isEmpty() || stored.isEmpty()) return false
        return MessageDigest.isEqual(hash(salt, pin).toByteArray(), stored.toByteArray())
    }

    fun validPin(pin: String): Boolean = pin.length in 4..6 && pin.all { it.isDigit() }
}


// Inbuilt numeric PIN pad: no system keyboard ever opens for PIN entry.
@Composable
fun PinDots(length: Int, max: Int = 6) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(max) { i ->
            Box(
                Modifier.size(14.dp).clip(CircleShape)
                    .background(
                        if (i < length) MaterialTheme.colorScheme.primary
                        else Color.Transparent
                    )
                    .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
            )
        }
    }
}

@Composable
fun PinPad(
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rows = listOf(
        listOf('1', '2', '3'),
        listOf('4', '5', '6'),
        listOf('7', '8', '9')
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (d in row) PinKey(d.toString()) { onDigit(d) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(72.dp))
            PinKey("0") { onDigit('0') }
            Box(
                Modifier.size(72.dp).clip(CircleShape)
                    .clickable { onBackspace() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Delete digit",
                    modifier = Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun PinKey(label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(72.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 28.sp, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun PinLockScreen(accountName: String = "", onUnlock: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var tries by remember { mutableIntStateOf(0) }
    fun tryUnlock(candidate: String) {
        if (PinLock.verify(ctx, candidate)) onUnlock()
        else if (candidate.length >= 6) {
            tries++
            pin = ""
            error = if (tries >= 5)
                "Wrong PIN. Forgot it? Clear MultiWA app data from phone Settings, then restore from server backup."
            else "Wrong PIN. Try again."
        }
    }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (accountName.isNotBlank()) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(16.dp),
                    horizontalArrangement = Arrangement.End) { AccountPill(accountName) {} }
            }
            // Design tabs: Unlock / Set PIN / Change (Unlock is the live one here)
            Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Unlock", "Set PIN", "Change").forEachIndexed { i, label ->
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(999.dp))
                        .background(if (i == 0) MaterialTheme.colorScheme.primary else Color.Transparent)
                        .padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text(label, maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold,
                            color = if (i == 0) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier.size(72.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(34.dp),
                    tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(20.dp))
            Text("Enter PIN to unlock", style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(6.dp))
            Text("Unlocks automatically when 4 digits are entered",
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(26.dp))
            PinDots(pin.length)
            // Fixed-height error slot: showing/hiding the message must never
            // move the pad up or down.
            Box(Modifier.fillMaxWidth().height(52.dp), contentAlignment = Alignment.Center) {
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
            PinPad(
                onDigit = { d ->
                    if (pin.length < 6) {
                        error = ""
                        pin += d
                        if (pin.length >= 4) tryUnlock(pin)
                    }
                },
                onBackspace = { if (pin.isNotEmpty()) pin = pin.dropLast(1) }
            )
        }
        }
    }
}

@Composable
fun PinSettingsDialog(onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var isSet by remember { mutableStateOf(PinLock.isSet(ctx)) }
    // Step flow on the inbuilt pad: current (if set) -> new -> confirm.
    var step by remember { mutableIntStateOf(if (isSet) 0 else 1) }
    var entry by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    val stepTitle = when (step) {
        0 -> "Enter current PIN"
        1 -> if (isSet) "Enter new PIN (4-6 digits)" else "Set a PIN (4-6 digits)"
        else -> "Enter the PIN again"
    }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            DesignHeader("PIN lock", onBack = onClose)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Set PIN", "Change").forEachIndexed { i, label ->
                    val active = if (isSet) i == 1 else i == 0
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(999.dp))
                        .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
                        .padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text(label, maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold,
                            color = if (active) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(Modifier.size(72.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(34.dp),
                        tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    if (isSet) "PIN lock is ON. The app locks when opened and after 1 minute in the background."
                    else "The app will ask for this PIN when opened and after 1 minute in the background.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Text(stepTitle, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface)
                PinDots(entry.length)
                Box(Modifier.fillMaxWidth().height(36.dp), contentAlignment = Alignment.Center) {
                    if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                }
                PinPad(
                    onDigit = { d -> if (entry.length < 6) { entry += d; msg = "" } },
                    onBackspace = { if (entry.isNotEmpty()) entry = entry.dropLast(1) }
                )
                Text(
                    "Keep the PIN safe. If you forget it, the only way back is clearing MultiWA app data from phone Settings (server backup can then restore chats).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
                Spacer(Modifier.height(20.dp))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = entry.length >= 4,
                    modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(999.dp),
                    onClick = {
                        when (step) {
                            0 -> if (PinLock.verify(ctx, entry)) { step = 1; entry = ""; msg = "" }
                                 else { entry = ""; msg = "Current PIN is wrong." }
                            1 -> if (PinLock.validPin(entry)) { newPin = entry; step = 2; entry = ""; msg = "" }
                                 else msg = "PIN must be 4-6 digits."
                            else -> if (entry == newPin) {
                                PinLock.set(ctx, newPin)
                                isSet = true; entry = ""; newPin = ""; msg = ""
                                onClose()
                            } else { step = 1; entry = ""; newPin = ""; msg = "Both PINs do not match. Start again." }
                        }
                    }
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when (step) { 0 -> "Continue"; 1 -> "Continue"; else -> if (isSet) "Change PIN" else "Turn on PIN lock" },
                        maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold
                    )
                }
                if (isSet && step == 0) FilledTonalButton(
                    enabled = entry.length >= 4,
                    modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(999.dp),
                    onClick = {
                        if (PinLock.verify(ctx, entry)) {
                            PinLock.clear(ctx); isSet = false; entry = ""; msg = ""; onClose()
                        } else { entry = ""; msg = "Current PIN is wrong." }
                    }
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Turn off PIN lock", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
