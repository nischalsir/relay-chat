package com.talkora.core.data

import com.talkora.core.contracts.PasskeyChallenge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** A refusal carrying a server error code (e.g. `passkey_disabled`), mapped like database codes. */
internal class ServerCodeException(val code: String) : Exception("server: $code")

private val lenient = Json { ignoreUnknownKeys = true }

/**
 * Reads the body of `POST /auth/v1/passkeys/{registration|authentication}/options`:
 * `{"challenge_id": "...", "options": {...}, "expires_at": 1796403690}`.
 *
 * `expires_at` is ignored on purpose: the server sends Unix seconds, which is what broke
 * supabase-kt's own parser. Options may come wrapped in `publicKey`; Credential Manager
 * wants the inner object.
 */
internal fun parsePasskeyOptions(status: Int, body: String): PasskeyChallenge {
    val json = runCatching { lenient.parseToJsonElement(body) as? JsonObject }.getOrNull()
    if (status !in 200..299) {
        val code = json?.get("error_code")?.jsonPrimitive?.contentOrNull
        throw ServerCodeException(
            code ?: when (status) {
                401, 403 -> "not_signed_in"
                429 -> "rate_limited"
                else -> "passkey_http_$status"
            },
        )
    }
    val challengeId = json?.get("challenge_id")?.jsonPrimitive?.contentOrNull
        ?: throw ServerCodeException("passkey_bad_response")
    val options = json["options"] as? JsonObject ?: throw ServerCodeException("passkey_bad_response")
    val inner = options["publicKey"] as? JsonObject ?: options
    return PasskeyChallenge(challengeId = challengeId, optionsJson = inner.toString())
}
