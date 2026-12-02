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
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Chat files in Cloudflare R2, through short-lived links from the media-link function. Paths here are the object's own
 * (conversation/sender/message/file), without the "chat-media/" prefix [StoredFiles] uses.
 */
internal class R2Files(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val apiKey: String,
    private val token: suspend () -> String?,
) {
    sealed interface Opened {
        data class Url(val url: String) : Opened
        data object Legacy : Opened
        data object Gone : Opened
    }

    /** Asks for a link, uploads, and has the server check the file arrived. Safe to repeat. */
    suspend fun upload(path: String, file: File, mime: String, progress: (Float) -> Unit) {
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
            val body = response.body ?: throw IOException("empty")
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
            val text = response.body?.string().orEmpty()
            response.code to (runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: JsonObject(emptyMap()))
        }
    }

    private suspend fun call(request: Request): Response = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) = continuation.resume(response)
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
