package com.talkora.core.data

import android.content.Context
import com.talkora.core.contracts.AppUpdate
import com.talkora.core.contracts.AppUpdates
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
        val ending = if ("arm64-v8a" in abis) "-arm64.apk" else if ("armeabi-v7a" in abis) "-arm32.apk" else null
        val apk = ending?.let { end ->
            release["assets"]?.jsonArray?.map { it.jsonObject }
                ?.firstOrNull { it.text("name")?.endsWith(end) == true }
                ?.text("browser_download_url")?.takeIf { it.startsWith(GITHUB) }
        }
        AppUpdate(version, release.text("body").orEmpty().replace("\r", "").trim(), apk ?: page)
    }.getOrNull()

    fun shown(latest: AppUpdate?, current: String, laterVersion: String?, laterUntil: Long, now: Long): AppUpdate? =
        latest?.takeIf { isNewer(it.version, current) && !(it.version == laterVersion && now < laterUntil) }
}

/** Asks GitHub for the newest release. Nothing about the person is sent. */
internal class GithubUpdates(
    context: Context,
    private val config: UpdateConfig,
    private val abis: List<String>,
    private val now: () -> Long = System::currentTimeMillis,
) : AppUpdates {
    private val store = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val shown = MutableStateFlow(current())
    override val available: StateFlow<AppUpdate?> = shown.asStateFlow()

    override suspend fun check() = lock.withLock {
        if (now() - store.getLong(CHECKED, 0) >= EVERY) {
            fetch()?.let { json ->
                val latest = AppUpdateRules.parse(json, abis)
                val edit = store.edit().putLong(CHECKED, now())
                if (latest == null) edit.remove(VERSION)
                else edit.putString(VERSION, latest.version).putString(NOTES, latest.notes).putString(URL_KEY, latest.downloadUrl)
                edit.apply()
            }
        }
        shown.value = current()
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

    private suspend fun fetch(): String? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = URL("https://api.github.com/repos/${config.repo}/releases/latest").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = TIMEOUT
                connection.readTimeout = TIMEOUT
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("User-Agent", "Relay-Android")
                if (connection.responseCode != 200) return@runCatching null
                connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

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
    }
}
