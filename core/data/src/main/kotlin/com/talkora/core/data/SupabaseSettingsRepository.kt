package com.talkora.core.data

import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.SettingsRepository
import com.talkora.core.contracts.UserSettings
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

@Serializable
internal data class SettingsRow(
    @SerialName("notify_messages") val messages: Boolean,
    @SerialName("notify_calls") val calls: Boolean,
    @SerialName("show_preview") val preview: Boolean,
    @SerialName("share_last_seen") val lastSeen: Boolean,
    @SerialName("share_read_receipts") val receipts: Boolean,
    @SerialName("notify_social") val social: Boolean = true,
    @SerialName("notify_wallet") val wallet: Boolean = true,
    @SerialName("notify_security") val security: Boolean = true,
) {
    fun toSettings() = UserSettings(messages, calls, preview, lastSeen, receipts, social, wallet, security)
}

/** Emits the last known settings at once, then the server's. */
internal class SupabaseSettingsRepository(
    private val client: SupabaseClient,
    private val account: Account,
    private val store: SecureStore,
) : SettingsRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val byUser = MutableStateFlow(emptyMap<String, UserSettings>())

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observe(): Flow<UserSettings> =
        account.state.map { (it as? AccountState.SignedIn)?.userId }.distinctUntilChanged().flatMapLatest { id ->
            if (id == null) {
                emptyFlow()
            } else {
                channelFlow {
                    if (id !in byUser.value) byUser.update { it + (id to stored(id)) }
                    launch { attempt { load(id) } }
                    byUser.mapNotNull { it[id] }.distinctUntilChanged().collect { send(it) }
                }
            }
        }

    override suspend fun update(settings: UserSettings): AppResult<Unit> = attempt {
        val row = with(settings) {
            SettingsRow(
                messageNotifications, callNotifications, showPreview, shareLastSeen, shareReadReceipts,
                socialNotifications, walletNotifications, securityNotifications,
            )
        }
        client.awaitSession()
        client.postgrest.rpc("update_settings_v2", json.encodeToJsonElement(row).jsonObject)
        account.userId?.let { id -> keep(id, row) }
    }

    private suspend fun load(id: String) {
        val row = client.from("user_settings").select { filter { eq("user_id", id) } }.decodeSingle<SettingsRow>()
        keep(id, row)
    }

    private suspend fun keep(id: String, row: SettingsRow) {
        store.put("settings.$id", json.encodeToString(SettingsRow.serializer(), row))
        byUser.update { it + (id to row.toSettings()) }
    }

    private suspend fun stored(id: String): UserSettings = try {
        store.get("settings.$id")?.let { json.decodeFromString(SettingsRow.serializer(), it).toSettings() }
    } catch (_: SerializationException) {
        null
    } ?: UserSettings(true, true, true, true, true)
}
