package com.talkora.core.data

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.annotations.SupabaseInternal
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemoryCodeVerifierCache
import io.github.jan.supabase.auth.MemorySessionManager
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage
import io.ktor.client.engine.okhttp.OkHttp
import kotlin.time.Duration.Companion.seconds

/** [key] is the publishable key. */
data class BackendConfig(val url: String, val key: String)

internal fun createClient(config: BackendConfig, sessions: SessionManager): SupabaseClient {
    require(config.url.isNotBlank() && config.key.isNotBlank()) {
        "Set talkora.supabaseUrl and talkora.supabaseKey in local.properties"
    }
    require(!config.key.startsWith("sb_secret_")) { "Never ship a secret key" }
    return createSupabaseClient(config.url, config.key) {
        httpEngine = OkHttp.create()
        install(Auth) {
            sessionManager = sessions
            codeVerifierCache = MemoryCodeVerifierCache()
        }
        install(Postgrest)
        install(Storage)
        install(Functions)
        install(Realtime) { keepTrying() }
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
        httpEngine = OkHttp.create()
        install(Auth) {
            sessionManager = MemorySessionManager()
            codeVerifierCache = MemoryCodeVerifierCache()
            autoLoadFromStorage = false
            alwaysAutoRefresh = false
            enableLifecycleCallbacks = false
            autoSetupPlatform = false
        }
    }
