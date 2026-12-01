package com.talkora.app

import com.talkora.core.data.BackendConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** debug and release: the real backend. */
@Module
@InstallIn(SingletonComponent::class)
object LiveModule {
    @Provides
    fun config() = BackendConfig(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY)
}
