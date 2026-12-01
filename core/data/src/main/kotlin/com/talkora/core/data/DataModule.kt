package com.talkora.core.data

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.room.Room
import com.talkora.core.contracts.ActiveConversation
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.PresenceRepository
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
import kotlinx.coroutines.flow.map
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
    fun auth(
        client: SupabaseClient, account: Account, store: SecureStore, config: BackendConfig, engine: SyncEngine,
    ): AuthRepository =
        SupabaseAuthRepository(client, account, store, { createThrowawayClient(config) }, engine::wipe, scope)

    @Provides @Singleton
    fun database(@ApplicationContext context: Context): LocalDatabase =
        Room.databaseBuilder(context, LocalDatabase::class.java, "chats.db").build()

    @Provides
    fun chats(database: LocalDatabase): ChatDao = database.chats()

    @Provides @Singleton
    fun remote(client: SupabaseClient) = ChatRemote(client)

    @Provides @Singleton
    fun engine(client: SupabaseClient, remote: ChatRemote, database: LocalDatabase, account: Account): SyncEngine {
        val foreground = ProcessLifecycleOwner.get().lifecycle.currentStateFlow
            .map { it.isAtLeast(Lifecycle.State.STARTED) }
        return SyncEngine(client, remote, database, account, foreground, scope)
    }

    @Provides @Singleton
    fun conversations(remote: ChatRemote, dao: ChatDao, engine: SyncEngine, account: Account): ConversationRepository =
        SupabaseConversationRepository(remote, dao, engine, account)

    @Provides @Singleton
    fun messages(remote: ChatRemote, dao: ChatDao, engine: SyncEngine, account: Account): MessageRepository =
        SupabaseMessageRepository(remote, dao, engine, account)

    @Provides @Singleton
    fun presence(client: SupabaseClient, remote: ChatRemote, account: Account): PresenceRepository =
        SupabasePresenceRepository(client, remote, account, scope)

    @Provides @Singleton
    fun active(): ActiveConversation = CurrentConversation()

    @Provides @Singleton
    fun profiles(client: SupabaseClient, account: Account, @ApplicationContext context: Context): ProfileRepository =
        SupabaseProfileRepository(client, account, BitmapPhotoEncoder(context))

    @Provides @Singleton
    fun settings(client: SupabaseClient, account: Account): SettingsRepository =
        SupabaseSettingsRepository(client, account)
}
