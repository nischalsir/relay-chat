package com.talkora.app

import android.app.Application
import com.talkora.core.contracts.AppStartup
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import javax.inject.Inject

@HiltAndroidApp
class TalkoraApplication : Application() {
    @Inject lateinit var startups: Set<@JvmSuppressWildcards AppStartup>

    override fun onCreate() {
        super.onCreate()
        startups.forEach { it.start() }
    }
}

@Module
@InstallIn(SingletonComponent::class)
interface StartupModule {
    @Multibinds
    fun startups(): Set<@JvmSuppressWildcards AppStartup>
}
