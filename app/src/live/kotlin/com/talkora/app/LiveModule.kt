package com.talkora.app

import com.talkora.core.data.BackendConfig
import com.talkora.core.notifications.PushConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** debug and release: the real backend. */
@Module
@InstallIn(SingletonComponent::class)
object LiveModule {
    @Provides
    fun config() = BackendConfig(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY, BuildConfig.MEDIA_URL)

    @Provides
    fun klipy() = com.talkora.core.data.KlipyConfig(BuildConfig.KLIPY_KEY)

    @Provides
    fun updates() = com.talkora.core.data.UpdateConfig(BuildConfig.VERSION_NAME)

    @Provides
    fun push() = PushConfig(
        BuildConfig.FCM_APP_ID, BuildConfig.FCM_API_KEY, BuildConfig.FCM_PROJECT, BuildConfig.FCM_SENDER, BuildConfig.VERSION_NAME,
    )
}
