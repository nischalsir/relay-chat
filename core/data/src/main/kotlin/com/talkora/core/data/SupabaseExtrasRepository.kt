package com.talkora.core.data

import com.talkora.core.contracts.ActiveDevice
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ExtrasRepository
import com.talkora.core.contracts.ReferralStats
import com.talkora.core.contracts.StatusNote
import com.talkora.core.contracts.UserId
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

@Serializable
private data class StatusNoteRow(
    @SerialName("user_id") val userId: String,
    val text: String,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
private data class ActiveDeviceRow(
    val fid: String,
    val model: String = "",
    @SerialName("app_version") val appVersion: String = "",
    @SerialName("notifications_enabled") val notificationsEnabled: Boolean = true,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
private data class ReferralStatsRow(
    @SerialName("invited_count") val invitedCount: Long = 0,
    @SerialName("referred_by") val referredBy: String? = null,
)

internal class SupabaseExtrasRepository(
    private val client: SupabaseClient,
    private val account: Account,
) : ExtrasRepository {
    private val _notes = MutableStateFlow<Map<UserId, StatusNote>>(emptyMap())
    override val notes: StateFlow<Map<UserId, StatusNote>> = _notes.asStateFlow()

    private val _closeFriends = MutableStateFlow<Set<UserId>>(emptySet())
    override val closeFriends: StateFlow<Set<UserId>> = _closeFriends.asStateFlow()

    fun clear() {
        _notes.value = emptyMap()
        _closeFriends.value = emptySet()
    }

    override suspend fun refreshNotes(): AppResult<Unit> = attempt {
        client.awaitSession()
        val rows = client.postgrest.rpc("get_status_notes").decodeList<StatusNoteRow>()
        _notes.value = rows.associate { row ->
            val uid = UserId(row.userId)
            uid to StatusNote(
                userId = uid,
                text = row.text,
                expiresAt = parseInstant(row.expiresAt),
                updatedAt = parseInstant(row.updatedAt),
            )
        }
    }

    override suspend fun setStatusNote(note: String?): AppResult<Unit> = attempt {
        client.awaitSession()
        val clean = note?.trim().orEmpty()
        client.postgrest.rpc("set_status_note", buildJsonObject { put("note", clean) })
        client.auth.currentUserOrNull()?.id?.let { uid ->
            val userId = UserId(uid)
            if (clean.isEmpty()) {
                _notes.update { it - userId }
            } else {
                val now = Instant.now()
                _notes.update { it + (userId to StatusNote(userId, clean, now.plus(24, ChronoUnit.HOURS), now)) }
            }
        }
        runCatching { refreshNotes() }
        Unit
    }

    override suspend fun refreshCloseFriends(): AppResult<Unit> = attempt {
        client.awaitSession()
        val ids = client.postgrest.rpc("get_close_friends").decodeList<String>()
        _closeFriends.value = ids.map { UserId(it) }.toSet()
    }

    override suspend fun setCloseFriend(friendId: UserId, close: Boolean): AppResult<Unit> = attempt {
        client.awaitSession()
        client.postgrest.rpc(
            "set_close_friend",
            buildJsonObject {
                put("friend_id", friendId.value)
                put("close", close)
            },
        )
        _closeFriends.update { if (close) it + friendId else it - friendId }
    }

    override suspend fun getMyDevices(): AppResult<List<ActiveDevice>> = attempt {
        client.awaitSession()
        client.postgrest.rpc("get_my_devices").decodeList<ActiveDeviceRow>().map { row ->
            ActiveDevice(
                fid = row.fid,
                model = row.model.ifBlank { "Android device" },
                appVersion = row.appVersion,
                notificationsEnabled = row.notificationsEnabled,
                updatedAt = parseInstant(row.updatedAt),
            )
        }
    }

    override suspend fun revokeDevice(fid: String): AppResult<Unit> = attempt {
        client.awaitSession()
        client.postgrest.rpc("revoke_device", buildJsonObject { put("device_fid", fid) })
    }

    override suspend fun setProfileAccent(hex: String?): AppResult<Unit> = attempt {
        client.awaitSession()
        client.postgrest.rpc(
            "set_profile_accent",
            buildJsonObject {
                if (hex == null) put("hex", JsonNull) else put("hex", hex)
            },
        )
        account.refresh()
    }

    override suspend fun claimReferral(referrerUsername: String): AppResult<Unit> = attempt {
        client.awaitSession()
        client.postgrest.rpc(
            "claim_referral",
            buildJsonObject { put("referrer_username", referrerUsername.trim().removePrefix("@").lowercase()) },
        )
    }

    override suspend fun getReferralStats(): AppResult<ReferralStats> = attempt {
        client.awaitSession()
        val row = client.postgrest.rpc("get_referral_stats").decodeList<ReferralStatsRow>().firstOrNull()
        ReferralStats(
            invitedCount = (row?.invitedCount ?: 0L).toInt(),
            referredBy = row?.referredBy,
        )
    }

    private fun parseInstant(raw: String): Instant =
        runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrElse { Instant.now() }
}
