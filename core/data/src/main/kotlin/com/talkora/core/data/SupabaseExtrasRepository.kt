package com.talkora.core.data

import com.talkora.core.contracts.ActiveDevice
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ExtrasRepository
import com.talkora.core.contracts.NoteGif
import com.talkora.core.contracts.NoteSong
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
    val audience: String = "friends",
    @SerialName("song_title") val songTitle: String? = null,
    @SerialName("song_artist") val songArtist: String? = null,
    @SerialName("song_artwork") val songArtwork: String? = null,
    @SerialName("song_preview_url") val songPreviewUrl: String? = null,
    @SerialName("song_start_ms") val songStartMs: Int = 0,
    @SerialName("song_clip_duration_ms") val songClipDurationMs: Int = 30_000,
    @SerialName("gif_url") val gifUrl: String? = null,
    @SerialName("gif_width") val gifWidth: Int? = null,
    @SerialName("gif_height") val gifHeight: Int? = null,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("liked_by_me") val likedByMe: Boolean = false,
    @SerialName("like_count") val likeCount: Int = 0,
    val likers: List<String> = emptyList(),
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
    @SerialName("can_claim") val canClaim: Boolean = false,
    @SerialName("stars_earned") val starsEarned: Long = 0,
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
        val rows = client.postgrest.rpc("get_status_notes_v6").decodeList<StatusNoteRow>()
        _notes.value = rows.associate { row ->
            val uid = UserId(row.userId)
            val song = if (!row.songTitle.isNullOrBlank() && !row.songPreviewUrl.isNullOrBlank()) {
                NoteSong(
                    title = row.songTitle,
                    artist = row.songArtist.orEmpty(),
                    artworkUrl = row.songArtwork,
                    previewUrl = row.songPreviewUrl,
                    startMs = row.songStartMs,
                    clipDurationMs = row.songClipDurationMs.coerceIn(5_000, 30_000),
                )
            } else null
            uid to StatusNote(
                userId = uid,
                text = row.text,
                expiresAt = parseInstant(row.expiresAt),
                updatedAt = parseInstant(row.updatedAt),
                audience = row.audience,
                song = song,
                gif = row.gifUrl?.takeIf { it.startsWith("https://") }?.let { NoteGif(it, row.gifWidth ?: 1, row.gifHeight ?: 1) },
                likedByMe = row.likedByMe,
                likeCount = row.likeCount,
                likers = row.likers.map(::UserId),
            )
        }
    }

    override suspend fun setNoteLike(owner: UserId, liked: Boolean): AppResult<Unit> {
        // Shown at once; put back if the server says no.
        val before = _notes.value[owner]
        if (before != null && before.likedByMe != liked) {
            _notes.value = _notes.value + (owner to before.copy(likedByMe = liked, likeCount = (before.likeCount + if (liked) 1 else -1).coerceAtLeast(0)))
        }
        val result = attempt {
            client.awaitSession()
            client.postgrest.rpc("set_note_like", buildJsonObject { put("owner", owner.value); put("liked", liked) })
            Unit
        }
        if (result is AppResult.Failure && before != null) _notes.value = _notes.value + (owner to before)
        return result
    }

    override suspend fun setStatusNote(note: String?, closeFriendsOnly: Boolean, song: NoteSong?, gif: NoteGif?): AppResult<Unit> = attempt {
        client.awaitSession()
        val clean = note?.trim().orEmpty()
        val aud = if (closeFriendsOnly) "close_friends" else "friends"
        client.postgrest.rpc(
            "set_status_note_v5",
            buildJsonObject {
                put("note", clean)
                put("audience", aud)
                if (song != null) {
                    put("song_title", song.title)
                    put("song_artist", song.artist)
                    if (song.artworkUrl != null) put("song_artwork", song.artworkUrl) else put("song_artwork", JsonNull)
                    put("song_preview_url", song.previewUrl)
                    put("song_start_ms", song.startMs)
                    put("song_clip_duration_ms", song.clipDurationMs.coerceIn(5_000, 30_000))
                } else {
                    put("song_title", JsonNull)
                    put("song_artist", JsonNull)
                    put("song_artwork", JsonNull)
                    put("song_preview_url", JsonNull)
                    put("song_start_ms", 0)
                    put("song_clip_duration_ms", 30_000)
                }
                if (gif != null) {
                    put("gif_url", gif.url)
                    put("gif_width", gif.width)
                    put("gif_height", gif.height)
                } else {
                    put("gif_url", JsonNull)
                    put("gif_width", JsonNull)
                    put("gif_height", JsonNull)
                }
            },
        )
        client.auth.currentUserOrNull()?.id?.let { uid ->
            val userId = UserId(uid)
            if (clean.isEmpty() && song == null && gif == null) {
                _notes.update { it - userId }
            } else {
                val now = Instant.now()
                val shown = clean.ifEmpty { song?.let { "🎵 ${it.title}".take(60) } ?: "GIF" }
                _notes.update { it + (userId to StatusNote(userId, shown, now.plus(24, ChronoUnit.HOURS), now, aud, song, gif)) }
            }
        }
        runCatching { refreshNotes() }.getOrNull()
    }

    override suspend fun refreshCloseFriends(): AppResult<Unit> = attempt {
        client.awaitSession()
        val ids = client.postgrest.rpc("get_close_friends").decodeList<String>()
        _closeFriends.value = ids.map { UserId(it) }.toSet()
    }

    override suspend fun setCloseFriend(friendId: UserId, close: Boolean): AppResult<Unit> = attempt {
        client.awaitSession()
        client.postgrest.rpc(
            "set_close_friend_v2",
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
        val row = client.postgrest.rpc("get_referral_stats_v2").decodeList<ReferralStatsRow>().firstOrNull()
        ReferralStats(
            invitedCount = (row?.invitedCount ?: 0L).toInt(),
            referredBy = row?.referredBy,
            canClaim = row?.canClaim == true,
            starsEarned = row?.starsEarned ?: 0L,
        )
    }

    private fun parseInstant(raw: String): Instant =
        runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrElse { Instant.now() }
}
