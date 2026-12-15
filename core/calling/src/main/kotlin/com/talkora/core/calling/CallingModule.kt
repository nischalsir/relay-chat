package com.talkora.core.calling

import kotlinx.coroutines.launch
import android.content.Context
import com.talkora.core.contracts.AppStartup
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.CallManager
import com.talkora.core.contracts.CallVideoSurfaces
import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.SoundRepository
import com.talkora.core.data.Avatars
import com.talkora.core.data.CallHints
import com.talkora.core.data.CallWaker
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
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal object CallingModule {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides @Singleton
    fun rtc(@ApplicationContext context: Context) = Rtc(context)

    @Provides @Singleton
    fun controller(
        @ApplicationContext context: Context, client: SupabaseClient, hints: CallHints, auth: AuthRepository, rtc: Rtc,
        avatars: Avatars, sounds: SoundRepository, keys: com.talkora.core.data.CallKeys,
        dataSaver: com.talkora.core.contracts.DataSaver,
    ) = CallController(
        server = CallServer(client),
        hints = hints.calls,
        me = auth.session.map { (it as? SessionState.Ready)?.userId },
        newSession = { servers, video -> rtc.session(servers, video) },
        audio = AndroidCallAudio(context, sounds),
        platform = AndroidCallPlatform(context, avatars, scope),
        scope = scope,
        sealing = keySealing(keys),
        savingData = dataSaver::savingNow,
        noisePrefs = NoisePrefs.Device(context),
    )

    @Provides @Singleton
    fun groupController(
        @ApplicationContext context: Context, client: SupabaseClient, hints: CallHints, auth: AuthRepository, rtc: Rtc,
        sounds: SoundRepository, dataSaver: com.talkora.core.contracts.DataSaver, controller: CallController,
    ): GroupCallController {
        val calls = CallServer(client)
        return GroupCallController(
            server = GroupCallServer(client),
            iceServers = calls::iceServers,
            hints = hints.calls,
            me = auth.session.map { (it as? SessionState.Ready)?.userId },
            // Each person in the call is one more connection, all sending the call's one camera.
            newSession = { servers, camera -> rtc.groupSession(servers, camera) },
            newCamera = rtc::sharedCamera,
            audio = AndroidCallAudio(context, sounds),
            platform = AndroidGroupCallPlatform(context),
            scope = scope,
            inDirectCall = { controller.current.value.let { it != null && it.phase != com.talkora.core.contracts.CallPhase.ENDED } },
            savingData = dataSaver::savingNow,
            noisePrefs = NoisePrefs.Device(context),
        )
    }

    @Provides
    fun groupManager(controller: GroupCallController): com.talkora.core.contracts.GroupCallManager = controller

    @Provides
    fun waker(controller: CallController) = CallWaker { controller.nudge() }

    @Provides
    fun manager(controller: CallController): CallManager = controller

    @Provides @Singleton
    fun surfaces(rtc: Rtc, controller: CallController): CallVideoSurfaces = CallSurfaces(rtc, controller, scope)

    @Provides @Singleton
    fun groupSurfaces(rtc: Rtc, controller: GroupCallController): com.talkora.core.contracts.GroupCallVideo =
        GroupCallSurfaces(rtc, controller, scope)

    /** Calls ring from the start of the process. */
    @Provides @IntoSet
    fun startup(controller: CallController, group: GroupCallController) = AppStartup {
        controller.nudge()
        group.look()
        scope.launch {
            combine(controller.current, com.talkora.core.contracts.AppWindow.inGroupCall) { call, inGroup ->
                inGroup || (call != null && call.phase != com.talkora.core.contracts.CallPhase.ENDED)
            }.collect { com.talkora.core.contracts.AppWindow.inCall.value = it }
        }
    }
}

/** Fresh call keys, locked for the other person's phones with [CallKeys]. */
internal fun keySealing(keys: com.talkora.core.data.CallKeys) = object : CallSealing {
    override suspend fun start(peer: String): Pair<ByteArray, String>? {
        val key = SealedSignals.newKey()
        return keys.wrap(peer, key)?.let { key to it }
    }
    override suspend fun open(peer: String, wrap: String) = keys.open(peer, wrap)
    override suspend fun expected(peer: String) = keys.expected(peer)
}
