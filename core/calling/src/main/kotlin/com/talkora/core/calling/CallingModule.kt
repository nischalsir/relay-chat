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
        avatars: Avatars, sounds: SoundRepository,
    ) = CallController(
        server = CallServer(client),
        hints = hints.calls,
        me = auth.session.map { (it as? SessionState.Ready)?.userId },
        newSession = { servers, video -> rtc.session(servers, video) },
        audio = AndroidCallAudio(context, sounds),
        platform = AndroidCallPlatform(context, avatars, scope),
        scope = scope,
    )

    @Provides
    fun waker(controller: CallController) = CallWaker { controller.nudge() }

    @Provides
    fun manager(controller: CallController): CallManager = controller

    @Provides @Singleton
    fun surfaces(rtc: Rtc, controller: CallController): CallVideoSurfaces = CallSurfaces(rtc, controller, scope)

    /** Calls ring from the start of the process. */
    @Provides @IntoSet
    fun startup(controller: CallController) = AppStartup {
        controller.nudge()
        scope.launch {
            controller.current.collect { call ->
                com.talkora.core.contracts.AppWindow.inCall.value = call != null && call.phase != com.talkora.core.contracts.CallPhase.ENDED
            }
        }
    }
}
