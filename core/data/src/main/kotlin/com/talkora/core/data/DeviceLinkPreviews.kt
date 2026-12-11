package com.talkora.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.talkora.core.contracts.LinkPreview
import com.talkora.core.contracts.LinkPreviews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/**
 * Fetches rich link previews (Open Graph, YouTube oEmbed, GitHub cards, Instagram/Facebook Reels, websites)
 * and saves a crisp local thumbnail copy. Runs on the user's device and caches results in memory per session.
 */
internal class DeviceLinkPreviews(
    private val context: Context,
    private val previewDir: File = File(context.cacheDir, "previews"),
) : LinkPreviews {
    private val memoryCache = ConcurrentHashMap<String, CachedPreview>()

    private data class CachedPreview(val preview: LinkPreview?, val fetchedAtMs: Long)

    override suspend fun fetch(url: String): LinkPreview? = withContext(Dispatchers.IO) {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true) && !trimmed.startsWith("http://", ignoreCase = true)) {
            return@withContext null
        }
        val cached = memoryCache[trimmed]
        if (cached != null) {
            val ttl = if (cached.preview != null) CACHE_HIT_TTL_MS else CACHE_MISS_TTL_MS
            val imageStillValid = cached.preview?.localImage?.path?.let { File(it).isFile } ?: true
            if (System.currentTimeMillis() - cached.fetchedAtMs < ttl && imageStillValid) {
                return@withContext cached.preview
            }
        }

        val fetched = runCatching { fetchUncached(trimmed) }.getOrNull()
        memoryCache[trimmed] = CachedPreview(fetched, System.currentTimeMillis())
        fetched
    }

    /** Part of signing out: drops cached previews and thumbnails. */
    fun clear() {
        memoryCache.clear()
        previewDir.deleteRecursively()
    }

    private fun fetchUncached(url: String): LinkPreview? {
        val fetchUrl = if (url.startsWith("http://", ignoreCase = true)) {
            "https://" + url.substring(7)
        } else {
            url
        }

        // 1. YouTube videos & Shorts: official oEmbed API is fast, tiny, and never blocked by consent walls.
        LinkPreviewParser.youtubeVideoId(fetchUrl)?.let { videoId ->
            fetchYouTube(originalUrl = url, fetchUrl = fetchUrl, videoId = videoId)?.let { return it }
        }

        val host = LinkPreviewParser.normalizedHost(fetchUrl)
        val userAgents = userAgentsFor(host)

        var bestMeta: LinkPreviewParser.ParsedMeta? = null
        var finalUrl = fetchUrl

        for (ua in userAgents) {
            val page = open(fetchUrl, PAGE_BYTES, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", ua)
                ?: continue
            finalUrl = page.second
            val html = page.first.toString(Charsets.UTF_8)
            val parsed = LinkPreviewParser.parseHtml(html, finalUrl)
            if (parsed != null && !LinkPreviewParser.isLowQualityWall(parsed, finalUrl)) {
                bestMeta = parsed
                // If we got both title/description AND an image, we're done! Otherwise try fallback UA.
                if (parsed.imageUrl != null && (parsed.title != null || parsed.description != null)) break
            } else if (bestMeta == null && parsed != null) {
                bestMeta = parsed
            }
        }

        // 2. Fallback for GitHub repository links when HTML scraping is rate-limited/truncated.
        if ((bestMeta == null || bestMeta.imageUrl == null) && LinkPreviewParser.isGitHubHost(host)) {
            LinkPreviewParser.githubFallback(fetchUrl)?.let { gh ->
                bestMeta = LinkPreviewParser.ParsedMeta(
                    title = bestMeta?.title ?: gh.title,
                    description = bestMeta?.description ?: gh.description,
                    site = "GitHub",
                    imageUrl = bestMeta?.imageUrl ?: gh.imageUrl,
                )
            }
        }

        val meta = bestMeta ?: return null
        if (LinkPreviewParser.isLowQualityWall(meta, finalUrl) && meta.imageUrl == null) return null

        val site = LinkPreviewParser.friendlySiteName(finalUrl, meta.site)
        val title = meta.title?.take(200)
        val description = meta.description?.takeIf { it != title }?.take(300)
        if (title == null && description == null) return null

        val requireHttpsImage = finalUrl.startsWith("https://", ignoreCase = true)
        val localImage = meta.imageUrl
            ?.takeIf {
                it.startsWith("https://", ignoreCase = true) ||
                    (!requireHttpsImage && it.startsWith("http://", ignoreCase = true))
            }
            ?.let { imgUrl -> picture(imgUrl, referer = finalUrl) }

        return LinkPreview(
            url = url,
            title = title,
            description = description,
            site = site?.take(100),
            localImage = localImage,
        )
    }

    private fun fetchYouTube(originalUrl: String, fetchUrl: String, videoId: String): LinkPreview? {
        val isShorts = fetchUrl.contains("/shorts/", ignoreCase = true)
        val site = if (isShorts) "YouTube Shorts" else "YouTube"
        val canonicalWatch = "https://www.youtube.com/watch?v=$videoId"
        val oembedUrl = "https://www.youtube.com/oembed?url=${URLEncoder.encode(canonicalWatch, "UTF-8")}&format=json"
        val oembedBytes = open(oembedUrl, 64 * 1024, "application/json", UA_BROWSER)?.first
        val json = oembedBytes?.let { runCatching { JSONObject(it.toString(Charsets.UTF_8)) }.getOrNull() }

        val title = json?.optString("title")?.trim()?.takeIf { it.isNotEmpty() }
        val author = json?.optString("author_name")?.trim()?.takeIf { it.isNotEmpty() }
        val thumbCandidates = buildList {
            add("https://i.ytimg.com/vi/$videoId/maxresdefault.jpg")
            add("https://i.ytimg.com/vi/$videoId/sddefault.jpg")
            json?.optString("thumbnail_url")?.trim()?.takeIf { it.startsWith("https://") }?.let(::add)
            add("https://i.ytimg.com/vi/$videoId/hqdefault.jpg")
        }.distinct()

        val image = thumbCandidates.firstNotNullOfOrNull { candidate ->
            picture(candidate, referer = "https://www.youtube.com/")
        }

        if (title == null && image == null) return null
        return LinkPreview(
            url = originalUrl,
            title = (title ?: site).take(200),
            description = author?.take(300),
            site = site,
            localImage = image,
        )
    }

    private fun userAgentsFor(host: String): List<String> = when {
        LinkPreviewParser.isMetaHost(host) -> listOf(UA_FACEBOOK_BOT, UA_WHATSAPP, UA_BROWSER)
        LinkPreviewParser.isSocialPreviewHost(host) -> listOf(UA_WHATSAPP, UA_FACEBOOK_BOT, UA_BROWSER)
        else -> listOf(UA_BROWSER, UA_FACEBOOK_BOT)
    }

    /** Body and the address it finally came from (follows up to 8 redirects and decodes gzip). */
    private fun open(
        address: String,
        limit: Int,
        accept: String,
        userAgent: String,
        referer: String? = null,
    ): Pair<ByteArray, String>? {
        var target = address
        repeat(8) {
            val currentUrl = runCatching { URL(target) }.getOrNull() ?: return null
            if (!LinkPreviewParser.isSafeUrl(currentUrl)) return null
            val connection = (currentUrl.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 5_000
                readTimeout = 7_000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", accept)
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                setRequestProperty("Accept-Encoding", "gzip")
                if (referer != null) setRequestProperty("Referer", referer)
            }
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    val loc = connection.getHeaderField("Location") ?: return null
                    val nextUrl = runCatching { URL(currentUrl, loc) }.getOrNull() ?: return null
                    val nextProtocol = nextUrl.protocol.lowercase()
                    if (nextProtocol != "https" && nextProtocol != "http") return null
                    // Never allow an https -> http redirect downgrade.
                    if (currentUrl.protocol.equals("https", ignoreCase = true) && nextProtocol != "https") return null
                    target = nextUrl.toString()
                    return@repeat
                }
                if (code != 200) return null
                val encoding = connection.contentEncoding.orEmpty()
                val rawStream = connection.inputStream
                val stream = if (encoding.equals("gzip", ignoreCase = true)) GZIPInputStream(rawStream) else rawStream
                return stream.use { it.readUpTo(limit) } to target
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    private fun picture(address: String, referer: String? = null): Uri? {
        val bytes = open(address, IMAGE_BYTES, "image/webp,image/jpeg,image/png,image/*,*/*;q=0.8", UA_BROWSER, referer)?.first
            ?: open(address, IMAGE_BYTES, "image/*", UA_FACEBOOK_BOT)?.first
            ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        // Skip tiny 1x1 tracking pixels or YouTube's 120x90 grey placeholder
        if (bounds.outWidth < 140 && bounds.outHeight < 100) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= SIDE && bounds.outHeight / (sample * 2) >= SIDE) sample *= 2
        val full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val scale = SIDE.toFloat() / maxOf(full.width, full.height)
        val small = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                full,
                (full.width * scale).toInt().coerceAtLeast(1),
                (full.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            full
        }
        if (small !== full) full.recycle()
        return try {
            val dir = previewDir.apply { mkdirs() }
            dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 48L * 60 * 60 * 1000 }?.forEach { it.delete() }
            val file = File(dir, UUID.randomUUID().toString() + ".jpg")
            file.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            Uri.fromFile(file)
        } finally {
            small.recycle()
        }
    }

    private fun InputStream.readUpTo(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private companion object {
        const val PAGE_BYTES = 768 * 1024
        const val IMAGE_BYTES = 5 * 1024 * 1024
        const val SIDE = 960
        const val CACHE_HIT_TTL_MS = 30L * 60 * 1000
        const val CACHE_MISS_TTL_MS = 2L * 60 * 1000
        const val UA_FACEBOOK_BOT = "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"
        const val UA_WHATSAPP = "WhatsApp/2.24.16.76 A"
        const val UA_BROWSER = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }
}

/** Pure HTML / URL parsing helpers for [DeviceLinkPreviews], separated for fast JVM unit testing. */
internal object LinkPreviewParser {
    data class ParsedMeta(
        val title: String?,
        val description: String?,
        val site: String?,
        val imageUrl: String?,
    )

    private val META_TAG = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val LINK_TAG = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val ATTR_REGEX = Regex("""([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""")
    private val TITLE_TAG = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val NUMERIC_ENTITY = Regex("&#(x[0-9a-fA-F]+|[0-9]+);")
    private val YT_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    fun normalizedHost(url: String): String = runCatching {
        URL(url).host.lowercase().removePrefix("www.").removePrefix("m.").removePrefix("mobile.")
    }.getOrDefault("")

    /** Rejects non-HTTP(S) schemes and any host resolving to loopback, private LAN, link-local, multicast, or ULA IPs. */
    fun isSafeUrl(url: URL): Boolean {
        val protocol = url.protocol.lowercase()
        if (protocol != "https" && protocol != "http") return false
        val host = url.host?.trim().orEmpty()
        if (host.isEmpty()) return false
        val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
        if (addresses.isEmpty()) return false
        return addresses.all(::isPublicAddress)
    }

    fun isPublicAddress(address: InetAddress): Boolean {
        if (
            address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) return false
        val bytes = address.address
        if (bytes.size == 4) {
            return isPublicIpv4(bytes, 0)
        }
        if (bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // IPv6 Unique Local Address (fc00::/7)
            if ((b0 and 0xFE) == 0xFC) return false
            // IPv6 Link-Local (fe80::/10)
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return false
            // IPv4-mapped IPv6 (::ffff:0:0/96)
            val isV4Mapped = (0 until 10).all { bytes[it] == 0.toByte() } &&
                bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
            if (isV4Mapped) return isPublicIpv4(bytes, 12)
        }
        return true
    }

    private fun isPublicIpv4(bytes: ByteArray, offset: Int): Boolean {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        if (b0 == 0) return false // 0.0.0.0/8
        if (b0 == 10) return false // 10.0.0.0/8
        if (b0 == 100 && (b1 and 0xC0) == 64) return false // 100.64.0.0/10 (CGNAT)
        if (b0 == 127) return false // 127.0.0.0/8
        if (b0 == 169 && b1 == 254) return false // 169.254.0.0/16
        if (b0 == 172 && b1 in 16..31) return false // 172.16.0.0/12
        if (b0 == 192 && b1 == 168) return false // 192.168.0.0/16
        if (b0 >= 224) return false // Multicast + reserved (224.0.0.0/4, 240.0.0.0/4)
        return true
    }

    fun isMetaHost(host: String): Boolean =
        matches(host, "facebook.com", "fb.watch", "fb.com", "instagram.com", "instagr.am", "threads.net", "threads.com")

    fun isSocialPreviewHost(host: String): Boolean =
        matches(host, "x.com", "twitter.com", "tiktok.com", "vm.tiktok.com", "vt.tiktok.com", "reddit.com", "redd.it")

    fun isGitHubHost(host: String): Boolean = matches(host, "github.com")

    private fun matches(host: String, vararg domains: String): Boolean =
        domains.any { d -> host == d || host.endsWith(".$d") }

    /** Extracts the 11-character YouTube video ID from watch, youtu.be, shorts, live, or embed URLs. */
    fun youtubeVideoId(url: String): String? {
        val parsed = runCatching { URL(url) }.getOrNull() ?: return null
        val host = parsed.host.lowercase().removePrefix("www.").removePrefix("m.").removePrefix("music.")
        if (host != "youtube.com" && host != "youtu.be" && host != "youtube-nocookie.com") return null

        val pathSegments = parsed.path.split('/').filter { it.isNotBlank() }
        val candidate = when {
            host == "youtu.be" -> pathSegments.firstOrNull()
            pathSegments.firstOrNull()?.lowercase() in setOf("shorts", "embed", "live", "v") -> pathSegments.getOrNull(1)
            else -> parsed.query.orEmpty()
                .split('&')
                .firstNotNullOfOrNull { part ->
                    val idx = part.indexOf('=')
                    if (idx > 0 && part.substring(0, idx) == "v") part.substring(idx + 1) else null
                }
        }
        return candidate?.takeIf { YT_ID_REGEX.matches(it) }
    }

    /** Parses Open Graph, Twitter Card, standard meta tags, title, and icon fallback from HTML. */
    fun parseHtml(html: String, baseUrl: String): ParsedMeta? {
        val metaValues = LinkedHashMap<String, String>()
        for (match in META_TAG.findAll(html)) {
            val attrs = parseAttributes(match.value)
            val key = (attrs["property"] ?: attrs["name"] ?: attrs["itemprop"])?.lowercase()?.trim() ?: continue
            val content = attrs["content"]?.let(::decodeHtml)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            metaValues.putIfAbsent(key, content)
        }

        val title = firstNonBlank(
            metaValues["og:title"],
            metaValues["twitter:title"],
            metaValues["title"],
            TITLE_TAG.find(html)?.groupValues?.get(1)?.let(::decodeHtml)?.replace(Regex("\\s+"), " ")?.trim(),
        )
        val description = firstNonBlank(
            metaValues["og:description"],
            metaValues["twitter:description"],
            metaValues["description"],
        )
        val site = firstNonBlank(
            metaValues["og:site_name"],
            metaValues["application-name"],
            normalizedHost(baseUrl).takeIf { it.isNotBlank() },
        )

        val rawImage = firstNonBlank(
            metaValues["og:image:secure_url"],
            metaValues["og:image"],
            metaValues["twitter:image:src"],
            metaValues["twitter:image"],
            extractIconUrl(html),
        )
        val resolvedImage = rawImage?.let { rel ->
            runCatching { URL(URL(baseUrl), rel).toString() }.getOrNull()
        }

        if (title == null && description == null && resolvedImage == null) return null
        return ParsedMeta(title = title, description = description, site = site, imageUrl = resolvedImage)
    }

    /** Fallback card metadata for `https://github.com/<owner>/<repo>` if HTML was truncated or blocked. */
    fun githubFallback(url: String): ParsedMeta? {
        val parsed = runCatching { URL(url) }.getOrNull() ?: return null
        if (!isGitHubHost(parsed.host.lowercase().removePrefix("www."))) return null
        val segments = parsed.path.split('/').filter { it.isNotBlank() }
        if (segments.size < 2) return null
        val owner = segments[0]
        val repo = segments[1]
        if (owner in setOf("settings", "notifications", "explore", "marketplace", "login", "signup", "features")) return null
        return ParsedMeta(
            title = "$owner/$repo",
            description = "View repository on GitHub",
            site = "GitHub",
            imageUrl = "https://opengraph.githubassets.com/1/$owner/$repo",
        )
    }

    /** Clean platform name for chat preview footer (e.g. "Instagram Reel", "Facebook Reel", "YouTube", "GitHub"). */
    fun friendlySiteName(url: String, rawSite: String?): String? {
        val host = normalizedHost(url)
        val path = runCatching { URL(url).path.lowercase() }.getOrDefault("")
        return when {
            matches(host, "instagram.com", "instagr.am") ->
                if (path.contains("/reel/") || path.contains("/reels/")) "Instagram Reel" else "Instagram"
            matches(host, "facebook.com", "fb.watch", "fb.com") ->
                if (path.contains("/reel/") || path.contains("/share/r/") || host == "fb.watch") "Facebook Reel" else "Facebook"
            matches(host, "youtube.com", "youtu.be") ->
                if (path.contains("/shorts/")) "YouTube Shorts" else "YouTube"
            matches(host, "github.com") -> "GitHub"
            matches(host, "tiktok.com") -> "TikTok"
            matches(host, "x.com", "twitter.com") -> "X"
            matches(host, "reddit.com", "redd.it") -> "Reddit"
            !rawSite.isNullOrBlank() -> rawSite
            host.isNotBlank() -> host
            else -> null
        }
    }

    /** Detects generic anti-bot / login-wall pages that don't have real content. */
    fun isLowQualityWall(meta: ParsedMeta, url: String): Boolean {
        val title = meta.title?.trim()?.lowercase().orEmpty()
        if (title.isEmpty() && meta.description.isNullOrBlank()) return true
        val genericWalls = setOf(
            "instagram",
            "login • instagram",
            "log in to facebook",
            "log into facebook",
            "facebook",
            "just a moment...",
            "attention required! | cloudflare",
            "access denied",
            "robot or human?",
        )
        return title in genericWalls && meta.description.isNullOrBlank()
    }

    private fun extractIconUrl(html: String): String? {
        var fallback: String? = null
        for (match in LINK_TAG.findAll(html)) {
            val attrs = parseAttributes(match.value)
            val rel = attrs["rel"]?.lowercase().orEmpty()
            val href = attrs["href"]?.let(::decodeHtml)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if ("apple-touch-icon" in rel) return href
            if (fallback == null && "icon" in rel && !href.endsWith(".ico", ignoreCase = true)) {
                fallback = href
            }
        }
        return fallback
    }

    private fun parseAttributes(tag: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (m in ATTR_REGEX.findAll(tag)) {
            val name = m.groupValues[1].lowercase()
            val value = m.groupValues[2].ifEmpty { m.groupValues[3].ifEmpty { m.groupValues[4] } }
            out[name] = value
        }
        return out
    }

    fun decodeHtml(text: String): String {
        val named = text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&middot;", "·")
            .replace("&bull;", "•")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
        return NUMERIC_ENTITY.replace(named) { m ->
            val raw = m.groupValues[1]
            val codePoint = if (raw.startsWith("x", ignoreCase = true)) {
                raw.substring(1).toIntOrNull(16)
            } else {
                raw.toIntOrNull(10)
            }
            if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                String(Character.toChars(codePoint))
            } else {
                m.value
            }
        }
    }

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }?.trim()
}
