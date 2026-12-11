package com.talkora.ui.stories

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.talkora.core.contracts.NoteSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

internal data class ResolvedAudioStream(
    val videoId: String,
    val url: String,
    val mimeType: String?,
    val bitrate: Int,
    val durationMs: Long?,
    val contentLength: Long?,
    val clientProfile: String,
    val requestHeaders: Map<String, String>,
    val expiresAtEpochMs: Long,
    val isDrc: Boolean = false,
) {
    fun isFresh(nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs < expiresAtEpochMs - URL_EXPIRY_MARGIN_MS

    companion object {
        private const val URL_EXPIRY_MARGIN_MS = 2 * 60 * 1000L
    }
}

/**
 * Online YouTube Music search, suggestions, stream resolution, and chunked export engine,
 * adapted from LastWave's InnerTube + NewPipe + ChunkedRangeDataSource architecture.
 *
 * Songs are stored using their permanent canonical YouTube Music URL
 * (`https://music.youtube.com/watch?v=<videoId>`) inside [NoteSong.previewUrl], which passes
 * Supabase's `https://` validation and resolves to a fresh playable audio stream on any device.
 * Existing iTunes preview URLs remain directly playable for backwards compatibility.
 */
object OnlineMusicEngine {
    private const val TAG = "RelayOnlineMusic"
    private const val MUSIC_ORIGIN = "https://music.youtube.com"
    private const val MUSIC_API = "https://music.youtube.com/youtubei/v1"
    private const val YOUTUBE_ORIGIN = "https://www.youtube.com"
    private const val YOUTUBE_API = "https://www.youtube.com/youtubei/v1"
    private const val WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    private const val FALLBACK_WEB_KEY = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30"
    private const val FALLBACK_WEB_VERSION = "1.20260707.12.00"
    private const val SONG_SEARCH_FILTER = "EgWKAQIIAWoKEAkQBRAKEAMQBA=="
    private const val STREAM_TTL_MS = 4 * 60 * 60 * 1000L
    private const val UNKNOWN_EXPIRY_TTL_MS = 5 * 60 * 1000L
    private const val CLIENT_COOLDOWN_MS = 60_000L
    private const val WEB_CONFIG_RETRY_COOLDOWN_MS = 30_000L
    private const val SEARCH_TIMEOUT_MS = 10_000L
    private const val STREAM_RESOLVE_TOTAL_TIMEOUT_MS = 18_000L
    private const val DIRECT_CLIENT_TIMEOUT_MS = 5_500L
    private const val NEWPIPE_FALLBACK_TIMEOUT_MS = 14_000L
    private const val PROBE_TIMEOUT_MS = 2_500L
    private const val PROBE_AUTH_BOUNDARY_BYTES = 1L * 1024 * 1024
    private const val PROBE_WINDOW_BYTES = 512L * 1024
    private const val PROBE_READ_BYTES = 16L * 1024
    private const val DOWNLOAD_CHUNK_BYTES = 512L * 1024
    private const val JSON_MEDIA_TYPE = "application/json; charset=utf-8"

    private data class WebConfig(
        val apiKey: String,
        val clientVersion: String,
        val visitorData: String?,
    ) {
        fun hasRealVisitorData(): Boolean = isValidVisitorData(visitorData)
    }

    private data class PlayerClient(
        val name: String,
        val version: String,
        val apiKey: String,
        val userAgent: String,
        val osName: String? = null,
        val osVersion: String? = null,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val androidSdkVersion: String? = null,
    )

    private val playerClients = listOf(
        PlayerClient(
            name = "ANDROID_VR",
            version = "1.60.19",
            apiKey = "AIzaSyD-p045F_WzU-vA_YgX20SCx4KAo",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1) gzip",
            osName = "Android",
            osVersion = "12",
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            androidSdkVersion = "32",
        ),
        PlayerClient(
            name = "VISIONOS",
            version = "0.1",
            apiKey = "AIzaSyB-63vPrdThhKuerbB2N_l7Kwwcxj6yUAc",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15",
            osName = "visionOS",
            osVersion = "1.3.21O771",
            deviceMake = "Apple",
            deviceModel = "RealityDevice14,1",
        ),
        PlayerClient(
            name = "TVHTML5",
            version = "7.20260308.08.00",
            apiKey = "AIzaSyAO_FJ2SlqAz8GlBg1fA54p0wDE7Xk80mU",
            userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 6.0) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/4.0 Chrome/76.0.3809.146 TV Safari/537.36",
        ),
        PlayerClient(
            name = "ANDROID_TESTSUITE",
            version = "1.9",
            apiKey = "AIzaSyD-p045F_WzU-vA_YgX20SCx4KAo",
            userAgent = "com.google.android.youtube/1.9 (Linux; U; Android 12) gzip",
            osName = "Android",
            osVersion = "12",
        ),
    )

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .retryOnConnectionFailure(true)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val configMutex = Mutex()
    @Volatile private var webConfig: WebConfig? = null
    @Volatile private var lastConfigFetchMs = 0L
    @Volatile private var lastSuccessfulClientName: String? = null
    @Volatile private var newPipeInitialized = false

    private val searchCache = object : LinkedHashMap<String, List<NoteSong>>(80, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<NoteSong>>?): Boolean = size > 80
    }
    private val searchCacheLock = Any()

    private val streamCache = ConcurrentHashMap<String, ResolvedAudioStream>()
    private val activeResolves = ConcurrentHashMap<String, Deferred<ResolvedAudioStream>>()
    private val failedClientsUntil = ConcurrentHashMap<String, Long>()

    private val videoIdRegex = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val yearRegex = Regex("""^(19|20)\d{2}$""")
    private val statCountRegex = Regex("""^\d+(?:[.,]\d+)?\s*[kKmMbB]?\s*(?:views?|plays?|listens?|streams?|subscribers?|followers?|songs?|tracks?)$""", RegexOption.IGNORE_CASE)

    /** Canonical permanent track URL stored in [NoteSong.previewUrl]. */
    fun canonicalTrackUrl(videoId: String): String = "$MUSIC_ORIGIN/watch?v=$videoId"

    /** Extracts an 11-char YouTube video ID from canonical/share URLs, or null for non-YouTube URLs (e.g. iTunes). */
    fun extractYouTubeVideoId(url: String?): String? {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (videoIdRegex.matches(raw)) return raw
        val parsed = raw.toHttpUrlOrNull() ?: return null
        val host = parsed.host.lowercase()
        return when {
            host == "youtu.be" -> parsed.pathSegments.firstOrNull()?.takeIf { videoIdRegex.matches(it) }
            host == "youtube.com" || host.endsWith(".youtube.com") -> {
                parsed.queryParameter("v")?.takeIf { videoIdRegex.matches(it) }
                    ?: parsed.pathSegments.let { segs ->
                        val idx = segs.indexOfFirst { it == "shorts" || it == "embed" || it == "live" }
                        if (idx >= 0) segs.getOrNull(idx + 1)?.takeIf { videoIdRegex.matches(it) } else null
                    }
            }
            else -> null
        }
    }

    fun isYouTubeTrackUrl(url: String?): Boolean = extractYouTubeVideoId(url) != null

    /** Live YouTube autocomplete suggestions while typing, just like LastWave's SearchRepository. */
    suspend fun getSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val urls = listOf(
            "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=$encoded",
            "https://suggestqueries-clients6.youtube.com/complete/search?client=firefox&ds=yt&q=$encoded",
        )
        for (url in urls) {
            val parsed = runCatching {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", WEB_USER_AGENT)
                    .build()
                http.newCall(request).execute().use { res ->
                    if (!res.isSuccessful) return@use emptyList()
                    val body = res.body?.string().orEmpty()
                    val arr = JSONArray(body).optJSONArray(1) ?: return@use emptyList()
                    List(arr.length()) { i -> arr.optString(i).trim() }.filter { it.isNotBlank() }.take(8)
                }
            }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) return@withContext parsed
        }
        emptyList()
    }

    /**
     * Account-free YouTube Music song search (InnerTube WEB_REMIX -> WEB fallback -> iTunes safety net).
     */
    suspend fun searchSongsResult(query: String, limit: Int = 25): Result<List<NoteSong>> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext Result.success(emptyList())
        val cacheKey = clean.lowercase()
        synchronized(searchCacheLock) {
            searchCache[cacheKey]?.let { return@withContext Result.success(it.take(limit)) }
        }
        runCatching {
            val ytSongs = searchInnerTubeSongs(clean, limit)
            val finalSongs = ytSongs.ifEmpty {
                // Network-level safety fallback if YouTube is unreachable in a given environment.
                searchItunesFallback(clean)
            }
            if (finalSongs.isNotEmpty()) {
                synchronized(searchCacheLock) {
                    searchCache[cacheKey] = finalSongs
                }
            }
            finalSongs.take(limit)
        }
    }

    /** Fire-and-forget stream pre-warming so tapping Play starts almost instantly. */
    fun prefetchStream(song: NoteSong) {
        val videoId = extractYouTubeVideoId(song.previewUrl) ?: return
        val cacheKey = streamCacheKey(videoId, preferM4a = false)
        if (streamCache[cacheKey]?.isFresh() == true) return
        engineScope.launch {
            runCatching { resolveAudioStream(videoId, preferM4a = false) }
        }
    }

    /**
     * Resolves a playable googlevideo audio URL by racing LastWave's direct InnerTube fast path
     * against NewPipeExtractor fallback, verifying playability with a 1 MiB boundary byte-probe.
     */
    internal suspend fun resolveAudioStream(
        videoId: String,
        preferM4a: Boolean = false,
        forceRefresh: Boolean = false,
    ): ResolvedAudioStream = withContext(Dispatchers.IO) {
        require(videoId.isNotBlank()) { "Missing videoId" }
        val key = streamCacheKey(videoId, preferM4a)
        if (!forceRefresh) {
            streamCache[key]?.takeIf { it.isFresh() }?.let { return@withContext it }
        } else {
            streamCache.remove(key)
        }

        fun createDeferred(): Deferred<ResolvedAudioStream> {
            val deferred = engineScope.async(start = CoroutineStart.LAZY) {
                withTimeout(STREAM_RESOLVE_TOTAL_TIMEOUT_MS) {
                    resolveAudioStreamInternal(videoId, preferM4a)
                }
            }
            deferred.invokeOnCompletion { activeResolves.remove(key, deferred) }
            return deferred
        }

        val shared = if (forceRefresh) {
            createDeferred().also { fresh ->
                activeResolves.put(key, fresh)?.cancel()
            }
        } else {
            activeResolves.computeIfAbsent(key) { createDeferred() }
        }
        shared.start()
        shared.await()
    }

    internal fun reportPlaybackFailure(videoId: String, clientProfile: String?) {
        streamCache.keys.removeIf { it.startsWith("$videoId|") }
        if (!clientProfile.isNullOrBlank() && clientProfile != "NEWPIPE") {
            failedClientsUntil["$videoId|$clientProfile"] = System.currentTimeMillis() + CLIENT_COOLDOWN_MS
        } else {
            runCatching { YoutubeJavaScriptPlayerManager.clearAllCaches() }
        }
    }

    /**
     * Builds an unclipped [MediaSource] for either a YouTube Music stream (resolved on-demand +
     * [ChunkedRangeDataSource]) or a direct HTTPS audio URL, plus the resolved duration when known.
     */
    @OptIn(UnstableApi::class)
    private suspend fun buildAudioMediaSource(song: NoteSong): Result<Pair<MediaSource, Long?>> {
        val videoId = extractYouTubeVideoId(song.previewUrl)
        if (videoId == null) {
            val safeDuration = song.durationMs.takeIf { it > 0L } ?: 29_500L
            val httpFactory = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10_000)
                .setReadTimeoutMs(12_000)
                .setDefaultRequestProperties(mapOf("User-Agent" to "Relay-Android/1.0"))
            val source = ProgressiveMediaSource.Factory(httpFactory)
                .createMediaSource(MediaItem.fromUri(song.previewUrl))
            return Result.success(source to safeDuration)
        }

        val resolved = runCatching { resolveAudioStream(videoId, preferM4a = false) }
            .getOrElse { return Result.failure(it) }
        val totalDuration = resolved.durationMs?.takeIf { it > 0L }
            ?: song.durationMs.takeIf { it > 0L }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(12_000)
            .setDefaultRequestProperties(resolved.requestHeaders)

        val activeProfile = AtomicReference(resolved.clientProfile)
        val refresher = ChunkedRangeDataSource.StreamRefresher {
            reportPlaybackFailure(videoId, activeProfile.get())
            runCatching {
                val fresh = runBlocking(Dispatchers.IO) {
                    resolveAudioStream(videoId, preferM4a = false, forceRefresh = true)
                }
                activeProfile.set(fresh.clientProfile)
                ChunkedRangeDataSource.Replacement(Uri.parse(fresh.url), fresh.requestHeaders)
            }.getOrNull()
        }

        val source = ProgressiveMediaSource.Factory(
            ChunkedRangeDataSource.Factory(httpFactory, refresher = refresher),
        ).createMediaSource(MediaItem.fromUri(resolved.url))
        return Result.success(source to totalDuration)
    }

    /**
     * Prepares [player] with a [ClippingMediaSource] locked to `[startMs, startMs + clipDurationMs]`
     * (with looping via `REPEAT_MODE_ONE`). Unlike `ProgressiveMediaSource.Factory`, wrapping in
     * [ClippingMediaSource] guarantees playback starts at [startMs] even past 60s+.
     */
    @OptIn(UnstableApi::class)
    internal suspend fun prepareSongOnPlayer(
        player: ExoPlayer,
        song: NoteSong,
        startMs: Int,
        clipDurationMs: Long,
        playWhenReady: Boolean = true,
    ): Result<Long?> {
        val (baseSource, totalDuration) = buildAudioMediaSource(song).getOrElse { return Result.failure(it) }
        val safeClip = clipDurationMs.coerceIn(MIN_CLIP_MS, MAX_CLIP_MS)
        val start = if (totalDuration != null) {
            startMs.toLong().coerceIn(0L, (totalDuration - safeClip).coerceAtLeast(0L))
        } else {
            startMs.toLong().coerceAtLeast(0L)
        }
        val end = if (totalDuration != null) {
            (start + safeClip).coerceAtMost(totalDuration)
        } else {
            start + safeClip
        }
        val clipped = ClippingMediaSource(
            baseSource,
            start * 1_000L,
            end.coerceAtLeast(start + 1_000L) * 1_000L,
        )
        withContext(Dispatchers.Main) {
            player.setMediaSource(clipped)
            player.prepare()
            player.playWhenReady = playWhenReady
        }
        return Result.success(totalDuration)
    }

    /**
     * Prepares the full unclipped song on [player] starting immediately at [initialStartMs], so
     * interactive scrubbing in the music picker can seek instantly via `player.seekTo(...)`
     * without re-resolving or re-preparing the stream.
     */
    @OptIn(UnstableApi::class)
    internal suspend fun prepareFullSongOnPlayer(
        player: ExoPlayer,
        song: NoteSong,
        initialStartMs: Int,
        playWhenReady: Boolean = true,
    ): Result<Long?> {
        val (baseSource, totalDuration) = buildAudioMediaSource(song).getOrElse { return Result.failure(it) }
        val start = if (totalDuration != null) {
            initialStartMs.toLong().coerceIn(0L, (totalDuration - 1_000L).coerceAtLeast(0L))
        } else {
            initialStartMs.toLong().coerceAtLeast(0L)
        }
        withContext(Dispatchers.Main) {
            player.setMediaSource(baseSource, start)
            player.prepare()
            player.playWhenReady = playWhenReady
        }
        return Result.success(totalDuration)
    }

    /** Legacy overload kept for callers that only hold a URL. */
    internal suspend fun loadArtworkBitmap(url: String?, maxSide: Int = 512): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        val clean = url?.trim().orEmpty()
        if (!clean.startsWith("https://")) return@withContext null
        runCatching {
            val req = Request.Builder()
                .url(clean)
                .header("User-Agent", WEB_USER_AGENT)
                .build()
            val bytes = http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching null
                res.body?.bytes()
            } ?: return@runCatching null
            val raw = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            val longest = maxOf(raw.width, raw.height)
            if (longest <= maxSide) {
                raw
            } else {
                val scale = maxSide.toFloat() / longest.toFloat()
                android.graphics.Bitmap.createScaledBitmap(
                    raw,
                    (raw.width * scale).toInt().coerceAtLeast(1),
                    (raw.height * scale).toInt().coerceAtLeast(1),
                    true,
                ).also { if (it !== raw) raw.recycle() }
            }
        }.getOrNull()
    }

    /**
     * Downloads the audio track into `cacheDir/music` for Story MP4 export via Media3 Transformer.
     * For YouTube Music tracks, prefers M4A (AAC) and reads in bounded 512 KB HTTP Range chunks
     * so YouTube never throttles or returns HTTP 403 mid-download.
     */
    suspend fun downloadAudioForExport(context: Context, song: NoteSong): File? = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "music").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 6 * 3_600_000L }?.forEach { it.delete() }

        val videoId = extractYouTubeVideoId(song.previewUrl)
        if (videoId == null) {
            return@withContext downloadDirectFile(dir, song.previewUrl, "m4a", mapOf("User-Agent" to "Relay-Android/1.0"))
        }

        repeat(2) { attempt ->
            val stream = runCatching {
                resolveAudioStream(videoId, preferM4a = true, forceRefresh = attempt > 0)
            }.getOrNull() ?: return@withContext null
            val ext = when {
                stream.mimeType?.contains("webm", ignoreCase = true) == true -> "webm"
                stream.mimeType?.contains("ogg", ignoreCase = true) == true -> "ogg"
                else -> "m4a"
            }
            val file = downloadChunkedAudio(dir, stream, ext)
            if (file != null) return@withContext file
            reportPlaybackFailure(videoId, stream.clientProfile)
        }
        null
    }

    private fun downloadChunkedAudio(dir: File, stream: ResolvedAudioStream, ext: String): File? {
        val target = File(dir, "yt_${stream.videoId}_${UUID.randomUUID().toString().take(8)}.$ext")
        return runCatching {
            val declaredTotal = stream.contentLength
                ?: stream.url.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L }
            target.outputStream().buffered().use { out ->
                var pos = 0L
                var total = declaredTotal ?: -1L
                while (total < 0L || pos < total) {
                    val end = if (total > 0L) minOf(pos + DOWNLOAD_CHUNK_BYTES - 1, total - 1) else pos + DOWNLOAD_CHUNK_BYTES - 1
                    val req = Request.Builder()
                        .url(stream.url)
                        .header("Range", "bytes=$pos-$end")
                        .header("Accept", "audio/*,*/*;q=0.8")
                        .header("Accept-Encoding", "identity")
                        .apply {
                            stream.requestHeaders.forEach { (k, v) -> header(k, v) }
                        }
                        .build()
                    http.newCall(req).execute().use { res ->
                        if (res.code == 416) {
                            total = pos
                            return@use
                        }
                        if (res.code !in 200..299) {
                            throw IOException("Chunk HTTP ${res.code} at $pos")
                        }
                        if (total < 0L) {
                            val cr = res.header("Content-Range")
                            val parsedTotal = cr?.substringAfterLast('/')?.trim()?.toLongOrNull()
                            if (parsedTotal != null && parsedTotal > 0L) {
                                total = parsedTotal
                            } else if (res.code == 200) {
                                val cl = res.body?.contentLength() ?: -1L
                                if (cl > 0L) total = cl
                            }
                        }
                        val body = res.body ?: throw IOException("Empty chunk body")
                        val copied = body.byteStream().copyTo(out)
                        if (copied <= 0L) {
                            total = pos
                        } else {
                            pos += copied
                            if (res.code == 200) total = pos
                        }
                    }
                }
                out.flush()
            }
            target.takeIf { it.exists() && it.length() > 4096L } ?: run {
                target.delete()
                null
            }
        }.onFailure {
            target.delete()
            Log.w(TAG, "Chunked audio export download failed for ${stream.videoId}: ${it.message}")
        }.getOrNull()
    }

    private fun downloadDirectFile(dir: File, url: String, ext: String, headers: Map<String, String>): File? {
        val target = File(dir, "clip_${UUID.randomUUID().toString().take(8)}.$ext")
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching null
                val body = res.body ?: return@runCatching null
                body.byteStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
            target.takeIf { it.exists() && it.length() > 1024L } ?: run {
                target.delete()
                null
            }
        }.onFailure { target.delete() }.getOrNull()
    }

    // -------------------------------------------------------------------------
    // InnerTube Music Search (ported from LastWave's InnerTubeMusicApi + Parsers)
    // -------------------------------------------------------------------------

    private suspend fun searchInnerTubeSongs(query: String, limit: Int): List<NoteSong> {
        var config = getWebConfig()
        fun runMusicSearch(params: String?): List<NoteSong> {
            val body = JSONObject().apply {
                put("context", webContext("WEB_REMIX", config.clientVersion, config.visitorData))
                put("query", query)
                if (params != null) put("params", params)
            }
            val root = postJson(
                url = "$MUSIC_API/search?key=${config.apiKey}&prettyPrint=false",
                body = body,
                clientName = "WEB_REMIX",
                clientVersion = config.clientVersion,
                userAgent = WEB_USER_AGENT,
                origin = MUSIC_ORIGIN,
                referer = "$MUSIC_ORIGIN/",
                visitorData = config.visitorData,
                timeoutMs = SEARCH_TIMEOUT_MS,
            )
            return parseSongRenderers(root)
        }

        var results = runCatching { runMusicSearch(SONG_SEARCH_FILTER) }.getOrDefault(emptyList())
        if (results.isEmpty()) {
            results = runCatching { runMusicSearch(null) }.getOrDefault(emptyList())
        }
        if (results.isEmpty()) {
            // Fallback to standard YouTube WEB search when WEB_REMIX is region-restricted.
            results = runCatching {
                val body = JSONObject().apply {
                    put("context", webContext("WEB", "2.20261011.05.00", null))
                    put("query", "$query song")
                }
                val root = postJson(
                    url = "$YOUTUBE_API/search?key=AIzaSyAO_FJ2SlqAz8GlBg1fA54p0wDE7Xk80mU&prettyPrint=false",
                    body = body,
                    clientName = "WEB",
                    clientVersion = "2.20261011.05.00",
                    userAgent = WEB_USER_AGENT,
                    origin = YOUTUBE_ORIGIN,
                    referer = "$YOUTUBE_ORIGIN/",
                    visitorData = null,
                    timeoutMs = SEARCH_TIMEOUT_MS,
                )
                parseSongRenderers(root)
            }.getOrDefault(emptyList())
        }

        return results
            .distinctBy { it.previewUrl }
            .sortedByDescending { song ->
                val art = song.artworkUrl.orEmpty()
                val isSquareYtMusic = (art.contains("googleusercontent.com") || art.contains("ggpht.com")) && !art.contains("ytimg.com")
                (if (isSquareYtMusic) 2 else 0) + (if (song.durationMs > 0L) 1 else 0)
            }
            .take(limit)
    }

    internal fun parseSongRenderers(root: JSONObject): List<NoteSong> {
        val out = ArrayList<NoteSong>()
        val cards = ArrayList<JSONObject>()
        collectObjects(root, "musicCardShelfRenderer", cards)
        cards.mapNotNullTo(out, ::parseCardShelfSong)

        val rows = ArrayList<JSONObject>()
        collectObjects(root, "musicResponsiveListItemRenderer", rows)
        rows.mapNotNullTo(out, ::parseResponsiveSong)

        val panelRows = ArrayList<JSONObject>()
        collectObjects(root, "playlistPanelVideoRenderer", panelRows)
        panelRows.mapNotNullTo(out, ::parsePanelSong)

        if (out.isEmpty()) {
            val videos = ArrayList<JSONObject>()
            collectObjects(root, "videoRenderer", videos)
            collectObjects(root, "compactVideoRenderer", videos)
            videos.mapNotNullTo(out, ::parseVideoRenderer)
        }
        return out.distinctBy { it.previewUrl }
    }

    private fun parseCardShelfSong(renderer: JSONObject): NoteSong? {
        val videoId = directWatchVideoId(renderer)
            ?: renderer.optJSONObject("onTap")?.optJSONObject("watchEndpoint")?.optString("videoId")?.takeIf { videoIdRegex.matches(it) }
            ?: findVideoId(renderer)
            ?: return null
        val title = textFromRuns(renderer.optJSONObject("title")) ?: return null
        val subRuns = runsOf(renderer.optJSONObject("subtitle"))
        val artist = extractArtist(subRuns)
        val durationSec = subRuns.firstNotNullOfOrNull { parseDurationSeconds(it.optString("text")) }
        val art = extractArtworkUrl(renderer)
        return NoteSong(
            title = title.take(120),
            artist = artist.take(120),
            artworkUrl = art,
            previewUrl = canonicalTrackUrl(videoId),
            startMs = 0,
            durationMs = (durationSec ?: 0) * 1_000L,
        )
    }

    private fun parseResponsiveSong(renderer: JSONObject): NoteSong? {
        val videoId = directWatchVideoId(renderer) ?: findVideoId(renderer) ?: return null
        val columns = renderer.optJSONArray("flexColumns")
        val title = columns?.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.let(::textFromRuns)
            ?: textFromRuns(renderer.optJSONObject("title"))
            ?: return null

        val detailRuns = ArrayList<JSONObject>()
        if (columns != null) {
            for (i in 1 until columns.length()) {
                val textObj = columns.optJSONObject(i)
                    ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                    ?.optJSONObject("text")
                detailRuns.addAll(runsOf(textObj))
            }
        }
        val fixed = renderer.optJSONArray("fixedColumns")
        if (fixed != null) {
            for (i in 0 until fixed.length()) {
                val textObj = fixed.optJSONObject(i)
                    ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")
                    ?.optJSONObject("text")
                detailRuns.addAll(runsOf(textObj))
            }
        }
        detailRuns.addAll(runsOf(renderer.optJSONObject("subtitle")))

        val artist = extractArtist(detailRuns)
        val durationSec = detailRuns.firstNotNullOfOrNull { parseDurationSeconds(it.optString("text")) }
            ?: renderer.optString("lengthSeconds").toIntOrNull()
        val art = extractArtworkUrl(renderer)
        return NoteSong(
            title = title.take(120),
            artist = artist.take(120),
            artworkUrl = art,
            previewUrl = canonicalTrackUrl(videoId),
            startMs = 0,
            durationMs = (durationSec ?: 0) * 1_000L,
        )
    }

    private fun parsePanelSong(renderer: JSONObject): NoteSong? {
        if (renderer.has("unplayableText")) return null
        val videoId = renderer.optString("videoId").takeIf { videoIdRegex.matches(it) }
            ?: renderer.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")?.takeIf { videoIdRegex.matches(it) }
            ?: return null
        val title = textFromRuns(renderer.optJSONObject("title")) ?: return null
        val subRuns = runsOf(renderer.optJSONObject("longBylineText") ?: renderer.optJSONObject("shortBylineText"))
        val artist = extractArtist(subRuns)
        val durationSec = runsOf(renderer.optJSONObject("lengthText"))
            .firstNotNullOfOrNull { parseDurationSeconds(it.optString("text")) }
        val art = extractArtworkUrl(renderer)
        return NoteSong(
            title = title.take(120),
            artist = artist.take(120),
            artworkUrl = art,
            previewUrl = canonicalTrackUrl(videoId),
            startMs = 0,
            durationMs = (durationSec ?: 0) * 1_000L,
        )
    }

    private fun parseVideoRenderer(renderer: JSONObject): NoteSong? {
        val videoId = renderer.optString("videoId").takeIf { videoIdRegex.matches(it) } ?: return null
        val title = textFromRuns(renderer.optJSONObject("title")) ?: return null
        val artist = textFromRuns(renderer.optJSONObject("ownerText"))
            ?: textFromRuns(renderer.optJSONObject("shortBylineText"))
            ?: "Unknown artist"
        val durationSec = renderer.optJSONObject("lengthText")?.optString("simpleText")?.let(::parseDurationSeconds)
            ?: renderer.optString("lengthSeconds").toIntOrNull()
        val art = extractArtworkUrl(renderer)
        return NoteSong(
            title = title.take(120),
            artist = artist.take(120),
            artworkUrl = art,
            previewUrl = canonicalTrackUrl(videoId),
            startMs = 0,
            durationMs = (durationSec ?: 0) * 1_000L,
        )
    }

    private fun directWatchVideoId(renderer: JSONObject): String? {
        val candidates = listOf(
            renderer.optJSONObject("playlistItemData")?.optString("videoId"),
            renderer.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId"),
            (renderer.optJSONObject("overlay") ?: renderer.optJSONObject("thumbnailOverlay"))
                ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId"),
            renderer.optJSONObject("onTap")?.optJSONObject("watchEndpoint")?.optString("videoId"),
            renderer.optJSONArray("flexColumns")?.optJSONObject(0)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")?.optJSONArray("runs")?.optJSONObject(0)
                ?.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
                ?.optString("videoId"),
        )
        return candidates.firstOrNull { !it.isNullOrBlank() && videoIdRegex.matches(it) }
    }

    private fun extractArtist(runs: List<JSONObject>): String {
        val linked = runs.firstOrNull { run ->
            run.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                ?.startsWith("UC") == true
        }?.optString("text")?.trim()
        if (!linked.isNullOrBlank()) return linked
        return runs.mapNotNull { it.optString("text").trim().takeIf(String::isNotBlank) }
            .firstOrNull(::isLikelyArtistDetail)
            ?: "Unknown artist"
    }

    private fun isLikelyArtistDetail(value: String): Boolean {
        val v = value.trim()
        if (v.isEmpty() || v in setOf("•", "·", "-", "Song", "Video", "Album", "Single", "EP", "Playlist")) return false
        if (parseDurationSeconds(v) != null || yearRegex.matches(v) || statCountRegex.matches(v)) return false
        val low = v.lowercase()
        if (low.contains(" view") || low.contains(" play") || low.contains(" listen") || low.contains(" subscriber")) return false
        return true
    }

    private fun extractArtworkUrl(renderer: JSONObject): String? {
        val thumbNode = renderer.optJSONObject("thumbnail")
            ?: renderer.optJSONObject("thumbnailRenderer")
            ?: renderer
        val found = ArrayList<JSONArray>()
        collectArrays(thumbNode, "thumbnails", found)
        val bestArr = found.firstOrNull { it.length() > 0 } ?: return null
        val raw = bestArr.optJSONObject(bestArr.length() - 1)?.optString("url")
            ?: bestArr.optJSONObject(0)?.optString("url")
            ?: return null
        if (raw.isBlank()) return null
        val url = if (raw.startsWith("//")) "https:$raw" else raw
        if (!url.startsWith("https://")) return null
        return if ((url.contains("googleusercontent.com") || url.contains("ggpht.com")) && '=' in url) {
            url.substringBeforeLast('=') + "=w544-h544-l90-rj"
        } else {
            url
        }
    }

    private fun textFromRuns(obj: JSONObject?): String? {
        if (obj == null) return null
        val runs = obj.optJSONArray("runs")
        if (runs != null && runs.length() > 0) {
            val joined = buildString {
                for (i in 0 until runs.length()) {
                    append(runs.optJSONObject(i)?.optString("text").orEmpty())
                }
            }.trim()
            if (joined.isNotEmpty()) return joined
        }
        return obj.optString("simpleText").trim().takeIf { it.isNotEmpty() }
    }

    private fun runsOf(obj: JSONObject?): List<JSONObject> {
        val arr = obj?.optJSONArray("runs") ?: return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let(::add)
            }
        }
    }

    private fun collectObjects(node: Any?, key: String, out: MutableList<JSONObject>) {
        when (node) {
            is JSONObject -> {
                val iter = node.keys()
                while (iter.hasNext()) {
                    val k = iter.next()
                    val v = node.opt(k)
                    if (k == key && v is JSONObject) out.add(v)
                    collectObjects(v, key, out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) collectObjects(node.opt(i), key, out)
            }
        }
    }

    private fun collectArrays(node: Any?, key: String, out: MutableList<JSONArray>) {
        when (node) {
            is JSONObject -> {
                val iter = node.keys()
                while (iter.hasNext()) {
                    val k = iter.next()
                    val v = node.opt(k)
                    if (k == key && v is JSONArray) out.add(v)
                    collectArrays(v, key, out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) collectArrays(node.opt(i), key, out)
            }
        }
    }

    private fun findVideoId(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                val direct = node.optString("videoId")
                if (direct.isNotBlank() && videoIdRegex.matches(direct)) return direct
                val iter = node.keys()
                while (iter.hasNext()) {
                    findVideoId(node.opt(iter.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findVideoId(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    internal fun parseDurationSeconds(value: String): Int? {
        val rawParts = value.trim().split(':')
        if (rawParts.size !in 2..3) return null
        val parts = rawParts.map { it.toIntOrNull() ?: return null }
        if (parts.any { it < 0 }) return null
        return parts.fold(0) { total, part -> total * 60 + part }
    }

    // -------------------------------------------------------------------------
    // Audio Stream Resolver (Direct InnerTube fast path raced with NewPipe)
    // -------------------------------------------------------------------------

    private suspend fun resolveAudioStreamInternal(
        videoId: String,
        preferM4a: Boolean,
    ): ResolvedAudioStream = coroutineScope {
        val channel = Channel<ResolvedAudioStream>(2)
        val jobs = listOf(
            launch(Dispatchers.IO) {
                val direct = runCatching { resolveDirectFastPath(videoId, preferM4a) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
                if (direct != null) channel.trySend(direct)
            },
            launch(Dispatchers.IO) {
                val extracted = runCatching {
                    withTimeoutOrNull(NEWPIPE_FALLBACK_TIMEOUT_MS) {
                        resolveWithNewPipe(videoId, preferM4a)
                    }
                }.onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
                if (extracted != null) channel.trySend(extracted)
            },
        )
        val remaining = AtomicInteger(jobs.size)
        jobs.forEach { job ->
            job.invokeOnCompletion {
                if (remaining.decrementAndGet() == 0) channel.close()
            }
        }
        try {
            val winner = channel.receiveCatching().getOrNull()
                ?: throw IOException("Unable to resolve playable audio for $videoId")
            streamCache[streamCacheKey(videoId, preferM4a)] = winner
            winner
        } finally {
            channel.close()
            jobs.forEach { it.cancel() }
        }
    }

    private suspend fun resolveDirectFastPath(videoId: String, preferM4a: Boolean): ResolvedAudioStream? {
        val config = runCatching { withTimeoutOrNull(4_000L) { getWebConfig() } }.getOrNull()
        val visitorData = config?.visitorData?.takeIf(::isValidVisitorData)
        val now = System.currentTimeMillis()
        val ordered = playerClients
            .filter { now >= (failedClientsUntil["$videoId|${it.name}"] ?: 0L) }
            .sortedBy { if (it.name == lastSuccessfulClientName) 0 else 1 }

        for (client in ordered) {
            val resolved = runCatching {
                withTimeoutOrNull(DIRECT_CLIENT_TIMEOUT_MS) {
                    resolveFromDirectClient(videoId, client, visitorData, preferM4a)
                }
            }.onFailure {
                if (it is CancellationException) throw it
            }.getOrNull()
            if (resolved != null) {
                lastSuccessfulClientName = client.name
                return resolved
            }
        }
        return null
    }

    private fun resolveFromDirectClient(
        videoId: String,
        client: PlayerClient,
        visitorData: String?,
        preferM4a: Boolean,
    ): ResolvedAudioStream? {
        val body = JSONObject().apply {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", client.name)
                    put("clientVersion", client.version)
                    put("hl", "en")
                    put("gl", "US")
                    if (isValidVisitorData(visitorData)) put("visitorData", visitorData)
                    client.osName?.let { put("osName", it) }
                    client.osVersion?.let { put("osVersion", it) }
                    client.deviceMake?.let { put("deviceMake", it) }
                    client.deviceModel?.let { put("deviceModel", it) }
                    client.androidSdkVersion?.let { put("androidSdkVersion", it) }
                })
            })
        }
        val root = postJson(
            url = "$YOUTUBE_API/player?key=${client.apiKey}&prettyPrint=false",
            body = body,
            clientName = client.name,
            clientVersion = client.version,
            userAgent = client.userAgent,
            origin = YOUTUBE_ORIGIN,
            referer = "$YOUTUBE_ORIGIN/",
            visitorData = visitorData,
            timeoutMs = DIRECT_CLIENT_TIMEOUT_MS,
        )
        val streaming = root.optJSONObject("streamingData") ?: return null
        val responseExpiry = streaming.optString("expiresInSeconds").toLongOrNull()
            ?.let { System.currentTimeMillis() + it.coerceAtLeast(1L) * 1_000L }
        val durationSec = root.optJSONObject("videoDetails")?.optString("lengthSeconds")?.toLongOrNull()
        val headers = buildMap {
            put("User-Agent", client.userAgent)
            put("Origin", MUSIC_ORIGIN)
            put("Referer", "$MUSIC_ORIGIN/")
            if (!visitorData.isNullOrBlank()) put("X-Goog-Visitor-Id", visitorData)
        }
        val candidates = ArrayList<ResolvedAudioStream>()
        fun collectFormats(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                val mime = f.optString("mimeType")
                if (!mime.startsWith("audio/", ignoreCase = true)) continue
                val cleanMime = mime.substringBefore(';').lowercase()
                if (cleanMime !in setOf("audio/mp4", "audio/m4a", "audio/webm", "audio/ogg", "audio/mpeg")) continue
                val directUrl = f.optString("url").takeIf { it.startsWith("https://") }
                    ?: (f.optString("signatureCipher").ifBlank { f.optString("cipher") })
                        .takeIf { it.isNotBlank() }
                        ?.let { decipherWithNewPipe(videoId, it) }
                    ?: continue
                val expiry = listOfNotNull(streamExpiryEpochMs(directUrl), responseExpiry).minOrNull()
                    ?: (System.currentTimeMillis() + UNKNOWN_EXPIRY_TTL_MS)
                candidates += ResolvedAudioStream(
                    videoId = videoId,
                    url = directUrl,
                    mimeType = cleanMime,
                    bitrate = f.optInt("bitrate", 0),
                    durationMs = f.optString("approxDurationMs").toLongOrNull()
                        ?: durationSec?.takeIf { it > 0L }?.times(1_000L),
                    contentLength = f.optString("contentLength").toLongOrNull(),
                    clientProfile = client.name,
                    requestHeaders = headers,
                    expiresAtEpochMs = expiry,
                    isDrc = f.optString("isDrc") == "true" || isDrcAudioUrl(directUrl),
                )
            }
        }
        collectFormats(streaming.optJSONArray("adaptiveFormats"))
        collectFormats(streaming.optJSONArray("formats"))

        val ordered = candidates.sortedWith(
            compareBy<ResolvedAudioStream> { it.isDrc }
                .thenBy { audioCodecRank(it.mimeType, preferM4a) }
                .thenByDescending { it.bitrate },
        )
        return ordered.take(4).firstOrNull(::probePlayable)
    }

    private fun resolveWithNewPipe(videoId: String, preferM4a: Boolean): ResolvedAudioStream? {
        ensureNewPipeInitialized()
        val now = System.currentTimeMillis()
        val info = StreamInfo.getInfo(ServiceList.YouTube, "$YOUTUBE_ORIGIN/watch?v=$videoId")
        val headers = mapOf(
            "User-Agent" to WEB_USER_AGENT,
            "Origin" to YOUTUBE_ORIGIN,
            "Referer" to "$YOUTUBE_ORIGIN/watch?v=$videoId",
        )
        val candidates = info.audioStreams
            .filter { it.content.orEmpty().startsWith("https://") }
            .map { stream ->
                val url = stream.content
                val reported = maxOf(stream.averageBitrate, stream.bitrate)
                val bitrateBps = if (reported in 1..9_999) reported * 1_000 else reported
                ResolvedAudioStream(
                    videoId = videoId,
                    url = url,
                    mimeType = stream.format?.mimeType?.substringBefore(';')?.lowercase(),
                    bitrate = bitrateBps,
                    durationMs = stream.itagItem?.approxDurationMs?.takeIf { it > 0L }
                        ?: info.duration.takeIf { it > 0L }?.times(1_000L),
                    contentLength = stream.itagItem?.contentLength?.takeIf { it > 0L },
                    clientProfile = "NEWPIPE",
                    requestHeaders = headers,
                    expiresAtEpochMs = streamExpiryEpochMs(url) ?: (now + STREAM_TTL_MS),
                    isDrc = isDrcAudioUrl(url),
                )
            }
            .sortedWith(
                compareBy<ResolvedAudioStream> { it.isDrc }
                    .thenBy { audioCodecRank(it.mimeType, preferM4a) }
                    .thenByDescending { it.bitrate },
            )
        return candidates.take(4).firstOrNull(::probePlayable)
    }

    private fun audioCodecRank(mimeType: String?, preferM4a: Boolean): Int {
        val m = mimeType.orEmpty().lowercase()
        val isM4a = m.contains("mp4") || m.contains("m4a")
        val isWebm = m.contains("webm") || m.contains("ogg")
        return when {
            preferM4a && isM4a -> 0
            !preferM4a && isWebm -> 0
            isM4a -> 1
            isWebm -> 2
            else -> 3
        }
    }

    private fun decipherWithNewPipe(videoId: String, signatureCipher: String): String? {
        ensureNewPipeInitialized()
        val params = "https://cipher.invalid/?$signatureCipher".toHttpUrlOrNull() ?: return null
        var resolved = params.queryParameter("url") ?: return null
        val s = params.queryParameter("s")
        if (!s.isNullOrBlank()) {
            val sig = runCatching {
                YoutubeJavaScriptPlayerManager.deobfuscateSignature(videoId, s)
            }.getOrNull() ?: return null
            val sp = params.queryParameter("sp") ?: "signature"
            val sep = if ('?' in resolved) "&" else "?"
            resolved = "$resolved$sep${Uri.encode(sp)}=${Uri.encode(sig)}"
        }
        return runCatching {
            YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, resolved)
        }.getOrDefault(resolved)
    }

    /**
     * Byte-probes past the 1 MiB boundary when possible (matching LastWave's playbackProbeRequest)
     * so URLs that only serve the opening chunk and 403 later are rejected up front.
     */
    private fun probePlayable(stream: ResolvedAudioStream): Boolean {
        val clen = stream.contentLength
            ?: stream.url.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L }
        val start = if (clen != null && clen > PROBE_AUTH_BOUNDARY_BYTES + PROBE_READ_BYTES) {
            PROBE_AUTH_BOUNDARY_BYTES
        } else {
            0L
        }
        val end = (start + PROBE_WINDOW_BYTES - 1).let { if (clen != null) minOf(it, clen - 1) else it }
        val req = Request.Builder()
            .url(stream.url)
            .header("Accept", "audio/*,*/*;q=0.8")
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=$start-$end")
            .apply { stream.requestHeaders.forEach { (k, v) -> header(k, v) } }
            .build()
        val call = http.newCall(req)
        call.timeout().timeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        return runCatching {
            call.execute().use { res ->
                if (res.code == 403 || res.code == 410) return@use false
                val ct = res.header("Content-Type").orEmpty().lowercase()
                val playableType = !ct.contains("text/html") && !ct.contains("application/json") && !ct.contains("text/plain")
                (res.code == 200 || res.code == 206) && playableType
            }
        }.getOrDefault(false)
    }

    // -------------------------------------------------------------------------
    // WebConfig Bootstrap & HTTP helpers
    // -------------------------------------------------------------------------

    private suspend fun getWebConfig(): WebConfig {
        webConfig?.takeIf { it.hasRealVisitorData() }?.let { return it }
        return configMutex.withLock {
            webConfig?.takeIf { it.hasRealVisitorData() }?.let { return@withLock it }
            val now = System.currentTimeMillis()
            if (now - lastConfigFetchMs >= WEB_CONFIG_RETRY_COOLDOWN_MS) {
                lastConfigFetchMs = now
                val fetched = runCatching { fetchWebConfig() }.getOrNull()
                if (fetched != null) {
                    webConfig = fetched
                    return@withLock fetched
                }
            }
            val fallback = webConfig ?: WebConfig(FALLBACK_WEB_KEY, FALLBACK_WEB_VERSION, null)
            webConfig = fallback
            fallback
        }
    }

    private fun fetchWebConfig(): WebConfig {
        val req = Request.Builder()
            .url("$MUSIC_ORIGIN/")
            .header("User-Agent", WEB_USER_AGENT)
            .header("Cookie", "CONSENT=YES+cb.20210328-17-p0.en+FX+100; SOCS=CAISEwgDEgk0ODE3Nzk3MjQaAmVuIAEaBgiA_LyaBg")
            .build()
        val call = http.newCall(req)
        call.timeout().timeout(6_000L, TimeUnit.MILLISECONDS)
        val html = call.execute().use { res ->
            if (!res.isSuccessful) throw IOException("YT Music config HTTP ${res.code}")
            res.body?.string().orEmpty()
        }
        val visitor = findConfigValue(html, "VISITOR_DATA") ?: findConfigValue(html, "EOM_VISITOR_DATA")
        return WebConfig(
            apiKey = findConfigValue(html, "INNERTUBE_API_KEY") ?: FALLBACK_WEB_KEY,
            clientVersion = findConfigValue(html, "INNERTUBE_CLIENT_VERSION") ?: FALLBACK_WEB_VERSION,
            visitorData = visitor?.takeIf(::isValidVisitorData),
        )
    }

    private fun findConfigValue(html: String, key: String): String? {
        val pattern = Regex(""""$key"\s*:\s*"([^"]+)"""")
        return pattern.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
    }

    private fun isValidVisitorData(token: String?): Boolean {
        if (token.isNullOrBlank() || token.length < 15) return false
        return token.all { it.isLetterOrDigit() || it in "+/=-_%~" }
    }

    private fun webContext(clientName: String, clientVersion: String, visitorData: String?): JSONObject =
        JSONObject().apply {
            put("client", JSONObject().apply {
                put("clientName", clientName)
                put("clientVersion", clientVersion)
                put("hl", "en")
                put("gl", "US")
                if (isValidVisitorData(visitorData)) put("visitorData", visitorData)
            })
        }

    private fun postJson(
        url: String,
        body: JSONObject,
        clientName: String,
        clientVersion: String,
        userAgent: String,
        origin: String,
        referer: String,
        visitorData: String?,
        timeoutMs: Long,
    ): JSONObject {
        val req = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE.toMediaType()))
            .header("User-Agent", userAgent)
            .header("Origin", origin)
            .header("Referer", referer)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("X-YouTube-Client-Name", clientNumericId(clientName))
            .header("X-YouTube-Client-Version", clientVersion)
            .apply {
                if (isValidVisitorData(visitorData)) header("X-Goog-Visitor-Id", visitorData!!)
            }
            .build()
        val call = http.newCall(req)
        call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        return call.execute().use { res ->
            if (!res.isSuccessful) throw IOException("InnerTube $clientName HTTP ${res.code}")
            JSONObject(res.body?.string().orEmpty())
        }
    }

    private fun clientNumericId(clientName: String): String = when (clientName) {
        "WEB" -> "1"
        "WEB_REMIX" -> "67"
        "TVHTML5" -> "7"
        "ANDROID_VR" -> "28"
        "ANDROID_TESTSUITE" -> "30"
        else -> "1"
    }

    private fun streamExpiryEpochMs(url: String): Long? =
        url.toHttpUrlOrNull()?.queryParameter("expire")?.toLongOrNull()?.times(1_000L)

    private fun isDrcAudioUrl(url: String): Boolean =
        url.contains("xtags=acont%3Ddrc", ignoreCase = true) || url.contains("acont=drc", ignoreCase = true)

    private fun streamCacheKey(videoId: String, preferM4a: Boolean): String =
        "$videoId|${if (preferM4a) "m4a" else "auto"}"

    private fun ensureNewPipeInitialized() {
        if (newPipeInitialized) return
        synchronized(this) {
            if (newPipeInitialized) return
            NewPipe.init(OkHttpNewPipeDownloader(http))
            newPipeInitialized = true
        }
    }

    private fun searchItunesFallback(query: String): List<NoteSong> = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://itunes.apple.com/search?term=$encoded&entity=song&limit=25")
            .header("User-Agent", "Relay-Android/1.0")
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@use emptyList()
            MusicSearchApi.parseItunesJson(res.body?.string().orEmpty())
        }
    }.getOrDefault(emptyList())

    private class OkHttpNewPipeDownloader(private val client: OkHttpClient) : Downloader() {
        override fun execute(request: NpRequest): NpResponse {
            val headers = request.headers()
            val builder = Request.Builder()
                .url(request.url())
                .method(request.httpMethod(), request.dataToSend()?.toRequestBody())
            headers.forEach { (name, values) ->
                values.forEach { value -> builder.addHeader(name, value) }
            }
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                builder.header("User-Agent", WEB_USER_AGENT)
            }
            if (headers.keys.none { it.equals("Accept-Language", ignoreCase = true) }) {
                builder.header("Accept-Language", "en-US,en;q=0.9")
            }
            val origin = if (request.url().contains("music.youtube.com", ignoreCase = true)) MUSIC_ORIGIN else YOUTUBE_ORIGIN
            if (headers.keys.none { it.equals("Origin", ignoreCase = true) }) builder.header("Origin", origin)
            if (headers.keys.none { it.equals("Referer", ignoreCase = true) }) builder.header("Referer", "$origin/")

            return client.newCall(builder.build()).execute().use { res ->
                NpResponse(
                    res.code,
                    res.message,
                    res.headers.names().associateWith(res.headers::values),
                    res.body?.string().orEmpty(),
                    res.request.url.toString(),
                )
            }
        }
    }
}
