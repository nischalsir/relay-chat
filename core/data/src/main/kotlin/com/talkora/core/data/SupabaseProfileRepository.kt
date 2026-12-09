package com.talkora.core.data

import android.net.Uri
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.SocialLink
import com.talkora.core.contracts.UserId
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/** Turns a picked image into a small WebP. */
internal fun interface PhotoEncoder {
    suspend fun encode(source: Uri): AppResult<ByteArray>
}

internal class SupabaseProfileRepository(
    private val client: SupabaseClient,
    private val account: Account,
    /** What I call someone, by their ID. */
    private val nicknames: (String) -> Flow<String?> = { flowOf(null) },
    private val photos: PhotoEncoder,
    private val covers: PhotoEncoder = photos,
) : ProfileRepository {
    /** People seen by the current account, keyed by viewer so accounts never share them. */
    private val known = MutableStateFlow(emptyMap<Pair<String?, String>, Profile?>())
    private val blocked = MutableStateFlow(emptyMap<String, List<Profile>>())

    override fun observeMe(): Flow<Profile?> =
        account.state.map { (it as? AccountState.SignedIn)?.profile?.toProfile() }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observe(userId: UserId): Flow<Profile?> =
        account.state.map { (it as? AccountState.SignedIn)?.userId }.distinctUntilChanged().flatMapLatest { me ->
            if (me != null && userId.value == me) return@flatMapLatest observeMe()
            // What is known now, then whatever the server says. Never waits for the network.
            channelFlow {
                if (me != null) launch { load(me, userId.value) }
                val key = me to userId.value
                combine(known.map { it[key] }, nicknames(userId.value)) { profile, name ->
                    if (name == null) profile else profile?.copy(displayName = name)
                }.distinctUntilChanged().collect { send(it) }
            }
        }

    override suspend fun claimUsername(username: String): AppResult<Unit> = attempt {
        rpc("claim_username") { put("username", username) }
        account.refresh()
    }

    override suspend fun update(displayName: String, bio: String): AppResult<Unit> = attempt {
        rpc("update_profile") {
            put("display_name", displayName)
            put("bio", bio)
        }
        account.refresh()
    }

    override suspend fun setPhoto(source: Uri): AppResult<Unit> {
        val me = account.userId ?: return fail(AppError.NotSignedIn)
        val bytes = when (val encoded = photos.encode(source)) {
            is AppResult.Success -> encoded.value
            is AppResult.Failure -> return encoded
        }
        return uploadPhoto(me, bytes)
    }

    internal suspend fun uploadPhoto(me: String, webp: ByteArray): AppResult<Unit> = attempt {
        val path = "$me/${UUID.randomUUID()}.webp"
        client.storage.from("avatars").upload(path, webp) { contentType = ContentType("image", "webp") }
        rpc("set_avatar") { put("path", path) }
        account.refresh()
    }

    override suspend fun removePhoto(): AppResult<Unit> = attempt {
        rpc("set_avatar") { put("path", JsonNull) }
        account.refresh()
    }

    override suspend fun setCoverPhoto(source: Uri): AppResult<Unit> {
        val me = account.userId ?: return fail(AppError.NotSignedIn)
        val bytes = when (val encoded = covers.encode(source)) {
            is AppResult.Success -> encoded.value
            is AppResult.Failure -> return encoded
        }
        return attempt {
            val path = "$me/${UUID.randomUUID()}.webp"
            client.storage.from("covers").upload(path, bytes) { contentType = ContentType("image", "webp") }
            rpc("set_cover") { put("path", path) }
            account.refresh()
        }
    }

    override suspend fun removeCoverPhoto(): AppResult<Unit> = attempt {
        rpc("set_cover") { put("path", JsonNull) }
        account.refresh()
    }

    override suspend fun setSocialLinks(links: List<SocialLink>): AppResult<Unit> = attempt {
        rpc("set_social_links") {
            put(
                "links",
                buildJsonArray {
                    links.forEach { link ->
                        add(buildJsonObject {
                            put("kind", link.kind.key)
                            put("value", link.value)
                        })
                    }
                },
            )
        }
        account.refresh()
    }

    override suspend fun search(usernamePrefix: String): AppResult<List<Profile>> = attempt {
        rpc("search_users") { put("prefix", usernamePrefix) }.decodeList<ProfileRow>().map { it.toProfile() }
    }

    override fun observeBlocked(): Flow<List<Profile>> = channelFlow {
        launch { attempt { loadBlocked() } }
        combine(blocked, account.state) { lists, _ -> account.userId?.let { lists[it] }.orEmpty() }
            .distinctUntilChanged()
            .collect { send(it) }
    }

    override suspend fun block(userId: UserId): AppResult<Unit> = attempt {
        rpc("block_user") { put("user_id", userId.value) }
        known.update { it + ((account.userId to userId.value) to null) }
        loadBlocked()
    }

    override suspend fun unblock(userId: UserId): AppResult<Unit> = attempt {
        rpc("unblock_user") { put("user_id", userId.value) }
        loadBlocked()
        load(userId.value)
    }

    /** Message reports arrive with messaging; until then only the person is reported. */
    override suspend fun report(userId: UserId, messageId: MessageId?, reason: String): AppResult<Unit> = attempt {
        rpc("report_user") {
            put("user_id", userId.value)
            put("reason", reason)
        }
    }

    private suspend fun load(id: String) {
        load(account.userId, id)
    }

    private suspend fun load(me: String?, id: String) {
        val key = me to id
        val result = attempt {
            runCatching {
                rpc("get_profile_v3") { put("user_id", id) }.decodeList<ProfileRow>().firstOrNull()?.toProfile()
            }.recoverCatching {
                rpc("get_profile_v2") { put("user_id", id) }.decodeList<ProfileRow>().firstOrNull()?.toProfile()
            }.getOrElse {
                rpc("get_profile") { put("user_id", id) }.decodeList<ProfileRow>().firstOrNull()?.toProfile()
            }
        }
        if (result is AppResult.Success) known.update { it + (key to result.value) }
    }

    private suspend fun loadBlocked() {
        val me = account.userId ?: return
        val list = rpc("get_blocked").decodeList<ProfileRow>().map { it.toProfile() }
        blocked.update { it + (me to list) }
    }

    private suspend fun rpc(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): PostgrestResult {
        client.awaitSession()
        return client.postgrest.rpc(name, buildJsonObject(arguments))
    }
}
