package com.talkora.core.data

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.annotations.SupabaseInternal
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemoryCodeVerifierCache
import io.github.jan.supabase.auth.MemorySessionManager
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.storage.Storage
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** [key] is the publishable key. [mediaUrl] is the relay-media Worker (cloudflare/relay-media); blank for none. */
data class BackendConfig(val url: String, val key: String, val mediaUrl: String = "")

private val freshTokens = java.util.Collections.synchronizedMap(java.util.WeakHashMap<SupabaseClient, FreshSignIn>())

@OptIn(SupabaseInternal::class)
internal fun createClient(config: BackendConfig, sessions: SessionManager): SupabaseClient {
    require(config.url.isNotBlank() && config.key.isNotBlank()) {
        "Set talkora.supabaseUrl and talkora.supabaseKey in local.properties"
    }
    require(!config.key.startsWith("sb_secret_")) { "Never ship a secret key" }
    val freshSignIn = FreshSignIn()
    val client = createSupabaseClient(config.url, config.key) {
        httpEngine = OkHttp.create { config { followProxy() } }
        httpConfig { install(freshSignIn.plugin) }
        install(Auth) {
            sessionManager = sessions
            codeVerifierCache = MemoryCodeVerifierCache()
        }
        install(Postgrest)
        install(Storage)
        install(Functions)
        install(Realtime) { keepTrying() }
    }
    freshSignIn.client = client
    freshTokens[client] = freshSignIn
    return client
}

internal suspend fun SupabaseClient.freshAccessToken(): String? {
    awaitSession()
    return freshTokens[this]?.freshAccessToken() ?: auth.currentAccessTokenOrNull()
}

/**
 * Waits while a stored sign-in is being renewed; until then the server would take this for a stranger.
 * Gives up after a while, so that being offline shows as being offline.
 */
suspend fun SupabaseClient.awaitSession(timeoutMs: Long = 12_000) {
    withTimeoutOrNull(timeoutMs) { auth.sessionStatus.first { it !is SessionStatus.Initializing } }
}

/** Joins, and joins again after a refusal or a lost connection, for as long as this runs. */
internal suspend fun RealtimeChannel.stayJoined(client: SupabaseClient): Nothing {
    var wait = 3_000L
    while (true) {
        client.awaitSession()
        if (status.value == RealtimeChannel.Status.UNSUBSCRIBED) attempt { subscribe() }
        delay(wait)
        wait = if (status.value == RealtimeChannel.Status.SUBSCRIBED) 10_000 else (wait * 2).coerceAtMost(60_000)
    }
}

/** By default the library stops reconnecting after a few failures. */
internal fun Realtime.Config.keepTrying() {
    maxAttempts = Int.MAX_VALUE
    reconnectDelay = 3.seconds
}

/** A separate client whose session is never stored. Used where signing in is only a step. */
@OptIn(SupabaseInternal::class)
internal fun createThrowawayClient(config: BackendConfig): SupabaseClient =
    createSupabaseClient(config.url, config.key) {
        httpEngine = OkHttp.create { config { followProxy() } }
        install(Auth) {
            sessionManager = MemorySessionManager()
            codeVerifierCache = MemoryCodeVerifierCache()
            autoLoadFromStorage = false
            alwaysAutoRefresh = false
            enableLifecycleCallbacks = false
            autoSetupPlatform = false
        }
        install(Postgrest)
    }

/** Chat files in Cloudflare R2, reached through the media-link function as the signed-in user. */
internal fun r2Files(client: SupabaseClient, config: BackendConfig) = R2Files(
    http = okhttp3.OkHttpClient.Builder()
        .followProxy()
        .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .build(),
    baseUrl = config.url,
    apiKey = config.key,
    token = { client.freshAccessToken() },
    worker = config.mediaUrl,
)

/** Chat backups: the database's backup functions and the chat-backup function. Backups can be large, so waits are longer. */
internal fun backupRemote(client: SupabaseClient, config: BackendConfig) = com.talkora.core.data.backup.BackupRemote(
    http = okhttp3.OkHttpClient.Builder()
        .followProxy()
        .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
        .build(),
    baseUrl = config.url,
    apiKey = config.key,
    token = { client.freshAccessToken() },
)
