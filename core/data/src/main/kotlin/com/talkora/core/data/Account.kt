package com.talkora.core.data

import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.SocialKind
import com.talkora.core.contracts.SocialLink
import com.talkora.core.contracts.UserId
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
internal data class ProfileRow(
    val id: String,
    val username: String? = null,
    @SerialName("display_name") val displayName: String = "",
    val bio: String = "",
    @SerialName("avatar_path") val avatarPath: String? = null,
    @SerialName("username_changed_at") val usernameChangedAt: String? = null,
    @SerialName("accent_color") val accentColor: String? = null,
    @SerialName("cover_path") val coverPath: String? = null,
    @SerialName("verified_at") val verifiedAt: String? = null,
    @SerialName("social_links") val socialLinks: List<SocialLinkRow>? = null,
    @SerialName("card_design") val cardDesign: String? = null,
    @SerialName("card_public") val cardPublic: Boolean = false,
) {
    fun toProfile() = Profile(
        id = UserId(id),
        username = username.orEmpty(),
        displayName = displayName,
        bio = bio,
        photo = avatarPath?.let { MediaRef("avatars/$it") },
        usernameChangedAt = usernameChangedAt?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() },
        accentColor = accentColor,
        coverPhoto = coverPath?.let { MediaRef("covers/$it") },
        verifiedAt = verifiedAt?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() },
        socialLinks = socialLinks.orEmpty().mapNotNull { row ->
            val kind = SocialKind.fromKey(row.kind) ?: return@mapNotNull null
            row.value.trim().takeIf { it.isNotEmpty() }?.let { SocialLink(kind, it) }
        },
        cardDesign = cardDesign ?: "mint",
        cardPublic = cardPublic,
    )
}

@Serializable
internal data class SocialLinkRow(val kind: String = "", val value: String = "")

internal sealed interface AccountState {
    data object Loading : AccountState
    data object SignedOut : AccountState

    /** [profile] is null until it is known. */
    data class SignedIn(val userId: String, val profile: ProfileRow?) : AccountState
}

/** Who is signed in, and their own profile. The profile is kept on the device so the app starts offline. */
internal class Account(
    private val client: SupabaseClient,
    private val store: SecureStore,
    private val sessions: StoredSessionManager,
    scope: CoroutineScope,
    /** Runs before the person shows as signed in; told whether this is a fresh sign-in on this phone. */
    private val beforeSignedIn: suspend (userId: String, fresh: Boolean) -> Unit = { _, _ -> },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow<AccountState>(AccountState.Loading)
    val state: StateFlow<AccountState> = _state.asStateFlow()

    val userId: String? get() = (_state.value as? AccountState.SignedIn)?.userId

    init {
        scope.launch {
            client.auth.sessionStatus.map { status ->
                when (status) {
                    // A stored sign-in is being renewed over the network. The person is known already, so nobody waits.
                    SessionStatus.Initializing -> storedUserId().ifEmpty { null }
                    is SessionStatus.NotAuthenticated -> ""
                    is SessionStatus.Authenticated -> status.session.user?.id ?: storedUserId()
                    // The network failed, not the session: stay signed in.
                    is SessionStatus.RefreshFailure -> storedUserId()
                }
            }.distinctUntilChanged().collectLatest { id ->
                when (id) {
                    null -> _state.value = AccountState.Loading
                    "" -> _state.value = AccountState.SignedOut
                    else -> follow(id)
                }
            }
        }
    }

    private suspend fun storedUserId(): String = sessions.loadSessionOrNull()?.user?.id.orEmpty()

    private suspend fun follow(id: String) {
        val known = cached(id)
        // A fresh sign-in shows the splash while saved settings come back, so the app opens as they left it.
        if (known == null) _state.value = AccountState.Loading
        attempt { beforeSignedIn(id, known == null) }
        _state.value = AccountState.SignedIn(id, known)
        client.awaitSession()
        var wait = 1_000L
        while (attempt { refresh() } !is AppResult.Success) {
            delay(wait)
            wait = (wait * 2).coerceAtMost(60_000)
        }
    }

    /** Reads my profile from the server. */
    suspend fun refresh() {
        val id = userId ?: return
        val row = client.from("profiles").select { filter { eq("id", id) } }.decodeSingle<ProfileRow>()
        if (userId != id) return
        store.put(PROFILE, json.encodeToString(ProfileRow.serializer(), row))
        _state.value = AccountState.SignedIn(id, row)
    }

    private suspend fun cached(id: String): ProfileRow? = try {
        store.get(PROFILE)?.let { json.decodeFromString(ProfileRow.serializer(), it) }?.takeIf { it.id == id }
    } catch (_: SerializationException) {
        null
    }

    private companion object {
        const val PROFILE = "profile"
    }
}
