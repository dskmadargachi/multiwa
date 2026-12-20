package com.example.messenger

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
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

@Composable
fun PinLockScreen(onUnlock: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var tries by remember { mutableIntStateOf(0) }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(28.dp),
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
            Text("MultiWA is locked", style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(6.dp))
            Text("Enter your PIN to open the app.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(22.dp))
            OutlinedTextField(
                pin, { pin = it.filter { c -> c.isDigit() }.take(6); error = "" },
                singleLine = true,
                label = { Text("PIN") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            if (error.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(error, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(18.dp))
            Button(
                enabled = pin.length >= 4,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp),
                onClick = {
                    if (PinLock.verify(ctx, pin)) onUnlock()
                    else {
                        tries++
                        pin = ""
                        error = if (tries >= 5)
                            "Wrong PIN. Forgot it? Clear MultiWA app data from phone Settings, then restore from server backup."
                        else "Wrong PIN. Try again."
                    }
                }
            ) {
                Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Unlock", maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun PinSettingsDialog(onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var isSet by remember { mutableStateOf(PinLock.isSet(ctx)) }
    var current by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("PIN lock") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (isSet) "PIN lock is ON. The app locks when opened and after 1 minute in the background."
                    else "Set a 4-6 digit PIN. The app will ask for it when opened and after 1 minute in the background.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (isSet) OutlinedTextField(
                    current, { current = it.filter { c -> c.isDigit() }.take(6) }, singleLine = true,
                    label = { Text("Current PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    newPin, { newPin = it.filter { c -> c.isDigit() }.take(6) }, singleLine = true,
                    label = { Text(if (isSet) "New PIN" else "PIN (4-6 digits)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    confirm, { confirm = it.filter { c -> c.isDigit() }.take(6) }, singleLine = true,
                    label = { Text("Type PIN again") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Keep the PIN safe. If you forget it, the only way back is clearing MultiWA app data from phone Settings (server backup can then restore chats).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp),
                    onClick = {
                        when {
                            isSet && !PinLock.verify(ctx, current) -> msg = "Current PIN is wrong."
                            !PinLock.validPin(newPin) -> msg = "PIN must be 4-6 digits."
                            newPin != confirm -> msg = "Both PINs do not match. Type again."
                            else -> {
                                PinLock.set(ctx, newPin)
                                isSet = true; current = ""; newPin = ""; confirm = ""; msg = ""
                                onClose()
                            }
                        }
                    }
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (isSet) "Change PIN" else "Turn on PIN lock", maxLines = 1, softWrap = false,
                        fontWeight = FontWeight.SemiBold)
                }
                if (isSet) FilledTonalButton(
                    modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
                    onClick = {
                        if (PinLock.verify(ctx, current)) {
                            PinLock.clear(ctx); isSet = false; current = ""; msg = ""; onClose()
                        } else msg = "Type the current PIN above to turn PIN lock off."
                    }
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Turn off PIN lock", maxLines = 1, softWrap = false)
                }
                TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End)) {
                    Text("Close", maxLines = 1, softWrap = false)
                }
            }
        }
    )
}
