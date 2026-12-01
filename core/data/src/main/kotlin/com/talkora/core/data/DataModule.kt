package com.talkora.core.data

import android.content.Context
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.SettingsRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.jan.supabase.SupabaseClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal object DataModule {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides @Singleton
    fun store(@ApplicationContext context: Context): SecureStore = KeystoreSecureStore(context)

    @Provides @Singleton
    fun sessions(store: SecureStore) = StoredSessionManager(store)

    @Provides @Singleton
    fun client(config: BackendConfig, sessions: StoredSessionManager): SupabaseClient = createClient(config, sessions)

    @Provides @Singleton
    fun account(client: SupabaseClient, store: SecureStore, sessions: StoredSessionManager) =
        Account(client, store, sessions, scope)

    @Provides @Singleton
    fun auth(client: SupabaseClient, account: Account, store: SecureStore, config: BackendConfig): AuthRepository =
        SupabaseAuthRepository(client, account, store, { createThrowawayClient(config) }, scope)

    @Provides @Singleton
    fun profiles(client: SupabaseClient, account: Account, @ApplicationContext context: Context): ProfileRepository =
        SupabaseProfileRepository(client, account, BitmapPhotoEncoder(context))

    @Provides @Singleton
    fun settings(client: SupabaseClient, account: Account): SettingsRepository =
        SupabaseSettingsRepository(client, account)
}
