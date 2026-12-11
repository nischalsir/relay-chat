package com.talkora.ui.stories

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Ported from LastWave's ChunkedRangeDataSource: wraps an upstream Media3 [DataSource] to issue
 * bounded 512 KB HTTP Range chunks for YouTube / googlevideo audio streams.
 *
 * Bounded ranges prevent YouTube server-side throttling and avoid HTTP 403 rejections on
 * token-free InnerTube client profiles (ANDROID_VR, VISIONOS, TVHTML5).
 */
@OptIn(UnstableApi::class)
internal class ChunkedRangeDataSource(
    private val upstream: DataSource,
    private val chunkSize: Long = DEFAULT_CHUNK_SIZE,
    private val refresher: StreamRefresher? = null,
) : DataSource {

    fun interface StreamRefresher {
        fun refresh(failedUri: Uri): Replacement?
    }

    class Replacement(val uri: Uri, val requestHeaders: Map<String, String>)

    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val chunkSize: Long = DEFAULT_CHUNK_SIZE,
        private val refresher: StreamRefresher? = null,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ChunkedRangeDataSource(upstreamFactory.createDataSource(), chunkSize, refresher)
    }

    private var refreshesThisOpen = 0
    private var currentDataSpec: DataSpec? = null
    private var currentPosition: Long = 0L
    private var requestedLength: Long = C.LENGTH_UNSET.toLong()
    private var bytesReadTotal: Long = 0L
    private var currentChunkRemaining: Long = 0L
    private var isCurrentChunkOpen: Boolean = false
    private var chunked: Boolean = false
    private var totalLength: Long = C.LENGTH_UNSET.toLong()

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        if (isCurrentChunkOpen) {
            runCatching { upstream.close() }
            isCurrentChunkOpen = false
            currentChunkRemaining = 0L
        }
        currentDataSpec = dataSpec
        currentPosition = dataSpec.position
        requestedLength = dataSpec.length
        bytesReadTotal = 0L
        totalLength = C.LENGTH_UNSET.toLong()
        refreshesThisOpen = 0

        val isYouTube = dataSpec.uri.host?.let { host ->
            host.contains("googlevideo.com") || host.contains("youtube.com")
        } == true

        chunked = isYouTube && (dataSpec.length == C.LENGTH_UNSET.toLong() || dataSpec.length > chunkSize)
        if (!chunked) {
            return openChunkRefreshingOnRejection(dataSpec)
        }

        openNextChunk()
        return if (requestedLength != C.LENGTH_UNSET.toLong()) {
            requestedLength
        } else if (totalLength != C.LENGTH_UNSET.toLong()) {
            (totalLength - dataSpec.position).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }
    }

    private fun openNextChunk() {
        if (isCurrentChunkOpen) {
            runCatching { upstream.close() }
            isCurrentChunkOpen = false
            currentChunkRemaining = 0L
        }
        val spec = currentDataSpec ?: return
        val chunkLength = if (requestedLength != C.LENGTH_UNSET.toLong()) {
            val remaining = requestedLength - bytesReadTotal
            if (remaining <= 0) return
            minOf(chunkSize, remaining)
        } else if (totalLength != C.LENGTH_UNSET.toLong()) {
            val remaining = totalLength - currentPosition
            if (remaining <= 0) return
            minOf(chunkSize, remaining)
        } else {
            chunkSize
        }

        val chunkSpec = spec.buildUpon()
            .setPosition(currentPosition)
            .setLength(chunkLength)
            .build()

        val opened = openChunkRefreshingOnRejection(chunkSpec)
        currentChunkRemaining = if (opened != C.LENGTH_UNSET.toLong()) opened else chunkLength
        if (totalLength == C.LENGTH_UNSET.toLong()) {
            totalLength = parseContentRangeTotal(upstream.responseHeaders)
        }
    }

    private fun openChunkRefreshingOnRejection(chunkSpec: DataSpec): Long {
        var spec = chunkSpec
        while (true) {
            try {
                return openUpstream(spec)
            } catch (error: HttpDataSource.InvalidResponseCodeException) {
                val refreshable = error.responseCode == 403 || error.responseCode == 410
                val activeRefresher = refresher
                if (!refreshable || activeRefresher == null || refreshesThisOpen >= MAX_REFRESHES_PER_OPEN) throw error
                refreshesThisOpen++
                val replacement = runCatching { activeRefresher.refresh(spec.uri) }.getOrNull() ?: throw error
                spec = spec.buildUpon()
                    .setUri(replacement.uri)
                    .setHttpRequestHeaders(spec.httpRequestHeaders + replacement.requestHeaders)
                    .build()
                currentDataSpec = currentDataSpec?.buildUpon()
                    ?.setUri(replacement.uri)
                    ?.setHttpRequestHeaders(spec.httpRequestHeaders)
                    ?.build()
            }
        }
    }

    private fun openNextChunkOrEnd(): Boolean {
        if (atEnd()) return false
        try {
            openNextChunk()
        } catch (error: HttpDataSource.InvalidResponseCodeException) {
            if (error.responseCode == 416 && requestedLength == C.LENGTH_UNSET.toLong()) return false
            throw error
        }
        return isCurrentChunkOpen && currentChunkRemaining > 0
    }

    private fun atEnd(): Boolean =
        (requestedLength != C.LENGTH_UNSET.toLong() && bytesReadTotal >= requestedLength) ||
            (totalLength != C.LENGTH_UNSET.toLong() && currentPosition >= totalLength)

    private fun openUpstream(dataSpec: DataSpec): Long {
        if (isCurrentChunkOpen) {
            runCatching { upstream.close() }
            isCurrentChunkOpen = false
            currentChunkRemaining = 0L
        }
        isCurrentChunkOpen = true
        return try {
            upstream.open(dataSpec)
        } catch (error: Exception) {
            runCatching { upstream.close() }
            isCurrentChunkOpen = false
            currentChunkRemaining = 0L
            throw error
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        currentDataSpec ?: return C.RESULT_END_OF_INPUT
        if (!chunked) return upstream.read(buffer, offset, length)

        var emptyChunks = 0
        while (true) {
            if (atEnd()) return C.RESULT_END_OF_INPUT
            if (currentChunkRemaining <= 0) {
                if (!openNextChunkOrEnd()) return C.RESULT_END_OF_INPUT
            }
            val bytesToRead = minOf(length.toLong(), currentChunkRemaining).toInt()
            val bytesRead = upstream.read(buffer, offset, bytesToRead)
            if (bytesRead == C.RESULT_END_OF_INPUT) {
                currentChunkRemaining = 0L
                if (++emptyChunks >= 2) {
                    if (requestedLength == C.LENGTH_UNSET.toLong() && totalLength == C.LENGTH_UNSET.toLong()) {
                        return C.RESULT_END_OF_INPUT
                    }
                    throw IOException("Stream ended at byte $currentPosition before its declared length")
                }
                continue
            }
            currentPosition += bytesRead
            bytesReadTotal += bytesRead
            currentChunkRemaining -= bytesRead
            return bytesRead
        }
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        if (isCurrentChunkOpen) {
            runCatching { upstream.close() }
            isCurrentChunkOpen = false
            currentChunkRemaining = 0L
        }
        currentDataSpec = null
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE = 512 * 1024L
        private const val MAX_REFRESHES_PER_OPEN = 2
        private val CONTENT_RANGE_TOTAL = Regex("""/\s*(\d+)\s*$""")

        internal fun parseContentRangeTotal(headers: Map<String, List<String>>): Long {
            val value = headers.entries
                .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
                ?.value?.firstOrNull()
                ?: return C.LENGTH_UNSET.toLong()
            return CONTENT_RANGE_TOTAL.find(value)?.groupValues?.get(1)?.toLongOrNull()
                ?: C.LENGTH_UNSET.toLong()
        }
    }
}
