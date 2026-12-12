package com.talkora.core.data

import android.content.Context
import android.content.SharedPreferences
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** A device store that keeps its settings in memory and must read them again after a restore. */
internal fun interface ReloadsSettings {
    fun reload()
}

/**
 * Keeps a person's app settings on their account, so reinstalling Relay or signing in on another phone
 * brings back their theme, sounds, folders, locks and the cards they closed.
 *
 * Only plain choices are saved. Keys, PINs, hidden-chat codes, drafts and photos never leave the phone.
 * A fresh sign-in waits briefly for the saved settings, so the app opens already looking the way they left it.
 */
internal class SettingsSync(
    private val context: Context,
    private val client: SupabaseClient,
    private val vault: AccountVault,
    private val reloads: List<ReloadsSettings>,
    private val scope: CoroutineScope,
) {
    /** Only says which accounts this phone has already matched with the server. Never sent anywhere. */
    private val state: SharedPreferences = context.getSharedPreferences("settings_sync", Context.MODE_PRIVATE)

    @Volatile private var watching: String? = null
    private val listenerLock = Any()
    private val listeners = mutableListOf<Pair<SharedPreferences, SharedPreferences.OnSharedPreferenceChangeListener>>()
    private var pending: Job? = null
    private var retry: Job? = null

    /**
     * Runs before [userId] is shown as signed in. Instant once this phone has matched the account;
     * on a fresh sign-in ([fresh]) it waits up to a few seconds for the saved settings.
     */
    suspend fun prepare(userId: String, fresh: Boolean) {
        if (state.getBoolean(checkedKey(userId), false)) {
            watch(userId)
            return
        }
        val done = if (fresh) withTimeoutOrNull(FRESH_WAIT_MS) { check(userId) } ?: false else false
        if (!done) {
            synchronized(listenerLock) {
                retry?.cancel()
                retry = scope.launch {
                    var wait = 5_000L
                    while (!check(userId)) {
                        delay(wait)
                        wait = (wait * 2).coerceAtMost(5 * 60_000L)
                    }
                }
            }
        } else {
            watch(userId)
        }
    }

    /** Part of signing out: the next sign-in on this phone fetches the settings again. */
    fun forget() {
        synchronized(listenerLock) {
            retry?.cancel()
            retry = null
            pending?.cancel()
            pending = null
            unwatchLocked()
        }
        val ids = state.all.keys.filter { it.startsWith(CHECKED) }
        state.edit().apply { ids.forEach(::remove) }.commit()
    }

    /** Fetches the saved settings and puts them on this phone. False when the server could not be reached. */
    private suspend fun check(userId: String): Boolean {
        val saved = runCatching {
            client.awaitSession()
            if (client.auth.currentUserOrNull()?.id != userId) return false
            val text = client.postgrest.rpc("get_my_settings").data
            if (text.isBlank() || text == "null") null else SettingsSnapshot.parse(text)
        }.getOrElse { return false }
        val specs = specs(userId)
        if (saved != null && SettingsSnapshot.hasAny(saved)) {
            SettingsSnapshot.apply(saved, specs.associate { it.name to (prefs(it.file) to it.keep) })
            reloads.forEach { runCatching { it.reload() } }
        }
        state.edit().putBoolean(checkedKey(userId), true).commit()
        if (watching != userId) {
            watch(userId)
        }
        // A phone that already had settings, or an account saving for the first time, fills the server in.
        if (saved == null || !SettingsSnapshot.hasAny(saved)) upload(userId)
        return true
    }

    private fun watch(userId: String) = synchronized(listenerLock) {
        if (watching == userId) return
        unwatchLocked()
        watching = userId
        specs(userId).forEach { spec ->
            val prefs = prefs(spec.file)
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || spec.keep(key, null)) schedule(userId)
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            listeners += prefs to listener
        }
    }

    private fun unwatchLocked() {
        listeners.forEach { (prefs, listener) -> prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        listeners.clear()
        watching = null
    }

    private fun schedule(userId: String) = synchronized(listenerLock) {
        pending?.cancel()
        pending = scope.launch {
            delay(UPLOAD_DELAY_MS)
            upload(userId)
        }
    }

    private suspend fun upload(userId: String) {
        // Signing out clears settings on this phone; that must never empty the account's copy.
        if (!state.getBoolean(checkedKey(userId), false)) return
        if (client.auth.currentUserOrNull()?.id != userId) return
        val snapshot = SettingsSnapshot.take(specs(userId).associate { it.name to (prefs(it.file).all to it.keep) })
        attempt { client.postgrest.rpc("save_my_settings", buildJsonObject { put("data", snapshot) }) }
    }

    private fun prefs(file: String) = context.getSharedPreferences(file, Context.MODE_PRIVATE)

    private fun checkedKey(userId: String) = CHECKED + userId

    private class Spec(val name: String, val file: String, val keep: (String, Any?) -> Boolean = { _, _ -> true })

    /** Every settings file that follows the account, and which of its entries may leave the phone. */
    private fun specs(userId: String) = listOf(
        // Chat themes and wallpapers. A photo wallpaper is a file on this phone, so it stays here.
        Spec("looks", vault.scopedName("looks")) { _, value -> !(value is String && value.contains("photo:")) },
        Spec("text_size", vault.scopedName("text_size")),
        Spec("sounds", vault.scopedName("sounds")),
        Spec("chat_sounds", vault.scopedName("chat_sounds")),
        Spec("locks", vault.scopedName("locks")),
        // The hidden-chats code stays on the phone.
        Spec("privacy_flags", vault.scopedName("privacy_flags")) { key, _ -> !key.startsWith("vault") },
        Spec("chat_folders", "chat_folders_$userId"),
        Spec("pin_times", "pin_times_$userId"),
        Spec("favorites", "favorites_$userId"),
        Spec("perks", "relay_verified_prefs_$userId"),
        Spec("app_icon", "relay_verified_prefs") { key, _ -> key == "app_icon" },
        Spec("cards", "asked") { key, _ -> key in setOf("delivery", "relayIntroSeen", "passkeyBanner_$userId") },
    )

    private companion object {
        const val CHECKED = "checked_"
        const val FRESH_WAIT_MS = 6_000L
        const val UPLOAD_DELAY_MS = 3_000L
    }
}

/** Turns settings files into one JSON object and back, keeping each value's exact type. */
internal object SettingsSnapshot {
    const val VERSION = 1

    fun take(files: Map<String, Pair<Map<String, *>, (String, Any?) -> Boolean>>): JsonObject = buildJsonObject {
        put("v", VERSION)
        put("files", buildJsonObject {
            files.forEach { (name, entry) ->
                val (values, keep) = entry
                put(name, buildJsonObject {
                    values.toSortedMap().forEach { (key, value) ->
                        if (keep(key, value)) encode(value)?.let { put(key, it) }
                    }
                })
            }
        })
    }

    fun parse(text: String): JsonObject? = runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(text) as? JsonObject
    }.getOrNull()

    fun hasAny(saved: JsonObject): Boolean =
        (saved["files"] as? JsonObject)?.values?.any { (it as? JsonObject)?.isNotEmpty() == true } == true

    /** Replaces the synced entries of each file with the saved ones. Entries that stay on the phone are left alone. */
    fun apply(saved: JsonObject, files: Map<String, Pair<SharedPreferences, (String, Any?) -> Boolean>>) {
        val all = saved["files"] as? JsonObject ?: return
        files.forEach { (name, entry) ->
            val (prefs, keep) = entry
            val values = all[name] as? JsonObject ?: return@forEach
            val edit = prefs.edit()
            prefs.all.forEach { (key, value) -> if (keep(key, value)) edit.remove(key) }
            values.forEach { (key, element) ->
                val value = decode(element) ?: return@forEach
                if (!keep(key, value)) return@forEach
                when (value) {
                    is Boolean -> edit.putBoolean(key, value)
                    is Int -> edit.putInt(key, value)
                    is Long -> edit.putLong(key, value)
                    is Float -> edit.putFloat(key, value)
                    is String -> edit.putString(key, value)
                    is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            edit.commit()
        }
    }

    fun encode(value: Any?): JsonObject? = when (value) {
        is Boolean -> typed("b", JsonPrimitive(value))
        is Int -> typed("i", JsonPrimitive(value))
        is Long -> typed("l", JsonPrimitive(value))
        is Float -> typed("f", JsonPrimitive(value))
        is String -> typed("s", JsonPrimitive(value))
        is Set<*> -> typed("ss", buildJsonArray { value.filterIsInstance<String>().sorted().forEach { add(JsonPrimitive(it)) } })
        else -> null
    }

    fun decode(element: JsonElement): Any? = runCatching {
        val item = element.jsonObject
        val raw = item["v"] ?: JsonNull
        when (item["t"]?.jsonPrimitive?.contentOrNull) {
            "b" -> raw.jsonPrimitive.booleanOrNull
            "i" -> raw.jsonPrimitive.longOrNull?.toInt()
            "l" -> raw.jsonPrimitive.longOrNull
            "f" -> raw.jsonPrimitive.doubleOrNull?.toFloat()
            "s" -> raw.jsonPrimitive.contentOrNull
            "ss" -> raw.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }.toSet()
            else -> null
        }
    }.getOrNull()

    private fun typed(type: String, value: JsonElement) = buildJsonObject {
        put("t", type)
        put("v", value)
    }
}
