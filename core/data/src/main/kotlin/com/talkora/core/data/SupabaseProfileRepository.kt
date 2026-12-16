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
    private val cache: ProfileCache? = null,
    private val prefetch: suspend (String) -> Unit = {},
) : ProfileRepository {
    /** People seen by the current account, keyed by viewer so accounts never share them. */
    private val known = MutableStateFlow(emptyMap<Pair<String?, String>, Profile?>())
    private val blocked = MutableStateFlow(emptyMap<String, List<Profile>>())
    /** Per account: the blocked list is fetched once per app start. */
    private val blockedOnce = java.util.concurrent.ConcurrentHashMap<String, RefreshGate>()

    override fun observeMe(): Flow<Profile?> =
        account.state.map { (it as? AccountState.SignedIn)?.profile?.toProfile() }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observe(userId: UserId): Flow<Profile?> =
        account.state.map { (it as? AccountState.SignedIn)?.userId }.distinctUntilChanged().flatMapLatest { me ->
            if (me != null && userId.value == me) return@flatMapLatest observeMe()
            // Hydrate from local disk cache immediately so friend details (cover photo, avatar, bio, links)
            // appear on the first frame and remain available offline, then refresh from the server.
            channelFlow {
                val key = me to userId.value
                if (me != null && key !in known.value) {
                    cache?.get(me, userId.value)?.let { cached ->
                        known.update { if (key in it) it else it + (key to cached) }
                    }
                }
                if (me != null) launch { load(me, userId.value) }
                combine(known.map { it[key] }, nicknames(userId.value)) { profile, name ->
                    if (name == null) profile else profile?.copy(displayName = name)
                }.distinctUntilChanged().collect { send(it) }
            }
        }

    override suspend fun isUsernameAvailable(username: String): AppResult<Boolean> = attempt {
        rpc("username_available") { put("username", username) }.decodeAs<Boolean>()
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

    override suspend fun setProfileCard(design: String?, public: Boolean): AppResult<Unit> = attempt {
        rpc("set_profile_card") {
            put("design", design)
            put("is_public", public)
        }
        account.refresh()
    }

    override suspend fun setProfileSong(song: com.talkora.core.contracts.NoteSong?): AppResult<Unit> = attempt {
        rpc("set_profile_song") {
            if (song == null) put("song", kotlinx.serialization.json.JsonNull)
            else put("song", kotlinx.serialization.json.buildJsonObject {
                put("title", song.title.trim().take(120))
                put("artist", song.artist.trim().take(120))
                song.artworkUrl?.trim()?.takeIf { it.startsWith("https://") && !it.any(Char::isWhitespace) && it.length <= 1008 }?.let { put("artwork", it) }
                put("preview", song.previewUrl.trim().take(1008))
                put("start", song.startMs.coerceAtLeast(0))
                put("clip", song.clipDurationMs.coerceIn(5_000, 30_000))
            })
        }
        account.refresh()
    }

    override suspend fun setNameStyle(style: String?): AppResult<Unit> = attempt {
        rpc("set_name_style") { put("style", style) }
        account.refresh()
    }

    override suspend fun highlights(user: UserId): AppResult<List<com.talkora.core.contracts.Highlight>> = attempt {
        val json = rpc("get_highlights") { put("user_id", user.value) }.data
        HighlightJson.list(json)
    }

    override suspend fun createHighlight(title: String): AppResult<String> = attempt {
        val id = java.util.UUID.randomUUID().toString()
        rpc("save_highlight") { put("highlight_id", id); put("title", title.trim().take(24)) }
        id
    }

    override suspend fun renameHighlight(id: String, title: String): AppResult<Unit> = attempt {
        rpc("save_highlight") { put("highlight_id", id); put("title", title.trim().take(24)) }
        Unit
    }

    override suspend fun addToHighlight(
        highlightId: String, kind: com.talkora.core.contracts.HighlightKind, bytes: ByteArray?, mime: String?, caption: String, durationMs: Int?,
    ): AppResult<Unit> = attempt {
        val me = account.userId ?: throw ServerCodeException("not_signed_in")
        val item = java.util.UUID.randomUUID().toString()
        val path = if (kind == com.talkora.core.contracts.HighlightKind.TEXT || bytes == null) null else {
            val ext = when {
                kind == com.talkora.core.contracts.HighlightKind.VIDEO -> "mp4"
                mime == "image/webp" -> "webp"
                mime == "image/png" -> "png"
                else -> "jpg"
            }
            val type = when (ext) { "mp4" -> ContentType("video", "mp4"); "webp" -> ContentType("image", "webp"); "png" -> ContentType("image", "png"); else -> ContentType("image", "jpeg") }
            "$me/$highlightId/$item.$ext".also { client.storage.from("highlights").upload(it, bytes) { contentType = type } }
        }
        try {
            rpc("add_highlight_item") {
                put("highlight_id", highlightId); put("item_id", item); put("kind", kind.key)
                put("path", path); put("caption", caption.take(700)); put("duration_ms", durationMs)
            }
        } catch (e: Exception) {
            path?.let { runCatching { client.storage.from("highlights").delete(it) } }
            throw e
        }
        Unit
    }

    override suspend fun removeHighlightItem(itemId: String): AppResult<Unit> = attempt {
        val gone = HighlightJson.paths(rpc("remove_highlight_item") { put("item_id", itemId) }.data)
        if (gone.isNotEmpty()) runCatching { client.storage.from("highlights").delete(gone) }
        Unit
    }

    override suspend fun deleteHighlight(id: String): AppResult<Unit> = attempt {
        val gone = HighlightJson.paths(rpc("delete_highlight") { put("highlight_id", id) }.data)
        if (gone.isNotEmpty()) runCatching { client.storage.from("highlights").delete(gone) }
        Unit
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
        account.userId?.let { me ->
            if (me !in blocked.value) {
                cache?.getBlocked(me)?.let { cached ->
                    blocked.update { if (me in it) it else it + (me to cached) }
                }
            }
        }
        // Once per app start: the list only changes by my own block or unblock, which reload it themselves.
        account.userId?.let { me ->
            launch { attempt { blockedOnce.getOrPut(me) { RefreshGate(minGapMs = Long.MAX_VALUE) }.run(force = false) { loadBlocked() } } }
        }
        combine(blocked, account.state) { lists, _ -> account.userId?.let { lists[it] }.orEmpty() }
            .distinctUntilChanged()
            .collect { send(it) }
    }

    override suspend fun block(userId: UserId): AppResult<Unit> = attempt {
        rpc("block_user") { put("user_id", userId.value) }
        val me = account.userId
        known.update { it + ((me to userId.value) to null) }
        if (me != null) cache?.remove(me, userId.value)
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
            withFallback(
                listOf("get_profile_v4", "get_profile_v3", "get_profile_v2", "get_profile").map { name ->
                    name to suspend { rpc(name) { put("user_id", id) }.decodeList<ProfileRow>().firstOrNull()?.toProfile() }
                },
            )
        }
        if (result is AppResult.Success) {
            val profile = result.value
            known.update { it + (key to profile) }
            if (me != null) cache?.put(me, id, profile)
            profile?.photo?.path?.let { runCatching { prefetch(it) } }
            profile?.coverPhoto?.path?.let { runCatching { prefetch(it) } }
        }
    }

    private suspend fun loadBlocked() {
        val me = account.userId ?: return
        val list = rpc("get_blocked").decodeList<ProfileRow>().map { it.toProfile() }
        blocked.update { it + (me to list) }
        cache?.putBlocked(me, list)
    }

    private suspend fun rpc(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): PostgrestResult {
        client.awaitSession()
        return client.postgrest.rpc(name, buildJsonObject(arguments))
    }
}

/**
 * Tries each RPC in order, moving to the next only when the server lacks that function (an older
 * server). Any other failure, such as the network, is thrown at once instead of trying the rest.
 */
internal suspend fun <T> withFallback(steps: List<Pair<String, suspend () -> T>>): T {
    steps.forEachIndexed { i, (name, step) ->
        try {
            return step()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (i == steps.lastIndex || !missingFunction(e, name)) throw e
        }
    }
    error("no steps")
}

/** The server's highlight JSON. File paths become highlights/<owner>/<highlight>/<item>.<ext>. */
internal object HighlightJson {
    private fun kotlinx.serialization.json.JsonObject.str(k: String) =
        (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content

    fun list(json: String): List<com.talkora.core.contracts.Highlight> =
        (kotlinx.serialization.json.Json.parseToJsonElement(json) as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val items = (o["items"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { ie ->
                val i = ie as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                val kind = com.talkora.core.contracts.HighlightKind.entries.firstOrNull { it.key == i.str("kind") } ?: return@mapNotNull null
                com.talkora.core.contracts.HighlightItem(
                    id = i.str("id") ?: return@mapNotNull null,
                    kind = kind,
                    media = i.str("path")?.takeIf { !it.contains("..") }?.let { com.talkora.core.contracts.MediaRef("highlights/$it") },
                    caption = i.str("caption").orEmpty(),
                    durationMs = i.str("durationMs")?.toIntOrNull(),
                )
            }
            com.talkora.core.contracts.Highlight(o.str("id") ?: return@mapNotNull null, o.str("title").orEmpty(), items)
        }

    /** A text[] answer, as JSON. */
    fun paths(json: String): List<String> =
        runCatching {
            (kotlinx.serialization.json.Json.parseToJsonElement(json) as? kotlinx.serialization.json.JsonArray).orEmpty()
                .mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        }.getOrDefault(emptyList())
}
