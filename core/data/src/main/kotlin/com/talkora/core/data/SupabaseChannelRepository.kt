package com.talkora.core.data

import android.net.Uri
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelAnnouncement
import com.talkora.core.contracts.ChannelApplication
import com.talkora.core.contracts.ChannelCountdown
import com.talkora.core.contracts.ChannelForm
import com.talkora.core.contracts.ChannelKind
import com.talkora.core.contracts.IdType
import com.talkora.core.contracts.channelFormProblem
import com.talkora.core.contracts.ChannelInfo
import com.talkora.core.contracts.ChannelDeletion
import com.talkora.core.contracts.ChannelPage
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ChannelRequest
import com.talkora.core.contracts.ChannelRequestStatus
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MyChannel
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.UserId
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Duration
import java.time.Instant
import java.util.UUID

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
internal fun JsonObject.flag(key: String): Boolean = text(key)?.toBooleanStrictOrNull() ?: false

/** A channel page from get_channel_page. Photos live in avatars/, covers in covers/. */
internal fun parseChannelPage(o: JsonObject): ChannelPage {
    val photo = o.text("photo")?.let { MediaRef("avatars/$it") }
    val info = ChannelInfo(
        id = ConversationId(o.text("id").orEmpty()), title = o.text("title")?.ifBlank { null } ?: "Channel",
        about = o.text("about"), followers = o.text("followers")?.toDoubleOrNull()?.toInt() ?: 0,
        following = o.flag("following"), admin = o.flag("admin"), photo = photo,
        price = o.text("price")?.toIntOrNull() ?: 0,
    )
    val countdown = (o["countdown"] as? JsonObject)?.let { c ->
        val title = c.text("title") ?: return@let null
        val at = c.text("at")?.let { Instant.ofEpochMilli(millis(it)) } ?: return@let null
        ChannelCountdown(title, at, c.flag("by_me"))
    }
    val announcement = (o["announcement"] as? JsonObject)?.let { a ->
        a.text("id")?.let { ChannelAnnouncement(MessageId(it), a.text("text")) }
    }
    return ChannelPage(
        info, photo, o.text("cover")?.let { MediaRef("covers/$it") }, countdown, announcement,
        held = o.flag("held"), owner = o.flag("owner"), joinStars = o.text("join_stars")?.toIntOrNull(),
    )
}

internal fun channelTitleProblem(title: String): AppError? =
    if (title.trim().length !in 1..ChannelRepository.NAME_MAX) AppError.InvalidInput("groupName") else null

/** A null title removes the countdown; otherwise 1–60 characters and a time within the next 366 days. */
internal fun countdownProblem(title: String?, at: Instant?, now: Instant): AppError? {
    if (title == null) return null
    val words = title.trim()
    return if (words.length !in 1..ChannelRepository.COUNTDOWN_TITLE_MAX || at == null || !at.isAfter(now) ||
        at.isAfter(now.plus(Duration.ofDays(366)))
    ) AppError.InvalidInput("invalidInput") else null
}

/** The page, or just the info on a server without pages. */
internal suspend fun pageOrInfo(page: suspend () -> JsonObject?, info: suspend () -> ChannelInfo?): ChannelPage? =
    page()?.let(::parseChannelPage) ?: info()?.let { ChannelPage(it, null, null, null, null) }

/** A photo that couldn't be read or encoded; carries the reason out of an upload. */
internal class EncodeFailed(val error: AppError) : Exception()

internal fun requestStatus(wire: String): ChannelRequestStatus = when (wire) {
    "approved" -> ChannelRequestStatus.APPROVED
    "rejected" -> ChannelRequestStatus.REJECTED
    "needs_more" -> ChannelRequestStatus.NEEDS_MORE
    else -> ChannelRequestStatus.PENDING
}

/** A review card. ID photos live in relay-ids/, avatars in avatars/. */
internal fun ChannelRequestAdminCard.toApplication() = ChannelApplication(
    id = id,
    applicant = Profile(
        id = UserId(userId), username = username.orEmpty(),
        displayName = displayName?.ifBlank { null } ?: username.orEmpty(), bio = "",
        photo = avatarPath?.let { MediaRef("avatars/$it") },
    ),
    friends = friends, name = name, about = about, createdAt = Instant.ofEpochMilli(millis(createdAt)),
    kind = ChannelKind.of(kind), why = why, link = link, idName = idName, idType = IdType.of(idType),
    idFront = idFront?.let { MediaRef("relay-ids/$it") }, idBack = idBack?.let { MediaRef("relay-ids/$it") },
    joinedAt = joinedAt?.let { Instant.ofEpochMilli(millis(it)) },
)

internal fun ChannelDeletionCard.toDeletion() = ChannelDeletion(
    id = id, title = title,
    owner = userId?.let {
        Profile(
            id = UserId(it), username = username.orEmpty(),
            displayName = displayName?.ifBlank { null } ?: username.orEmpty(), bio = "",
            photo = avatarPath?.let { path -> MediaRef("avatars/$path") },
        )
    },
    followers = followers, posts = posts, reason = reason, createdAt = Instant.ofEpochMilli(millis(createdAt)), paid = paid,
)

private fun ChannelForm.fields() = ApplicationFields(
    name = name.trim(), kind = kind?.wire.orEmpty(), about = about.trim(), why = why.trim(),
    link = link.trim().ifEmpty { null }, idName = idName.trim(), idType = idType?.wire.orEmpty(),
)

/** Channels on the server; after following or unfollowing the chat list is read again. */
internal class SupabaseChannelRepository(
    private val remote: ChatRemote,
    private val engine: SyncEngine,
    private val account: Account,
    private val client: SupabaseClient? = null,
    private val photos: PhotoEncoder? = null,
    private val covers: PhotoEncoder? = null,
    private val idPhotos: PhotoEncoder? = null,
) : ChannelRepository {
    override suspend fun apply(form: ChannelForm): AppResult<Unit> {
        if (channelFormProblem(form, hasFront = form.idFront != null) != null) return fail(AppError.InvalidInput("invalidInput"))
        val front = form.idFront ?: return fail(AppError.InvalidInput("invalidInput"))
        return signedIn {
            val frontPath = uploadId(front)
            val backPath = form.idBack?.let { uploadId(it) }
            remote.applyChannel(form.fields(), frontPath, backPath)
            Unit
        }
    }

    override suspend fun resubmit(request: String, form: ChannelForm): AppResult<Unit> {
        if (channelFormProblem(form, hasFront = true) != null) return fail(AppError.InvalidInput("invalidInput"))
        return signedIn {
            val frontPath = form.idFront?.let { uploadId(it) }
            val backPath = form.idBack?.let { uploadId(it) }
            remote.resubmitChannel(request, form.fields(), frontPath, backPath)
        }
    }

    /** relay-ids/<my id>/<uuid>.webp; only channel reviewers can open it. Throws on failure (signedIn maps it). */
    private suspend fun uploadId(source: Uri): String {
        val me = account.userId ?: throw IllegalStateException("signed out")
        val storage = client ?: throw IllegalStateException("no client")
        val bytes = when (val encoded = idPhotos?.encode(source) ?: throw IllegalStateException("no encoder")) {
            is AppResult.Success -> encoded.value
            is AppResult.Failure -> throw EncodeFailed(encoded.error)
        }
        val path = "$me/${UUID.randomUUID()}.webp"
        storage.storage.from("relay-ids").upload(path, bytes) { contentType = ContentType("image", "webp") }
        return path
    }

    override suspend fun myRequest(): AppResult<ChannelRequest?> = signedIn {
        remote.myChannelRequest()?.let {
            ChannelRequest(
                id = it.id, name = it.name, about = it.about,
                status = requestStatus(it.status),
                reason = it.reason, channel = it.channelId?.let(::ConversationId),
                createdAt = Instant.ofEpochMilli(millis(it.createdAt)),
                kind = ChannelKind.of(it.kind), why = it.why, link = it.link, idName = it.idName, idType = IdType.of(it.idType),
            )
        }
    }

    override suspend fun search(words: String): AppResult<List<ChannelInfo>> {
        val text = words.trim()
        if (text.length < 2) return AppResult.Success(emptyList())
        return signedIn { remote.searchChannels(text).map { it.toInfo() } }
    }

    override suspend fun info(id: ConversationId): AppResult<ChannelInfo?> = signedIn { remote.channel(id.value)?.toInfo() }

    override suspend fun follow(id: ConversationId): AppResult<Unit> = signedIn {
        remote.followChannel(id.value)
        engine.refresh()
    }

    override suspend fun join(id: ConversationId, price: Int): AppResult<Unit> = signedIn {
        remote.joinWithStars(id.value, price)
        engine.refresh()
    }

    override suspend fun setJoinStars(id: ConversationId, stars: Int): AppResult<Unit> {
        if (stars !in 0..ChannelRepository.JOIN_STARS_MAX) return fail(AppError.InvalidInput("invalidAmount"))
        return signedIn { remote.setJoinStars(id.value, stars) }
    }

    override suspend fun unfollow(id: ConversationId): AppResult<Unit> = signedIn {
        remote.unfollowChannel(id.value)
        engine.refresh()
    }

    override suspend fun mine(): AppResult<List<MyChannel>> = signedIn {
        remote.myChannels().map { MyChannel(ConversationId(it.id), it.title.orEmpty(), it.followers) }
    }

    override suspend fun setAbout(id: ConversationId, about: String?): AppResult<Unit> {
        val words = about?.trim()?.ifEmpty { null }
        if ((words?.length ?: 0) > ChannelRepository.ABOUT_MAX) return fail(AppError.InvalidInput("invalidInput"))
        return signedIn { remote.setChannelAbout(id.value, words) }
    }

    override suspend fun page(id: ConversationId): AppResult<ChannelPage?> = signedIn {
        pageOrInfo(page = { remote.channelPage(id.value) }, info = { remote.channel(id.value)?.toInfo() })
    }

    override suspend fun rename(id: ConversationId, title: String): AppResult<Unit> {
        channelTitleProblem(title)?.let { return fail(it) }
        return signedIn { remote.setChannelTitle(id.value, title.trim()); engine.refresh() }
    }

    override suspend fun setPhoto(id: ConversationId, source: Uri?): AppResult<Unit> =
        setPicture(id, source, "avatars", photos) { path -> remote.setChannelPhoto(id.value, path) }

    override suspend fun setCover(id: ConversationId, source: Uri?): AppResult<Unit> =
        setPicture(id, source, "covers", covers) { path -> remote.setChannelCover(id.value, path) }

    /** Encodes and uploads to channels/<id>/<uuid>.webp, then points the page at it; null removes it. */
    private suspend fun setPicture(
        id: ConversationId, source: Uri?, bucket: String, encoder: PhotoEncoder?, save: suspend (String?) -> Unit,
    ): AppResult<Unit> {
        if (source == null) return signedIn { save(null); engine.refresh() }
        val storage = client ?: return fail(AppError.Unknown)
        val bytes = when (val encoded = encoder?.encode(source) ?: return fail(AppError.Unknown)) {
            is AppResult.Success -> encoded.value
            is AppResult.Failure -> return encoded
        }
        return signedIn {
            val path = "channels/${id.value}/${UUID.randomUUID()}.webp"
            storage.storage.from(bucket).upload(path, bytes) { contentType = ContentType("image", "webp") }
            save(path)
            engine.refresh()
        }
    }

    override suspend fun setCountdown(id: ConversationId, title: String?, at: Instant?): AppResult<Unit> {
        countdownProblem(title, at, Instant.now())?.let { return fail(it) }
        return signedIn { remote.setChannelCountdown(id.value, title?.trim(), if (title == null) null else at.toString()) }
    }

    override suspend fun announce(id: ConversationId, text: String): AppResult<Unit> {
        val words = text.trim()
        if (words.isEmpty() || words.length > 4000) return fail(AppError.InvalidInput("invalidInput"))
        return signedIn {
            val posted = remote.postText(UUID.randomUUID().toString(), id.value, words)
            remote.pin(id.value, posted.id)
            engine.refresh()
        }
    }

    override suspend fun applications(): AppResult<List<ChannelApplication>> = signedIn {
        remote.channelRequests("pending").map { it.toApplication() }
    }

    override suspend fun decide(application: String, approve: Boolean, reason: String?): AppResult<Unit> = signedIn {
        remote.decideChannel(application, approve, reason?.trim()?.ifEmpty { null })
    }

    override suspend fun askForMore(application: String, reason: String): AppResult<Unit> {
        val words = reason.trim()
        if (words.isEmpty() || words.length > ChannelForm.TEXT_MAX) return fail(AppError.InvalidInput("invalidInput"))
        return signedIn { remote.askChannelMore(application, words) }
    }

    override suspend fun requestDeletion(id: ConversationId, reason: String?): AppResult<Unit> {
        val words = reason?.trim()?.ifEmpty { null }
        if ((words?.length ?: 0) > ChannelForm.TEXT_MAX) return fail(AppError.InvalidInput("invalidInput"))
        return signedIn { remote.requestChannelDeletion(id.value, words); engine.refresh() }
    }

    override suspend fun cancelDeletion(id: ConversationId): AppResult<Unit> =
        signedIn { remote.cancelChannelDeletion(id.value); engine.refresh() }

    override suspend fun deletions(): AppResult<List<ChannelDeletion>> = signedIn {
        remote.channelDeletions().map { it.toDeletion() }
    }

    override suspend fun decideDeletion(request: String, approve: Boolean, reason: String?): AppResult<Unit> = signedIn {
        remote.decideChannelDeletion(request, approve, reason?.trim()?.ifEmpty { null })
        engine.refresh()
    }

    private suspend fun <T> signedIn(block: suspend () -> T): AppResult<T> {
        if (account.userId == null) return fail(AppError.NotSignedIn)
        return attempt(block)
    }

    private fun ChannelCard.toInfo() = ChannelInfo(
        id = ConversationId(id), title = title?.ifBlank { null } ?: "Channel", about = about,
        followers = followers, following = following, admin = admin, photo = photo?.let { MediaRef("avatars/$it") }, price = price,
    )
}
