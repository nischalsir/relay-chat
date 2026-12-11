package com.talkora.core.data.backup

import com.talkora.core.contracts.AppError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

/** A refusal from the server, already in the app's words. */
internal class BackupRefused(val error: AppError) : IOException(error.toString())

/** The database's backup functions and the chat-backup function, which signs links to the file in R2. */
internal class BackupRemote(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val apiKey: String,
    private val token: suspend () -> String?,
) {
    suspend fun setPin(salt: ByteArray, proof: ByteArray, share: ByteArray, wrapped: ByteArray, keep: Boolean) {
        rpc("backup_set_pin", buildJsonObject {
            put("salt", bytea(salt))
            put("proof", bytea(proof))
            put("server_share", bytea(share))
            put("wrapped_key", bytea(wrapped))
            put("keep", keep)
        })
    }

    /** Null when the account has no backup. */
    suspend fun info(): JsonObject? = rpc("backup_info", JsonObject(emptyMap())).let { it as? JsonObject }

    suspend fun unlock(proof: ByteArray): JsonObject =
        rpc("backup_unlock", buildJsonObject { put("proof", bytea(proof)) }) as? JsonObject ?: throw IOException("no answer")

    suspend fun delete() {
        rpc("backup_delete", JsonObject(emptyMap()))
    }

    /** Uploads the sealed backup and has the server check it arrived. */
    suspend fun upload(file: ByteArray) {
        val (code, answer) = function(buildJsonObject {
            put("action", "upload")
            put("size", file.size)
        })
        if (code != 200) throw refusal(code, answer)
        val path = answer.text("path") ?: throw IOException("no path")
        val url = answer.text("url") ?: throw IOException("no link")
        val put = Request.Builder().url(url).header("If-None-Match", "*")
            .put(file.toRequestBody("application/octet-stream".toMediaType())).build()
        call(put).use { if (!it.isSuccessful) throw IOException("upload ${it.code}") }
        val (savedCode, saved) = function(buildJsonObject {
            put("action", "saved")
            put("path", path)
        })
        if (savedCode != 200) throw refusal(savedCode, saved)
    }

    suspend fun download(): ByteArray {
        val (code, answer) = function(buildJsonObject { put("action", "download") })
        if (code != 200) throw refusal(code, answer)
        val url = answer.text("url") ?: throw IOException("no link")
        return call(Request.Builder().url(url).get().build()).use { response ->
            if (!response.isSuccessful) throw IOException("download ${response.code}")
            withContext(Dispatchers.IO) { response.body.bytes() }
        }
    }

    private fun refusal(code: Int, answer: JsonObject) = BackupRefused(
        when {
            code == 404 && answer.text("error") == "not_found" -> AppError.NotFound
            code == 401 -> AppError.NotSignedIn
            answer.text("error") == "too_large" -> AppError.TooLarge(104_857_600)
            else -> AppError.Unknown
        },
    )

    private suspend fun rpc(name: String, body: JsonObject): JsonElement {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/rest/v1/rpc/$name")
            .header("apikey", apiKey)
            .apply { token()?.let { header("Authorization", "Bearer $it") } }
            .post(body.toString().toRequestBody(JSON))
            .build()
        return call(request).use { response ->
            val text = withContext(Dispatchers.IO) { response.body.string() }
            if (!response.isSuccessful) {
                throw BackupRefused(
                    when {
                        "not_found" in text -> AppError.NotFound
                        response.code == 401 -> AppError.NotSignedIn
                        else -> AppError.Unknown
                    },
                )
            }
            if (text.isBlank()) JsonNull else Json.parseToJsonElement(text)
        }
    }

    private suspend fun function(body: JsonObject): Pair<Int, JsonObject> {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/functions/v1/chat-backup")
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

    companion object {
        private val JSON = "application/json".toMediaType()

        /** Postgres reads "\x" and hex as bytea. */
        fun bytea(bytes: ByteArray) = "\\x" + bytes.joinToString("") { "%02x".format(it) }
    }
}

internal fun JsonObject.text(name: String): String? = (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
