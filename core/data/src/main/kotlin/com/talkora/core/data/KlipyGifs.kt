package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Gif
import com.talkora.core.contracts.GifKind
import com.talkora.core.contracts.GifPage
import com.talkora.core.contracts.GifSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** KLIPY's app key. It is meant to be in the app: KLIPY asks that each phone calls it directly. */
data class KlipyConfig(val key: String)

/**
 * GIFs, stickers and memes from KLIPY. Each phone asks KLIPY itself and loads the pictures from KLIPY's addresses,
 * as KLIPY requires. Nothing about the person is sent, not even an ID.
 */
internal class KlipyGifs(private val config: KlipyConfig, private val animated: Boolean) : GifSearch {
    override val available: Boolean get() = config.key.isNotBlank()

    override suspend fun trending(kind: GifKind, page: Int): AppResult<GifPage> = load(kind, "trending", null, page)

    override suspend fun search(kind: GifKind, query: String, page: Int): AppResult<GifPage> {
        val q = query.trim().take(MAX_QUERY)
        return if (q.isEmpty()) trending(kind, page) else load(kind, "search", q, page)
    }

    /** Tells KLIPY one was sent, which it uses to rank results. */
    override suspend fun shared(gif: Gif, query: String?) {
        val slug = gif.slug ?: return
        if (!available) return
        withContext(Dispatchers.IO) {
            runCatching {
                val connection = (URL(BASE + enc(config.key) + "/" + path(gif.kind) + "/share/" + enc(slug)).openConnection() as HttpURLConnection)
                try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = TIMEOUT
                    connection.readTimeout = TIMEOUT
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    val body = buildJsonObject { if (!query.isNullOrBlank()) put("q", JsonPrimitive(query.trim().take(MAX_QUERY))) }
                    connection.outputStream.use { it.write(body.toString().toByteArray()) }
                    connection.responseCode
                } finally {
                    connection.disconnect()
                }
            }
        }
    }

    private suspend fun load(kind: GifKind, what: String, query: String?, page: Int): AppResult<GifPage> = withContext(Dispatchers.IO) {
        if (!available) return@withContext AppResult.Failure(AppError.PermissionMissing("klipy"))
        val address = buildString {
            append(BASE).append(enc(config.key)).append('/').append(path(kind)).append('/').append(what)
            append("?page=").append(page.coerceAtLeast(1)).append("&per_page=").append(PER_PAGE)
            append("&content_filter=medium")
            Locale.getDefault().country.takeIf { it.length == 2 }?.let { append("&locale=").append(it.lowercase(Locale.ROOT)) }
            if (query != null) append("&q=").append(enc(query))
        }
        try {
            val connection = (URL(address).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT
                readTimeout = TIMEOUT
                setRequestProperty("Accept", "application/json")
            }
            try {
                when (val code = connection.responseCode) {
                    200 -> AppResult.Success(parse(kind, connection.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8), animated))
                    429 -> AppResult.Failure(AppError.RateLimited(null))
                    401, 403, 404 -> AppResult.Failure(AppError.PermissionDenied)
                    else -> AppResult.Failure(if (code >= 500) AppError.Offline else AppError.Unknown)
                }
            } finally {
                connection.disconnect()
            }
        } catch (_: java.io.IOException) {
            AppResult.Failure(AppError.Offline)
        } catch (_: RuntimeException) {
            AppResult.Failure(AppError.Unknown)
        }
    }

    companion object {
        private const val BASE = "https://api.klipy.com/api/v1/"
        private const val PER_PAGE = 24
        private const val TIMEOUT = 10_000
        private const val MAX_QUERY = 100

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        private fun path(kind: GifKind) = when (kind) {
            GifKind.GIF -> "gifs"
            GifKind.STICKER -> "stickers"
            GifKind.MEME -> "static-memes"
        }

        /**
         * KLIPY's answer, in its own order. Each item comes in sizes (hd, md, sm, xs) and formats (gif, webp, png...).
         * The small size is shown while choosing; the medium one is sent. [animated] means the phone can play animated WebP.
         */
        internal fun parse(kind: GifKind, body: String, animated: Boolean): GifPage {
            val data = Json.parseToJsonElement(body).jsonObject["data"] as? JsonObject ?: return GifPage(emptyList(), false)
            val items = (data["data"]?.jsonArray ?: emptyList()).mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                // Ads are not switched on for this app; anything that is not content is left out rather than shown wrongly.
                if (item["type"]?.jsonPrimitive?.contentOrNull == "ad") return@mapNotNull null
                val file = item["file"] as? JsonObject ?: return@mapNotNull null
                fun pick(size: String, formats: List<String>): Triple<String, Int, Int>? {
                    val sized = file[size] as? JsonObject ?: return null
                    for (format in formats) {
                        val f = sized[format] as? JsonObject ?: continue
                        val url = f["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://") } ?: continue
                        val w = f["width"]?.jsonPrimitive?.intOrNull ?: continue
                        val h = f["height"]?.jsonPrimitive?.intOrNull ?: continue
                        if (w > 0 && h > 0) return Triple(url, w, h)
                    }
                    return null
                }
                val still = kind == GifKind.MEME
                val main = if (still) listOf("webp", "png", "jpg") else if (animated) listOf("webp", "gif") else listOf("gif")
                val send = pick("md", main) ?: pick("hd", main) ?: pick("sm", main) ?: return@mapNotNull null
                val small = pick("sm", main) ?: pick("xs", main) ?: send
                val fallback = if (still) null else (pick("md", listOf("gif")) ?: pick("sm", listOf("gif")))?.first
                Gif(
                    kind = kind,
                    url = send.first,
                    gifUrl = fallback?.takeIf { it != send.first },
                    width = send.second,
                    height = send.third,
                    slug = item["slug"]?.jsonPrimitive?.contentOrNull?.take(200),
                    title = item["title"]?.jsonPrimitive?.contentOrNull?.take(200),
                    previewUrl = small.first,
                    previewWidth = small.second,
                    previewHeight = small.third,
                )
            }
            return GifPage(items, data["has_next"]?.jsonPrimitive?.booleanOrNull ?: false)
        }
    }
}
