package com.talkora.core.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.talkora.core.contracts.AppWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** What Android said about the install it was handed. */
internal object InstallStatus {
    /** A message when Android refused or the person cancelled; null once shown. */
    val failure = MutableStateFlow<String?>(null)
    /** Android's confirmation screen, launched directly by the foreground Activity. */
    val confirmIntent = MutableStateFlow<Intent?>(null)
}

/**
 * Downloads a Relay APK, makes sure it is Relay itself, newer, and signed with the key this copy was signed with,
 * then gives it to Android's installer. Android still shows its own install screen; nothing installs silently
 * unless Android allows it (an app updating itself, Android 12 and later).
 */
internal class ApkInstaller(private val context: Context) {

    fun needsInstallPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /** Fallback foreground installer intent via FileProvider when PackageInstaller needs manual re-triggering. */
    fun viewInstallIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        }
    }

    suspend fun download(url: String, into: File, onProgress: (Float?) -> Unit): File = withContext(Dispatchers.IO) {
        require(url.startsWith("https://github.com/")) { "Only Relay's GitHub releases are downloaded." }
        into.mkdirs()
        into.listFiles()?.forEach { it.delete() }
        val part = File(into, "relay.apk.part")
        val done = File(into, "relay.apk")
        val connection = openDownloadConnection(url)
        try {
            val total = connection.contentLengthLong.takeIf { it > 0 }
            if (total != null && total > MAX_BYTES) throw IOException("too large")
            onProgress(if (total == null) null else 0f)
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var read = 0L
                    var shown = -1
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        read += n
                        if (read > MAX_BYTES) throw IOException("too large")
                        if (total != null) {
                            val percent = (read * 100 / total).toInt()
                            if (percent != shown) { shown = percent; onProgress(read.toFloat() / total) }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            connection.disconnect()
        }
        if (!part.renameTo(done)) {
            part.delete()
            throw IOException("rename failed")
        }
        done
    }

    private fun openDownloadConnection(initialUrl: String): HttpURLConnection {
        var current = URL(initialUrl)
        repeat(MAX_REDIRECTS + 1) {
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT
                readTimeout = READ_TIMEOUT
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Relay-Android")
                setRequestProperty("Accept", "application/octet-stream")
            }
            val code = conn.responseCode
            if (code == 200) return conn
            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IOException("Missing redirect target")
                val next = URL(current, location)
                if (!isAllowedDownloadHost(next)) throw IOException("Untrusted redirect host")
                current = next
            } else {
                conn.disconnect()
                throw IOException("HTTP $code")
            }
        }
        throw IOException("Too many redirects")
    }

    private fun isAllowedDownloadHost(url: URL): Boolean {
        if (!url.protocol.equals("https", ignoreCase = true)) return false
        val host = url.host.lowercase()
        return host == "github.com" || host.endsWith(".github.com") || host.endsWith(".githubusercontent.com")
    }

    /** Null when [apk] may be installed; otherwise what to tell the person. */
    fun problem(apk: File): String? {
        val pm = context.packageManager
        val archive = archiveInfo(pm, apk) ?: return "The download didn't finish properly. Try again."
        if (archive.packageName != context.packageName) return "That download isn't Relay, so it wasn't installed."
        val installed = pm.getPackageInfo(context.packageName, signatureFlags())
        if (versionOf(archive) <= versionOf(installed)) return "You already have this version of Relay."
        val theirs = signers(archive)
        val ours = signers(installed)
        if (theirs.isEmpty() || theirs != ours) return "That download isn't signed by Relay, so it wasn't installed."
        return null
    }

    fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            // Once Relay has installed itself before, Android 12+ can update it without asking again.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("relay.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val callback = Intent(context, UpdateInstallReceiver::class.java).setPackage(context.packageName)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, id, callback, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(pm: PackageManager, apk: File): PackageInfo? =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(signatureFlags().toLong()))
        } else {
            pm.getPackageArchiveInfo(apk.path, signatureFlags())
        }

    @Suppress("DEPRECATION")
    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun versionOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    /** SHA-256 of each signing certificate. */
    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val certs = if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
            info.signingInfo!!.let { s ->
                s.apkContentsSigners?.takeIf { it.isNotEmpty() } ?: s.signingCertificateHistory
            }
        } else {
            info.signatures
        }
        val sha = MessageDigest.getInstance("SHA-256")
        return certs.orEmpty().mapTo(mutableSetOf()) { cert -> sha.digest(cert.toByteArray()).joinToString("") { "%02x".format(it) } }
    }

    private companion object {
        const val CONNECT_TIMEOUT = 25_000
        const val READ_TIMEOUT = 60_000
        const val MAX_REDIRECTS = 5
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        const val MAX_BYTES = 300L * 1024 * 1024
    }
}

/** Android's answer to an install Relay started. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm == null) {
                    InstallStatus.failure.value = "Android didn't open the install screen. Try again."
                    return
                }
                // Deliver to the foreground Activity first so Android 14+ BAL and OEM background popup
                // blocks (MIUI / HyperOS) never silently swallow the install confirmation sheet.
                InstallStatus.confirmIntent.value = confirm
                if (!AppWindow.focused.value) {
                    runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                InstallStatus.failure.value = null
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> InstallStatus.failure.value = "Update cancelled."
            PackageInstaller.STATUS_FAILURE_STORAGE -> InstallStatus.failure.value = "Not enough space on this phone for the update."
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                InstallStatus.failure.value = "This update can't be installed over the Relay you have."
            else -> InstallStatus.failure.value = "The update didn't install. Try again."
        }
    }
}
