package com.example.messenger

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.security.SecureRandom
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics

// App PIN lock. The PIN itself is never stored: only a salted PBKDF2 hash
// (legacy salted SHA-256 hashes are upgraded on next successful unlock)
// in app-private SharedPreferences on this phone. It is never sent to the
// server or included in any backup. Forgot PIN = clear app data (which
// removes local chats; server backup can restore them after re-link).
object PinLock {
    private const val PREFS = "cfg"
    private const val HASH = "pin_hash"
    private const val SALT = "pin_salt"
    private const val LEN = "pin_len"
    private const val FAILS = "pin_fails"
    private const val LOCKED_UNTIL = "pin_locked_until"
    private const val LOCKED_UNTIL_ELAPSED = "pin_locked_until_elapsed"
    private const val PBKDF2_ITERATIONS = 120_000
    const val RESUME_LOCK_MS = 60_000L // lock again after 1 minute in background

    fun isSet(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(HASH, "").isNullOrEmpty().not()

    fun hash(saltHex: String, pin: String): String {
        val d = MessageDigest.getInstance("SHA-256")
        return d.digest((saltHex + ":" + pin).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun pbkdf2(saltHex: String, pin: String, iterations: Int): String {
        val salt = saltHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val spec = javax.crypto.spec.PBEKeySpec(
            pin.toCharArray(), salt, iterations, 256)
        val bytes = javax.crypto.SecretKeyFactory
            .getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun set(ctx: Context, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        val stored = "pbkdf2:" + PBKDF2_ITERATIONS + ":" + pbkdf2(salt, pin, PBKDF2_ITERATIONS)
        // commit(), not apply(): security state must survive an immediate kill.
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SALT, salt).putString(HASH, stored)
            .putInt(LEN, pin.length).remove(FAILS).remove(LOCKED_UNTIL)
            .remove(LOCKED_UNTIL_ELAPSED).commit()
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(HASH).remove(SALT).remove(LEN).remove(FAILS).remove(LOCKED_UNTIL)
            .remove(LOCKED_UNTIL_ELAPSED).commit()
    }

    // Stored PIN length (4-6) so a wrong PIN errors as soon as it is
    // complete, instead of silently waiting for 6 digits. 0 = legacy PIN
    // set before this was stored; learned on next successful unlock.
    fun pinLength(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(LEN, 0)

    fun lockedUntil(ctx: Context): Long {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wall = p.getLong(LOCKED_UNTIL, 0L)
        val elapsedUntil = p.getLong(LOCKED_UNTIL_ELAPSED, 0L)
        val now = System.currentTimeMillis()
        // Monotonic remaining time cannot be bypassed by moving the device
        // clock forward; capped at the max lockout so a reboot (elapsed
        // clock reset) can never lock for longer than 5 minutes.
        val wallRemaining = wall - now
        val elapsedRemaining = if (elapsedUntil > 0)
            elapsedUntil - android.os.SystemClock.elapsedRealtime() else 0L
        val remaining = maxOf(wallRemaining, elapsedRemaining)
            .coerceIn(0L, 5 * 60_000L)
        return if (remaining > 0) now + remaining else 0L
    }

    // Wrong-PIN lockout, persisted so restarting the app does not reset
    // it: 5 wrong tries -> 30s, doubling each further wrong try, max 5m.
    fun recordWrong(ctx: Context): Long {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fails = p.getInt(FAILS, 0) + 1
        val lockMs = if (fails >= 5)
            minOf(5 * 60_000L, 30_000L shl minOf(fails - 5, 4)) else 0L
        val until = if (lockMs > 0) System.currentTimeMillis() + lockMs else 0L
        val untilElapsed = if (lockMs > 0)
            android.os.SystemClock.elapsedRealtime() + lockMs else 0L
        p.edit().putInt(FAILS, fails).putLong(LOCKED_UNTIL, until)
            .putLong(LOCKED_UNTIL_ELAPSED, untilElapsed).commit()
        return until
    }

    fun recordRight(ctx: Context, pin: String) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = p.getString(HASH, "") ?: ""
        if (!stored.startsWith("pbkdf2:")) {
            // Upgrade a legacy fast hash to PBKDF2 now that the PIN is known.
            set(ctx, pin)
            return
        }
        p.edit().remove(FAILS).remove(LOCKED_UNTIL)
            .remove(LOCKED_UNTIL_ELAPSED).putInt(LEN, pin.length).commit()
    }

    fun verify(ctx: Context, pin: String): Boolean {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val salt = p.getString(SALT, "") ?: ""
        val stored = p.getString(HASH, "") ?: ""
        if (salt.isEmpty() || stored.isEmpty()) return false
        val candidate = if (stored.startsWith("pbkdf2:")) {
            val parts = stored.split(":")
            val iterations = parts.getOrNull(1)?.toIntOrNull() ?: return false
            val expected = parts.getOrNull(2) ?: return false
            return MessageDigest.isEqual(
                pbkdf2(salt, pin, iterations).toByteArray(), expected.toByteArray())
        } else hash(salt, pin)
        return MessageDigest.isEqual(candidate.toByteArray(), stored.toByteArray())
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
    modifier: Modifier = Modifier,
    keySize: Dp = 72.dp,
    enabled: Boolean = true
) {
    val gap = when { keySize < 66.dp -> 8.dp; keySize >= 88.dp -> 16.dp; else -> 12.dp }
    val rows = listOf(
        listOf('1', '2', '3'),
        listOf('4', '5', '6'),
        listOf('7', '8', '9')
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap),
        horizontalAlignment = Alignment.CenterHorizontally) {
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (d in row) PinKey(d.toString(), keySize, enabled) { onDigit(d) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(keySize))
            PinKey("0", keySize, enabled) { onDigit('0') }
            Box(
                Modifier.size(keySize).clip(CircleShape)
                    .semantics { role = Role.Button; contentDescription = "Delete digit" }
                    .clickable(enabled = enabled) { onBackspace() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Delete digit",
                    modifier = Modifier.size(when { keySize < 66.dp -> 24.dp; keySize >= 88.dp -> 34.dp; else -> 28.dp }),
                    tint = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun PinKey(label: String, keySize: Dp = 72.dp, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(keySize).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { role = Role.Button; contentDescription = label }
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = when { keySize < 66.dp -> 24.sp; keySize >= 88.dp -> 34.sp; keySize >= 76.dp -> 30.sp; else -> 28.sp }, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun PinLockScreen(onUnlock: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var lockedUntil by remember { mutableLongStateOf(PinLock.lockedUntil(ctx)) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val waitSec = ((lockedUntil - nowMs + 999) / 1000).coerceAtLeast(0)
    LaunchedEffect(lockedUntil) {
        while (System.currentTimeMillis() < lockedUntil) {
            nowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(500)
        }
        nowMs = System.currentTimeMillis()
    }
    val pinScope = androidx.compose.runtime.rememberCoroutineScope()
    var verifying by remember { mutableStateOf(false) }
    fun tryUnlock(candidate: String) {
        if (verifying || System.currentTimeMillis() < lockedUntil) return
        // Known PIN length: verify once, at full length (PBKDF2 is slow
        // on purpose; do not run it for every partial entry).
        val knownLen = PinLock.pinLength(ctx)
        if (knownLen in 4..6 && candidate.length < knownLen) return
        verifying = true
        pinScope.launch {
            kotlinx.coroutines.delay(150) // 6th dot paints before slow PBKDF2
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { PinLock.verify(ctx, candidate) }
            verifying = false
            if (ok) { PinLock.recordRight(ctx, candidate); onUnlock() }
            else {
            // Error as soon as the PIN is complete (stored length), or
            // at 6 digits for a legacy PIN whose length is unknown.
            val want = PinLock.pinLength(ctx)
            if (candidate.length >= maxOf(want, 4) && (want == 0 && candidate.length < 6).not()) {
                lockedUntil = PinLock.recordWrong(ctx)
                pin = ""
                error = if (lockedUntil > System.currentTimeMillis())
                    "Too many wrong PINs. Wait a little, then try again."
                else "Wrong PIN. Try again."
            }
            }
        }
    }
    // Lock screen only: lock icon, title, dots and a medium pad (max 76dp).
    // No account pill, no Unlock/Set PIN/Change tabs here - set/change
    // live in Settings (PinSettingsDialog).
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            val compact = maxHeight < 640.dp || fontScale > 1.15f
            // Pad as large as the screen allows without cutting off:
            // limited by width (3 keys + gaps + side padding) and by the
            // height left after icon/title/dots/error slot (4 rows + gaps).
            val byWidth = (maxWidth - 72.dp) / 3
            val byHeight = (maxHeight - if (compact) 300.dp else 340.dp) / 4
            val keySize = minOf(byWidth, byHeight).coerceIn(56.dp, 76.dp) // medium pad (owner: 88-96dp looked too big)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 28.dp, vertical = if (compact) 12.dp else 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    Modifier.size(if (compact) 56.dp else 80.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null,
                        modifier = Modifier.size(if (compact) 28.dp else 40.dp),
                        tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(if (compact) 12.dp else 22.dp))
                Text("Enter PIN to unlock", style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(6.dp))
                Text(if (waitSec > 0) "Locked. Try again in $waitSec seconds."
                    else "Unlocks automatically when your PIN is entered",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Spacer(Modifier.height(if (compact) 16.dp else 28.dp))
                PinDots(pin.length)
                // Fixed-height error slot: showing/hiding the message must never
                // move the pad up or down.
                Box(Modifier.fillMaxWidth().height(if (compact) 40.dp else 52.dp), contentAlignment = Alignment.Center) {
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
                PinPad(
                    onDigit = { d ->
                        if (pin.length < 6 && waitSec == 0L) {
                            error = ""
                            pin += d
                            if (pin.length >= 4) tryUnlock(pin)
                        }
                    },
                    onBackspace = { if (pin.isNotEmpty()) pin = pin.dropLast(1) },
                    keySize = keySize,
                    enabled = waitSec == 0L && !verifying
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
    fun verifyCurrent(): Boolean {
        if (System.currentTimeMillis() < PinLock.lockedUntil(ctx)) {
            msg = "Too many wrong PINs. Wait a little, then try again."
            entry = ""
            return false
        }
        return if (PinLock.verify(ctx, entry)) {
            PinLock.recordRight(ctx, entry); true
        } else {
            PinLock.recordWrong(ctx)
            entry = ""; msg = "Current PIN is wrong."
            false
        }
    }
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
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val compact = maxHeight < 620.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 28.dp, vertical = if (compact) 8.dp else 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = if (compact) Arrangement.Top else Arrangement.Center
            ) {
                Box(Modifier.size(if (compact) 48.dp else 72.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Lock, contentDescription = null,
                        modifier = Modifier.size(if (compact) 24.dp else 34.dp),
                        tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(if (compact) 8.dp else 16.dp))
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
                    onBackspace = { if (entry.isNotEmpty()) entry = entry.dropLast(1) },
                    keySize = if (compact) 56.dp else 72.dp
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Keep the PIN safe. If you forget it, the only way back is clearing MultiWA app data from phone Settings (server backup can then restore chats).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            }
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding()
                    .padding(horizontal = 28.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(999.dp),
                    onClick = {
                        if (entry.length < 4) { msg = "PIN must be 4-6 digits."; return@Button }
                        when (step) {
                            0 -> if (verifyCurrent()) { step = 1; entry = ""; msg = "" }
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
                    modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(999.dp),
                    onClick = {
                        if (entry.length < 4) { msg = "Enter your current PIN (4-6 digits)."; return@FilledTonalButton }
                        if (verifyCurrent()) {
                            PinLock.clear(ctx); isSet = false; entry = ""; msg = ""; onClose()
                        }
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
