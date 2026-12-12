package com.talkora.core.data

import android.content.Context
import android.content.Intent
import com.talkora.core.contracts.AppUpdate
import com.talkora.core.contracts.AppUpdates
import com.talkora.core.contracts.UpdateProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/** The installed version, and where releases are published. */
data class UpdateConfig(val version: String, val repo: String = "nischalsir/relay-chat")

internal object AppUpdateRules {
    private const val GITHUB = "https://github.com/"

    private fun parts(version: String): List<Int>? {
        val numbers = version.trim().removePrefix("v").substringBefore('-').split('.')
        return numbers.map { it.toIntOrNull() ?: return null }
    }

    fun isNewer(latest: String, current: String): Boolean {
        val a = parts(latest) ?: return false
        val b = parts(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** GitHub's latest release, with the APK that suits this phone. Only links on GitHub are trusted. */
    fun parse(json: String, abis: List<String>): AppUpdate? = runCatching {
        val release = Json.parseToJsonElement(json).jsonObject
        fun JsonObject.text(name: String) = this[name]?.jsonPrimitive?.contentOrNull
        if (release["draft"]?.jsonPrimitive?.booleanOrNull == true) return null
        if (release["prerelease"]?.jsonPrimitive?.booleanOrNull == true) return null
        val version = release.text("tag_name")?.removePrefix("v")?.takeIf { parts(it) != null } ?: return null
        val page = release.text("html_url")?.takeIf { it.startsWith(GITHUB) } ?: return null
        // Both namings count: "Relay-2.5.1-arm64.apk" and Gradle's own "app-arm64-v8a-release.apk".
        val endings = buildList {
            if ("arm64-v8a" in abis) { add("-arm64.apk"); add("arm64-v8a-release.apk"); add("arm64-v8a.apk") }
            if ("armeabi-v7a" in abis) { add("-arm32.apk"); add("armeabi-v7a-release.apk"); add("armeabi-v7a.apk") }
        }
        val assets = release["assets"]?.jsonArray?.map { it.jsonObject }.orEmpty()
            .filter { it.text("browser_download_url")?.startsWith(GITHUB) == true }
        val apk = endings.firstNotNullOfOrNull { end -> assets.firstOrNull { it.text("name")?.endsWith(end) == true } }
            // One APK for every phone ("app-release.apk", "app-universal-release.apk") also installs in place.
            ?: assets.firstOrNull { a -> a.text("name")?.let { it.endsWith(".apk") && "arm" !in it && "x86" !in it } == true }
        val apkUrl = apk?.text("browser_download_url")
        AppUpdate(version, release.text("body").orEmpty().replace("\r", "").trim(), apkUrl ?: page)
    }.getOrNull()

    fun shown(latest: AppUpdate?, current: String, laterVersion: String?, laterUntil: Long, now: Long): AppUpdate? =
        latest?.takeIf { isNewer(it.version, current) && !(it.version == laterVersion && now < laterUntil) }
}

/** Asks GitHub for the newest release, and downloads it when asked. Nothing about the person is sent. */
internal class GithubUpdates(
    private val context: Context,
    private val config: UpdateConfig,
    private val abis: List<String>,
    private val now: () -> Long = System::currentTimeMillis,
) : AppUpdates {
    private val store = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val shown = MutableStateFlow(current())
    override val available: StateFlow<AppUpdate?> = shown.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val installer = ApkInstaller(context)
    private val getting = MutableStateFlow<UpdateProgress>(UpdateProgress.Idle)
    override val progress: StateFlow<UpdateProgress> = getting.asStateFlow()
    private val _pendingInstallIntent = MutableStateFlow<Intent?>(null)
    override val pendingInstallIntent: StateFlow<Intent?> = _pendingInstallIntent.asStateFlow()
    private var job: Job? = null
    /** Downloaded and checked, for this version. */
    private var ready: Pair<String, File>? = null

    init {
        // Android's answer comes back through the receiver.
        scope.launch {
            InstallStatus.failure.collect { message ->
                if (message != null) {
                    getting.value = UpdateProgress.Failed(message)
                    InstallStatus.failure.value = null
                }
            }
        }
        scope.launch {
            InstallStatus.confirmIntent.collect { intent ->
                if (intent != null) {
                    _pendingInstallIntent.value = intent
                    InstallStatus.confirmIntent.value = null
                }
            }
        }
    }

    override fun consumeInstallIntent() {
        _pendingInstallIntent.value = null
    }

    override fun onInstallPermissionResult() {
        if (getting.value != UpdateProgress.NeedsPermission) return
        if (installer.needsInstallPermission()) return
        val apk = ready?.second?.takeIf { it.exists() } ?: return
        if (job?.isActive == true) return
        job = scope.launch { launchInstall(apk, preferViewFallback = false) }
    }

    private fun launchInstall(apk: File, preferViewFallback: Boolean) {
        if (installer.needsInstallPermission()) {
            getting.value = UpdateProgress.NeedsPermission
            _pendingInstallIntent.value = installer.installPermissionIntent()
            return
        }
        getting.value = UpdateProgress.Installing
        if (preferViewFallback) {
            runCatching { _pendingInstallIntent.value = installer.viewInstallIntent(apk) }
                .onFailure { getting.value = UpdateProgress.Failed("The update didn't install. Try again.") }
            return
        }
        runCatching { installer.install(apk) }
            .onFailure {
                runCatching { _pendingInstallIntent.value = installer.viewInstallIntent(apk) }
                    .onFailure { getting.value = UpdateProgress.Failed("The update didn't install. Try again.") }
            }
    }

    override fun get(update: AppUpdate): Boolean {
        if (job?.isActive == true) return true
        job = scope.launch {
            // A link saved before the APK was found: ask GitHub again rather than open the browser.
            val url = update.downloadUrl.takeIf { it.endsWith(".apk") }
                ?: fetch()?.let { AppUpdateRules.parse(it, abis) }?.takeIf { it.version == update.version }?.downloadUrl?.takeIf { it.endsWith(".apk") }
            if (url == null) {
                getting.value = UpdateProgress.Failed("This update isn't ready to download yet. Try again in a few minutes.")
                return@launch
            }
            ready?.takeIf { it.first == update.version && it.second.exists() }?.let { (_, apk) ->
                // Already downloaded & verified: if the person tapped Install again, open the system APK installer directly.
                launchInstall(apk, preferViewFallback = getting.value == UpdateProgress.Installing)
                return@launch
            }
            getting.value = UpdateProgress.Downloading(null)
            try {
                val apk = installer.download(url, File(context.cacheDir, "updates")) { getting.value = UpdateProgress.Downloading(it) }
                val problem = installer.problem(apk)
                if (problem != null) {
                    apk.delete()
                    getting.value = UpdateProgress.Failed(problem)
                    return@launch
                }
                ready = update.version to apk
                launchInstall(apk, preferViewFallback = false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                getting.value = UpdateProgress.Failed("The update didn't download. Check your connection and try again.")
            }
        }
        return true
    }

    override suspend fun check(force: Boolean): Boolean = lock.withLock {
        var reached = true
        if (force) store.edit().remove(LATER).remove(LATER_UNTIL).apply()
        if (force || now() - store.getLong(CHECKED, 0) >= EVERY) {
            val json = fetch()
            reached = json != null
            json?.let {
                val latest = AppUpdateRules.parse(it, abis)
                val edit = store.edit().putLong(CHECKED, now())
                if (latest == null) edit.remove(VERSION)
                else edit.putString(VERSION, latest.version).putString(NOTES, latest.notes).putString(URL_KEY, latest.downloadUrl)
                edit.apply()
            }
        }
        shown.value = current()
        reached
    }

    override fun later() {
        val version = shown.value?.version ?: return
        store.edit().putString(LATER, version).putLong(LATER_UNTIL, now() + DAY).apply()
        shown.value = null
    }

    private fun current(): AppUpdate? {
        val version = store.getString(VERSION, null) ?: return null
        val latest = AppUpdate(version, store.getString(NOTES, "").orEmpty(), store.getString(URL_KEY, null) ?: return null)
        return AppUpdateRules.shown(latest, config.version, store.getString(LATER, null), store.getLong(LATER_UNTIL, 0), now())
    }

    /**
     * GitHub's API first. Without an account it answers each internet connection only 60 times an hour, which
     * phones and an emulator on one home network use up quickly; then the release page itself, which has no
     * such limit, so the check still works.
     */
    private suspend fun fetch(): String? = withContext(Dispatchers.IO) {
        fetchFromApi() ?: fetchFromPage()
    }

    private fun fetchFromApi(): String? = runCatching {
        val connection = URL("https://api.github.com/repos/${config.repo}/releases/latest").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT
            connection.readTimeout = TIMEOUT
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "Relay-Android")
            val code = connection.responseCode
            if (code != 200) {
                android.util.Log.w(TAG, "GitHub API answered $code, left=${connection.getHeaderField("X-RateLimit-Remaining")}")
                return@runCatching null
            }
            connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            connection.disconnect()
        }
    }.onFailure { android.util.Log.w(TAG, "GitHub API not reached", it) }.getOrNull()

    /** The newest release read from where github.com/…/releases/latest points, shaped like the API's answer. */
    private fun fetchFromPage(): String? = runCatching {
        val page = URL("https://github.com/${config.repo}/releases/latest").openConnection() as HttpURLConnection
        val tag = try {
            page.instanceFollowRedirects = false
            page.connectTimeout = TIMEOUT
            page.readTimeout = TIMEOUT
            page.setRequestProperty("User-Agent", "Relay-Android")
            val code = page.responseCode
            if (code !in 300..399) {
                android.util.Log.w(TAG, "GitHub release page answered $code")
                return@runCatching null
            }
            page.getHeaderField("Location").orEmpty().substringAfter("/releases/tag/", "").substringBefore('?')
        } finally {
            page.disconnect()
        }
        if (!TAG_SHAPE.matches(tag)) return@runCatching null
        val version = tag.removePrefix("v")
        val notes = runCatching {
            val raw = URL("https://raw.githubusercontent.com/${config.repo}/$tag/release-notes/$version.md").openConnection() as HttpURLConnection
            try {
                raw.connectTimeout = TIMEOUT
                raw.readTimeout = TIMEOUT
                raw.setRequestProperty("User-Agent", "Relay-Android")
                if (raw.responseCode == 200) raw.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } else ""
            } finally {
                raw.disconnect()
            }
        }.getOrDefault("")
        val base = "https://github.com/${config.repo}/releases/download/$tag/"
        kotlinx.serialization.json.buildJsonObject {
            put("tag_name", kotlinx.serialization.json.JsonPrimitive(tag))
            put("html_url", kotlinx.serialization.json.JsonPrimitive("https://github.com/${config.repo}/releases/tag/$tag"))
            put("body", kotlinx.serialization.json.JsonPrimitive(notes))
            put(
                "assets",
                kotlinx.serialization.json.JsonArray(
                    PAGE_ASSETS.map { name ->
                        kotlinx.serialization.json.JsonObject(
                            mapOf(
                                "name" to kotlinx.serialization.json.JsonPrimitive(name),
                                "browser_download_url" to kotlinx.serialization.json.JsonPrimitive(base + name),
                            ),
                        )
                    },
                ),
            )
        }.toString()
    }.onFailure { android.util.Log.w(TAG, "GitHub release page not reached", it) }.getOrNull()

    private companion object {
        const val CHECKED = "checked"
        const val VERSION = "version"
        const val NOTES = "notes"
        const val URL_KEY = "url"
        const val LATER = "later"
        const val LATER_UNTIL = "laterUntil"
        const val EVERY = 6 * 60 * 60 * 1000L
        const val DAY = 24 * 60 * 60 * 1000L
        const val TIMEOUT = 10_000
        const val TAG = "RelayUpdate"
        val TAG_SHAPE = Regex("v?\\d+(\\.\\d+){1,3}")
        /** The names this project's release builds publish under. */
        val PAGE_ASSETS = listOf("app-arm64-v8a-release.apk", "app-armeabi-v7a-release.apk")
    }
}
