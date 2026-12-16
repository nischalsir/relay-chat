package com.talkora.core.data

import android.content.Context
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.NoteSong
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.SocialKind
import com.talkora.core.contracts.SocialLink
import com.talkora.core.contracts.UserId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant

/** Persists friend profiles (cover photo, avatar, bio, social links, blocked list) locally per account. */
internal interface ProfileCache {
    fun get(viewerId: String, userId: String): Profile?
    fun put(viewerId: String, userId: String, profile: Profile?)
    fun remove(viewerId: String, userId: String)
    fun getBlocked(viewerId: String): List<Profile>?
    fun putBlocked(viewerId: String, profiles: List<Profile>)
    /** The friends list exactly as get_friends returned it. */
    fun getFriendRows(viewerId: String): String?
    fun putFriendRows(viewerId: String, json: String)
    fun clear()
}

internal class AndroidProfileCache(
    context: Context,
    prefsName: String,
) : ProfileCache {
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun get(viewerId: String, userId: String): Profile? =
        prefs.getString(profileKey(viewerId, userId), null)?.let(ProfileCacheCodec::decodeProfile)

    override fun put(viewerId: String, userId: String, profile: Profile?) {
        val key = profileKey(viewerId, userId)
        if (profile == null) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putString(key, ProfileCacheCodec.encodeProfile(profile)).apply()
        }
    }

    override fun remove(viewerId: String, userId: String) {
        prefs.edit().remove(profileKey(viewerId, userId)).apply()
    }

    override fun getBlocked(viewerId: String): List<Profile>? =
        prefs.getString(blockedKey(viewerId), null)?.let(ProfileCacheCodec::decodeProfileList)

    override fun putBlocked(viewerId: String, profiles: List<Profile>) {
        prefs.edit().putString(blockedKey(viewerId), ProfileCacheCodec.encodeProfileList(profiles)).apply()
    }

    override fun getFriendRows(viewerId: String): String? = prefs.getString(friendsKey(viewerId), null)

    override fun putFriendRows(viewerId: String, json: String) {
        prefs.edit().putString(friendsKey(viewerId), json).apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    private fun profileKey(viewerId: String, userId: String) = "p:$viewerId:$userId"
    private fun blockedKey(viewerId: String) = "b:$viewerId"
    private fun friendsKey(viewerId: String) = "f:$viewerId"
}

internal object ProfileCacheCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeProfile(profile: Profile): String = toJson(profile).toString()

    fun decodeProfile(raw: String): Profile? = runCatching {
        fromJson(json.parseToJsonElement(raw).jsonObject)
    }.getOrNull()

    fun encodeProfileList(profiles: List<Profile>): String = buildJsonArray {
        profiles.forEach { add(toJson(it)) }
    }.toString()

    fun decodeProfileList(raw: String): List<Profile>? = runCatching {
        json.parseToJsonElement(raw).jsonArray.mapNotNull { el ->
            (el as? JsonObject)?.let(::fromJson)
        }
    }.getOrNull()

    private fun toJson(profile: Profile): JsonObject = buildJsonObject {
        put("id", profile.id.value)
        put("username", profile.username)
        put("displayName", profile.displayName)
        put("bio", profile.bio)
        put("photo", profile.photo?.path?.let(::JsonPrimitive) ?: JsonNull)
        put("usernameChangedAt", profile.usernameChangedAt?.toEpochMilli()?.let(::JsonPrimitive) ?: JsonNull)
        put("accentColor", profile.accentColor?.let(::JsonPrimitive) ?: JsonNull)
        put("coverPhoto", profile.coverPhoto?.path?.let(::JsonPrimitive) ?: JsonNull)
        put("verifiedAt", profile.verifiedAt?.toEpochMilli()?.let(::JsonPrimitive) ?: JsonNull)
        put("cardDesign", profile.cardDesign)
        put("cardPublic", profile.cardPublic)
        put("nameStyle", profile.nameStyle?.let(::JsonPrimitive) ?: JsonNull)
        put(
            "song",
            profile.song?.let { song ->
                buildJsonObject {
                    put("title", song.title)
                    put("artist", song.artist)
                    put("artworkUrl", song.artworkUrl?.let(::JsonPrimitive) ?: JsonNull)
                    put("previewUrl", song.previewUrl)
                    put("startMs", song.startMs)
                    put("clipDurationMs", song.clipDurationMs)
                }
            } ?: JsonNull,
        )
        put(
            "socialLinks",
            buildJsonArray {
                profile.socialLinks.forEach { link ->
                    add(
                        buildJsonObject {
                            put("kind", link.kind.key)
                            put("value", link.value)
                        },
                    )
                }
            },
        )
    }

    private fun fromJson(obj: JsonObject): Profile? {
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val links = (obj["socialLinks"] as? JsonArray)?.mapNotNull { item ->
            val linkObj = item as? JsonObject ?: return@mapNotNull null
            val kind = SocialKind.fromKey(linkObj["kind"]?.jsonPrimitive?.contentOrNull) ?: return@mapNotNull null
            val value = linkObj["value"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            SocialLink(kind, value)
        }.orEmpty()
        val song = (obj["song"] as? JsonObject)?.let { s ->
            val title = s["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@let null
            val preview = s["previewUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://") } ?: return@let null
            NoteSong(
                title = title,
                artist = s["artist"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                artworkUrl = s["artworkUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://") },
                previewUrl = preview,
                startMs = s["startMs"]?.jsonPrimitive?.intOrNull ?: 0,
                clipDurationMs = (s["clipDurationMs"]?.jsonPrimitive?.intOrNull ?: 15_000).coerceIn(5_000, 30_000),
            )
        }
        return Profile(
            id = UserId(id),
            username = obj["username"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            displayName = obj["displayName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            bio = obj["bio"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            photo = obj["photo"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let(::MediaRef),
            usernameChangedAt = obj["usernameChangedAt"]?.jsonPrimitive?.longOrNull?.let(Instant::ofEpochMilli),
            accentColor = obj["accentColor"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            coverPhoto = obj["coverPhoto"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let(::MediaRef),
            verifiedAt = obj["verifiedAt"]?.jsonPrimitive?.longOrNull?.let(Instant::ofEpochMilli),
            socialLinks = links,
            cardDesign = obj["cardDesign"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "mint",
            cardPublic = obj["cardPublic"]?.jsonPrimitive?.booleanOrNull ?: false,
            song = song,
            nameStyle = obj["nameStyle"]?.jsonPrimitive?.contentOrNull?.takeIf { it in NAME_STYLES },
        )
    }
}
