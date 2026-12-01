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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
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
) {
    fun toSettings() = UserSettings(messages, calls, preview, lastSeen, receipts)
}

/** Emits once settings have been read from the server. */
internal class SupabaseSettingsRepository(
    private val client: SupabaseClient,
    private val account: Account,
) : SettingsRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val byUser = MutableStateFlow(emptyMap<String, UserSettings>())

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observe(): Flow<UserSettings> =
        account.state.map { (it as? AccountState.SignedIn)?.userId }.distinctUntilChanged().flatMapLatest { id ->
            if (id == null) {
                emptyFlow()
            } else {
                flow {
                    attempt { load(id) }
                    emitAll(byUser.mapNotNull { it[id] }.distinctUntilChanged())
                }
            }
        }

    override suspend fun update(settings: UserSettings): AppResult<Unit> = attempt {
        val row = with(settings) {
            SettingsRow(messageNotifications, callNotifications, showPreview, shareLastSeen, shareReadReceipts)
        }
        client.postgrest.rpc("update_settings", json.encodeToJsonElement(row).jsonObject)
        account.userId?.let { id -> byUser.update { it + (id to settings) } }
    }

    private suspend fun load(id: String) {
        val row = client.from("user_settings").select { filter { eq("user_id", id) } }.decodeSingle<SettingsRow>()
        byUser.update { it + (id to row.toSettings()) }
    }
}
