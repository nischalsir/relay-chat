package com.talkora.core.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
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
}

/**
 * Downloads a Relay APK, makes sure it is Relay itself, newer, and signed with the key this copy was signed with,
 * then gives it to Android's installer. Android still shows its own install screen; nothing installs silently
 * unless Android allows it (an app updating itself, Android 12 and later).
 */
internal class ApkInstaller(private val context: Context) {

    suspend fun download(url: String, into: File, onProgress: (Float?) -> Unit): File = withContext(Dispatchers.IO) {
        require(url.startsWith("https://github.com/")) { "Only Relay's GitHub releases are downloaded." }
        into.mkdirs()
        into.listFiles()?.forEach { it.delete() }
        val part = File(into, "relay.apk.part")
        val done = File(into, "relay.apk")
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT
            connection.readTimeout = TIMEOUT
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "Relay-Android")
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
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
        } finally {
            connection.disconnect()
        }
        if (!part.renameTo(done)) throw IOException("rename failed")
        done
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
            info.signingInfo!!.apkContentsSigners
        } else {
            info.signatures
        }
        val sha = MessageDigest.getInstance("SHA-256")
        return certs.orEmpty().mapTo(mutableSetOf()) { cert -> sha.digest(cert.toByteArray()).joinToString("") { "%02x".format(it) } }
    }

    private companion object {
        const val TIMEOUT = 20_000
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
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { InstallStatus.failure.value = "Android didn't open the install screen. Try again." }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> InstallStatus.failure.value = "Update cancelled."
            PackageInstaller.STATUS_FAILURE_STORAGE -> InstallStatus.failure.value = "Not enough space on this phone for the update."
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                InstallStatus.failure.value = "This update can't be installed over the Relay you have."
            else -> InstallStatus.failure.value = "The update didn't install. Try again."
        }
    }
}
