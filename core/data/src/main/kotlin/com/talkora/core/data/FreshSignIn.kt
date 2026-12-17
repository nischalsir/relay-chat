package com.talkora.core.data

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Base64

/**
 * Renews an expired sign-in before a request leaves, instead of letting it come back refused.
 *
 * After Relay has been in the background for longer than a sign-in lasts, the stored session still
 * reads as signed in, so the first calls on opening the app went out with the old token and were
 * refused for a few seconds until the background renewal caught up. This checks the token each
 * request carries; when it has run out (or is about to), it waits for one shared renewal and sends
 * the new token instead. Requests to the sign-in service itself are left alone, since the renewal
 * goes through it.
 */
internal class FreshSignIn {
    @Volatile var client: SupabaseClient? = null
    private val renewing = Mutex()

    val plugin: ClientPlugin<Unit> = createClientPlugin("FreshSignIn") {
        onRequest { request, _ ->
            if (isSignInService(request.url.encodedPathSegments)) return@onRequest
            val header = request.headers[HttpHeaders.Authorization] ?: return@onRequest
            if (!header.startsWith("Bearer ", ignoreCase = true)) return@onRequest
            val sent = header.substring(7).trim()
            val fresh = freshToken(sent) ?: return@onRequest
            request.headers[HttpHeaders.Authorization] = "Bearer $fresh"
        }
    }

    /** A token to send in place of [sent], or null to send it as it is. */
    private suspend fun freshToken(sent: String): String? {
        if (!runningOut(sent)) return null
        val supabase = client ?: return null
        val now = supabase.auth.currentSessionOrNull()?.accessToken ?: return null
        if (now != sent && !runningOut(now)) return now
        return renewing.withLock {
            val current = supabase.auth.currentSessionOrNull()?.accessToken ?: return@withLock null
            if (!runningOut(current)) return@withLock current.takeIf { it != sent }
            try {
                supabase.auth.refreshCurrentSession()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            supabase.auth.currentSessionOrNull()?.accessToken?.takeIf { it != sent && !runningOut(it) }
        }
    }

    /** Returns a non-expired access token for standalone OkHttp callers (R2 media, backups). */
    suspend fun freshAccessToken(): String? {
        val supabase = client ?: return null
        val current = supabase.auth.currentAccessTokenOrNull() ?: return null
        if (!runningOut(current)) return current
        return freshToken(current) ?: supabase.auth.currentAccessTokenOrNull()
    }

    companion object {
        /** Renew this long before the token actually runs out, to allow for clock drift and travel time. */
        private const val MARGIN_SECONDS = 30L

        /** True for paths of the sign-in service (/auth/v1/...), which the renewal itself goes through. */
        internal fun isSignInService(segments: List<String>): Boolean {
            val parts = segments.filter { it.isNotEmpty() }
            return parts.windowed(2).any { (a, b) -> a == "auth" && b == "v1" }
        }

        /** True when [token] is a sign-in token whose expiry is past or close. Keys and unreadable tokens are left alone. */
        internal fun runningOut(token: String, nowSeconds: Long = System.currentTimeMillis() / 1000): Boolean {
            val exp = expiry(token) ?: return false
            return exp - MARGIN_SECONDS <= nowSeconds
        }

        private fun expiry(token: String): Long? = runCatching {
            val parts = token.split('.')
            if (parts.size != 3) return null
            val claims = String(Base64.getUrlDecoder().decode(parts[1].trimEnd('=')), Charsets.UTF_8)
            if (!SUB.containsMatchIn(claims)) return null
            EXP.find(claims)?.groupValues?.get(1)?.toLong()
        }.getOrNull()

        private val EXP = Regex(""""exp"\s*:\s*(\d+)""")
        private val SUB = Regex(""""sub"\s*:""")
    }
}
