package com.talkora.core.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import kotlin.coroutines.resumeWithException

/**
 * Chat files in Cloudflare R2. Through the relay-media Worker when there is one ([worker]): one request each way, the
 * Worker asking the database. Otherwise, or when the Worker can't be reached, through short-lived links from the
 * media-link function. Paths here are the object's own (conversation/sender/message/file), without the "chat-media/"
 * prefix [StoredFiles] uses.
 */
internal class R2Files(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val apiKey: String,
    private val token: suspend () -> String?,
    /** The relay-media Worker's address; blank for none. */
    private val worker: String = "",
) {
    sealed interface Opened {
        data class Url(val url: String) : Opened
        data object Legacy : Opened
        data object Gone : Opened
    }

    /** What became of a download. */
    enum class Fetched { DONE, LEGACY, GONE }

    /** Uploads, and has the server check the file arrived. Safe to repeat. */
    suspend fun upload(path: String, file: File, mime: String, progress: (Float) -> Unit) {
        if (worker.isNotBlank() && uploadThroughWorker(path, file, mime, progress)) {
            progress(1f)
            return
        }
        uploadWithLink(path, file, mime, progress)
    }

    /** Fetches a chat file into [target]. */
    suspend fun download(path: String, target: File, progress: (Float) -> Unit = {}): Fetched {
        if (worker.isNotBlank()) downloadThroughWorker(path, target, progress)?.let { return it }
        return when (val opened = open(path)) {
            is Opened.Url -> {
                fetch(opened.url, target, progress)
                Fetched.DONE
            }
            Opened.Legacy -> Fetched.LEGACY
            Opened.Gone -> Fetched.GONE
        }
    }

    /** True once the Worker has it; false if the Worker can't be used just now (the other way is tried). */
    private suspend fun uploadThroughWorker(path: String, file: File, mime: String, progress: (Float) -> Unit): Boolean {
        val request = Request.Builder().url("${worker.trimEnd('/')}/media/$path")
            .apply { token()?.let { header("Authorization", "Bearer $it") } }
            .put(ProgressBody(file, mime.toMediaType(), progress)).build()
        val response = try {
            call(request)
        } catch (e: IOException) {
            return false
        }
        return response.use {
            when {
                it.isSuccessful -> true
                // The database's no: the other way would only hear the same.
                it.code in 400..499 -> throw IOException("upload refused: ${it.code} ${withContext(Dispatchers.IO) { it.body.string() }.take(80)}")
                else -> false
            }
        }
    }

    /** Null if the Worker can't be used just now (the other way is tried). */
    private suspend fun downloadThroughWorker(path: String, target: File, progress: (Float) -> Unit): Fetched? {
        val request = Request.Builder().url("${worker.trimEnd('/')}/media/$path")
            .apply { token()?.let { header("Authorization", "Bearer $it") } }
            .get().build()
        val response = try {
            call(request)
        } catch (e: IOException) {
            return null
        }
        return response.use {
            when (it.code) {
                200 -> {
                    save(it, target, progress)
                    Fetched.DONE
                }
                409 -> Fetched.LEGACY
                410 -> Fetched.GONE
                in 400..499 -> throw IOException("download refused: ${it.code}")
                else -> null
            }
        }
    }

    /** Asks the media-link function for a link, uploads, and has it check the file arrived. Safe to repeat. */
    private suspend fun uploadWithLink(path: String, file: File, mime: String, progress: (Float) -> Unit) {
        val (code, answer) = ask(buildJsonObject {
            put("action", "upload")
            put("path", path)
            put("size", file.length())
            put("mime", mime)
        })
        when {
            code == 200 -> {
                val url = answer["url"]?.jsonPrimitive?.contentOrNull ?: throw IOException("no link")
                // The link is signed for this exact size and for never replacing a finished file.
                val put = Request.Builder().url(url).header("If-None-Match", "*")
                    .put(ProgressBody(file, mime.toMediaType(), progress)).build()
                call(put).use {
                    // 412: an earlier attempt already got the file there.
                    if (!it.isSuccessful && it.code != 412) throw IOException("upload ${it.code}")
                }
            }
            // A file that is already finished: an earlier attempt got it there.
            code == 400 && answer.error == "invalid_media" -> Unit
            else -> throw IOException("upload refused: ${answer.error ?: code}")
        }
        val (doneCode, doneAnswer) = ask(buildJsonObject {
            put("action", "done")
            put("path", path)
        })
        if (doneCode != 200) throw IOException("upload not accepted: ${doneAnswer.error ?: doneCode}")
        progress(1f)
    }

    /** Where to download a file from, or that it is gone. */
    suspend fun open(path: String): Opened {
        val (code, answer) = ask(buildJsonObject {
            put("action", "download")
            put("path", path)
        })
        return when {
            code == 410 -> Opened.Gone
            code != 200 -> throw IOException("download refused: ${answer.error ?: code}")
            answer["legacy"]?.jsonPrimitive?.booleanOrNull == true -> Opened.Legacy
            else -> Opened.Url(answer["url"]?.jsonPrimitive?.contentOrNull ?: throw IOException("no link"))
        }
    }

    /** Streams a signed link into [target]. */
    suspend fun fetch(url: String, target: File, progress: (Float) -> Unit = {}) {
        call(Request.Builder().url(url).get().build()).use { response ->
            if (!response.isSuccessful) throw IOException("download ${response.code}")
            save(response, target, progress)
        }
    }

    private suspend fun save(response: Response, target: File, progress: (Float) -> Unit) {
        run {
            val body = response.body
            val total = body.contentLength()
            withContext(Dispatchers.IO) {
                body.byteStream().use { input ->
                    target.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                            done += count
                            if (total > 0) progress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
        }
    }

    /**
     * Tells the server this phone has the file for good. A failure is only logged: the file stays on the server a
     * little longer (at most 30 days), and nothing on the phone depends on it.
     */
    suspend fun received(path: String, device: Int?) {
        val body = buildJsonObject {
            put("path", path)
            if (device != null) put("device_id", device)
        }
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/rest/v1/rpc/media_received")
            .header("apikey", apiKey)
            .apply { token()?.let { header("Authorization", "Bearer $it") } }
            .post(body.toString().toRequestBody(JSON))
            .build()
        try {
            call(request).use { if (!it.isSuccessful) android.util.Log.w("R2Files", "receipt ${it.code}") }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("R2Files", "receipt failed", e)
        }
    }

    private suspend fun ask(body: JsonObject): Pair<Int, JsonObject> {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/functions/v1/media-link")
            .header("apikey", apiKey)
            .apply { token()?.let { header("Authorization", "Bearer $it") } }
            .post(body.toString().toRequestBody(JSON))
            .build()
        return call(request).use { response ->
            val text = withContext(Dispatchers.IO) { response.body.string() }
            response.code to (runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: JsonObject(emptyMap()))
        }
    }

    private suspend fun call(request: Request): Response = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) {
                    continuation.resume(response) { _, res, _ -> res.close() }
                } else {
                    response.close()
                }
            }
        })
    }

    private val JsonObject.error: String? get() = this["error"]?.jsonPrimitive?.contentOrNull

    /** A file body that says how much of it has been sent. */
    private class ProgressBody(private val file: File, private val type: MediaType, private val progress: (Float) -> Unit) : RequestBody() {
        override fun contentType() = type
        override fun contentLength() = file.length()
        override fun writeTo(sink: BufferedSink) {
            val total = file.length().coerceAtLeast(1)
            var sent = 0L
            file.source().use { source ->
                while (true) {
                    val count = source.read(sink.buffer, 64 * 1024)
                    if (count < 0) break
                    sink.flush()
                    sent += count
                    progress((sent.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}

/** The server no longer has a chat file, and this phone never got it. */
internal class MediaGone : IOException("gone")
