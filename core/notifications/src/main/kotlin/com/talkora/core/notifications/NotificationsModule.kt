package com.talkora.core.notifications

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.talkora.core.contracts.AppLockState
import com.talkora.core.contracts.AppStartup
import com.talkora.core.contracts.AppWindow
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.PrivacyLocks
import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.SoundRepository
import com.talkora.core.data.AfterGlobalSignOutFailed
import com.talkora.core.data.BeforeSignOut
import com.talkora.core.data.OpenChat
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import io.github.jan.supabase.SupabaseClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Provider
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal object NotificationsModule {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lifecycle get() = ProcessLifecycleOwner.get().lifecycle

    @Provides @Singleton
    fun notifications(@ApplicationContext context: Context, sounds: SoundRepository) = MessageNotifications(context, sounds)

    @Provides @Singleton
    fun registrar(
        @ApplicationContext context: Context, config: PushConfig, client: SupabaseClient, auth: Provider<AuthRepository>,
        notifications: MessageNotifications,
    ) = PushRegistrar(
        context, config, client,
        // Signing out needs this class, so the two must not need each other at once.
        kotlinx.coroutines.flow.flow { auth.get().session.map { (it as? SessionState.Ready)?.userId }.collect { emit(it) } },
        lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }, notifications, scope,
    )

    @Provides @IntoSet
    fun beforeSignOut(registrar: PushRegistrar) = BeforeSignOut { registrar.forget() }

    @Provides @IntoSet
    fun afterGlobalSignOutFailed(registrar: PushRegistrar) = AfterGlobalSignOutFailed { registrar.reRegister() }

    @Provides @IntoSet
    fun startup(
        registrar: PushRegistrar, openChat: OpenChat, notifications: MessageNotifications,
        sounds: SoundRepository, locks: PrivacyLocks,
    ) = AppStartup {
        registrar.start()
        scope.launch { sounds.message.collect { notifications.channel() } }
        // A chat on screen needs no notification, unless it is hidden behind a lock.
        scope.launch {
            combine(openChat.id, AppWindow.focused, AppLockState.locked, AppLockState.chatsOpen, locks.chats) {
                id, focused, locked, chatsOpen, lockedChats ->
                id?.takeIf { focused && !locked && (it.value !in lockedChats || chatsOpen) }
            }.collect { it?.let { id -> notifications.clear(id.value) } }
        }
    }
}
