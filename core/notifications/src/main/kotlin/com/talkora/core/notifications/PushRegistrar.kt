package com.talkora.core.notifications

import android.content.Context
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.UserId
import com.talkora.core.data.attempt
import com.talkora.core.data.awaitSession
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The Firebase project that delivers pushes. These values identify the app; they are not secrets. */
data class PushConfig(val appId: String, val apiKey: String, val project: String, val sender: String, val appVersion: String) {
    val complete get() = listOf(appId, apiKey, project, sender).all { it.isNotBlank() }
}

/** Tells the server which device to reach, for as long as someone is signed in. */
internal class PushRegistrar(
    private val context: Context,
    private val config: PushConfig,
    private val client: SupabaseClient,
    private val me: Flow<UserId?>,
    private val visible: Flow<Boolean>,
    private val notifications: MessageNotifications,
    private val scope: CoroutineScope,
) {
    private val store = context.getSharedPreferences("push", Context.MODE_PRIVATE)
    private val installation = MutableStateFlow(store.getString(ID, null))
    private val reregister = MutableStateFlow(0)

    /** Must run before any push is handled, so at the start of the process. */
    fun start() {
        if (!config.complete) return
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder().setApplicationId(config.appId).setApiKey(config.apiKey)
                    .setProjectId(config.project).setGcmSenderId(config.sender).build(),
            )
        }
        scope.launch {
            me.distinctUntilChanged().collectLatest { user ->
                if (user == null) return@collectLatest
                client.awaitSession()
                FirebaseMessaging.getInstance().register()
                // Allowing or refusing notifications in Settings is noticed on coming back.
                combine(installation, visible, reregister) { id, _, tick ->
                    Triple(id, NotificationManagerCompat.from(context).areNotificationsEnabled(), tick)
                }
                    .distinctUntilChanged()
                    .collectLatest { (id, enabled, _) -> if (id != null) send(id, enabled) }
            }
        }
    }

    fun registered(id: String) {
        store.edit().putString(ID, id).apply()
        installation.value = id
    }

    private suspend fun send(id: String, enabled: Boolean) {
        var wait = 2_000L
        while (true) {
            client.awaitSession()
            val result = attempt {
                client.postgrest.rpc("register_device", buildJsonObject {
                    put("fid", id)
                    put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
                    put("app_version", config.appVersion)
                    put("notifications_enabled", enabled)
                })
            }
            if (result is AppResult.Success) return
            delay(wait)
            wait = (wait * 2).coerceAtMost(300_000)
        }
    }

    /** Before signing out, while the server still knows who this is. */
    suspend fun forget() {
        notifications.clearAll()
        val id = installation.value ?: return
        withTimeoutOrNull(3_000) {
            attempt { client.postgrest.rpc("unregister_device", buildJsonObject { put("fid", id) }) }
        }
    }

    /** Re-registers this device if a global sign-out failed after [forget] already unregistered it. */
    fun reRegister() {
        reregister.value++
    }

    private companion object {
        const val ID = "installation"
    }
}
