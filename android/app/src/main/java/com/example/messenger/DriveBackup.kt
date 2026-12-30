package com.example.messenger

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

// Google Drive appDataFolder backup (the hidden per-app folder WhatsApp
// uses), scope drive.appdata only. Approach follows vaazh-studios/backupkit
// (Apache-2.0): silent Play Services AuthorizationClient token, one consent
// dialog, Drive REST over HttpURLConnection. BackupKit itself needs
// Kotlin 2.3 / AGP 9 / compileSdk 36, so it cannot be added to this
// project (Kotlin 2.0.21 / AGP 8.7.3 / compileSdk 34) without breaking the
// build; this is the same method implemented directly. No client id or
// secret in code: Google matches package name + signing SHA-1 registered
// in the owner's Google Cloud project. Until that one-time setup is done,
// authorize() fails with DEVELOPER_ERROR and the UI shows setup-needed
// with the exact SHA-1 to register (public fingerprint only).

object DriveBackup {
    const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    const val FILE_NAME = "multiwa-backup.json"

    sealed class Auth {
        data class Token(val accessToken: String) : Auth()
        data class NeedsConsent(val pendingIntent: android.app.PendingIntent) : Auth()
        data class SetupNeeded(val detail: String) : Auth()
        data class Failed(val detail: String) : Auth()
    }

    /** Blocking; call on IO. */
    fun authorize(ctx: Context): Auth {
        return try {
            val req = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(SCOPE)))
                .build()
            val result = Tasks.await(Identity.getAuthorizationClient(ctx).authorize(req))
            val pi = result.pendingIntent
            when {
                result.hasResolution() && pi != null -> Auth.NeedsConsent(pi)
                !result.accessToken.isNullOrBlank() -> Auth.Token(result.accessToken!!)
                else -> Auth.Failed("Google did not return a Drive token. Try again.")
            }
        } catch (e: ApiException) {
            // 10 = DEVELOPER_ERROR: package/SHA-1 not registered in Google
            // Cloud, or Drive API / OAuth consent not set up yet.
            if (e.statusCode == 10) Auth.SetupNeeded(
                "Google Drive setup is not finished for this app yet (error 10). " +
                "Register package com.multiwa.messenger with the SHA-1 below in Google Cloud, enable Drive API, then try again.")
            else Auth.Failed("Google Drive sign-in failed (error ${e.statusCode}). Check internet and Google Play services, then try again.")
        } catch (e: Exception) {
            Auth.Failed("Google Drive sign-in failed: ${e.message ?: "unknown error"}")
        }
    }

    /** Token from the consent-flow result intent; null if not granted. */
    fun tokenFromConsent(ctx: Context, data: android.content.Intent?): String? = try {
        Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(data).accessToken
    } catch (e: Exception) { null }

    /** Public signing-certificate SHA-1 fingerprint, for OAuth registration. */
    fun signingSha1(ctx: Context): String = try {
        val pm = ctx.packageManager
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES).signatures
        }
        val bytes = sigs?.firstOrNull()?.toByteArray()
        if (bytes == null) "" else MessageDigest.getInstance("SHA-1").digest(bytes)
            .joinToString(":") { "%02X".format(it) }
    } catch (e: Exception) { "" }

    private fun http(method: String, url: String, token: String,
                     body: ByteArray? = null, contentType: String? = null): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.setRequestProperty("Authorization", "Bearer $token")
        c.connectTimeout = 30000; c.readTimeout = 120000
        if (body != null) {
            c.doOutput = true
            if (contentType != null) c.setRequestProperty("Content-Type", contentType)
            c.outputStream.use { it.write(body) }
        }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() } ?: ""
        return code to text
    }

    private fun driveError(code: Int, text: String): String = when {
        code == 401 || code == 403 ->
            "Google Drive refused access ($code). The Drive permission may not be granted, or Drive API is not enabled in Google Cloud setup."
        code == 404 -> "No MultiWA backup found in Google Drive yet. Back up first."
        code == 429 -> "Google Drive is busy (rate limit). Wait a minute and try again."
        else -> "Google Drive error $code: ${text.take(200)}"
    }

    private fun findFileId(token: String): String? {
        val q = URLEncoder.encode("name='$FILE_NAME'", "UTF-8")
        val (code, text) = http("GET",
            "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&q=$q&fields=files(id,modifiedTime,size)",
            token)
        if (code !in 200..299) throw Exception(driveError(code, text))
        val files = JSONObject(text).optJSONArray("files")
        return if (files != null && files.length() > 0) files.getJSONObject(0).optString("id") else null
    }

    /** Upload (create or replace) the backup in appDataFolder. Blocking; IO. */
    fun upload(token: String, bytes: ByteArray): String {
        val existing = findFileId(token)
        if (existing != null) {
            val (code, text) = http("PATCH",
                "https://www.googleapis.com/upload/drive/v3/files/$existing?uploadType=media",
                token, bytes, "application/json")
            if (code !in 200..299) throw Exception(driveError(code, text))
            return "Backup saved to Google Drive (updated)."
        }
        val boundary = "multiwa-" + System.currentTimeMillis()
        val meta = JSONObject().put("name", FILE_NAME)
            .put("parents", org.json.JSONArray().put("appDataFolder")).toString()
        val body = ("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" + meta +
            "\r\n--$boundary\r\nContent-Type: application/json\r\n\r\n").toByteArray(Charsets.UTF_8) +
            bytes + "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        val (code, text) = http("POST",
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart",
            token, body, "multipart/related; boundary=$boundary")
        if (code !in 200..299) throw Exception(driveError(code, text))
        return "Backup saved to Google Drive."
    }

    /** Download the backup text, or throw with a clear message. Blocking; IO. */
    fun download(token: String): String {
        val id = findFileId(token) ?: throw Exception("No MultiWA backup found in Google Drive yet. Back up first.")
        val (code, text) = http("GET",
            "https://www.googleapis.com/drive/v3/files/$id?alt=media", token)
        if (code !in 200..299) throw Exception(driveError(code, text))
        if (text.isBlank()) throw Exception("Google Drive backup file is empty.")
        return text
    }
}
