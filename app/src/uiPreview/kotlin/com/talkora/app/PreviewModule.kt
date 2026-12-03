package com.talkora.app

import com.talkora.core.contracts.*
import com.talkora.core.testing.*
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

/** uiPreview build type only: sample data in place of the backend. */
@Module
@InstallIn(SingletonComponent::class)
object PreviewModule {
    @Provides @Singleton
    fun backend() = InMemoryBackend(CoroutineScope(SupervisorJob() + Dispatchers.Default))

    @Provides
    fun features() = Features(media = true, voice = true, calls = true)

    @Provides @Singleton
    fun auth(b: InMemoryBackend): AuthRepository = InMemoryAuthRepository(b)

    @Provides @Singleton
    fun profiles(b: InMemoryBackend): ProfileRepository = InMemoryProfileRepository(b)

    @Provides @Singleton
    fun drafts(): com.talkora.core.contracts.Drafts = com.talkora.core.testing.InMemoryDrafts()

    @Provides @Singleton
    fun friends(b: InMemoryBackend): com.talkora.core.contracts.FriendRepository = com.talkora.core.testing.InMemoryFriends(b)

    @Provides @Singleton
    fun settings(b: InMemoryBackend): SettingsRepository = InMemorySettingsRepository(b)

    @Provides @Singleton
    fun conversations(b: InMemoryBackend): ConversationRepository = InMemoryConversationRepository(b)

    @Provides @Singleton
    fun messages(b: InMemoryBackend): MessageRepository = InMemoryMessageRepository(b)

    @Provides @Singleton
    fun presence(b: InMemoryBackend): PresenceRepository = InMemoryPresenceRepository(b)

    @Provides @Singleton
    fun active(): ActiveConversation = InMemoryActiveConversation()

    @Provides @Singleton
    fun appearance(): AppearanceRepository = InMemoryAppearance()

    @Provides @Singleton
    fun stickers(): StickerRepository = InMemoryStickers()

    @Provides @Singleton
    fun sounds(): SoundRepository = InMemorySounds()

    /** The preview never offers an update. */
    @Provides @Singleton
    fun updates(): AppUpdates = object : AppUpdates {
        override val available = kotlinx.coroutines.flow.MutableStateFlow<AppUpdate?>(null)
        override suspend fun check() {}
        override fun later() {}
    }

    @Provides @Singleton
    fun locks(): PrivacyLocks = InMemoryLocks()

    @Provides @Singleton
    fun previews(): LinkPreviews = object : LinkPreviews { override suspend fun fetch(url: String): LinkPreview? = null }

    @Provides @Singleton
    fun places(): DeviceLocation = object : DeviceLocation { override suspend fun current(): AppResult<Place> = AppResult.Success(Place(27.7172, 85.324, 20, "Kathmandu")) }

    @Provides @Singleton
    fun gifs(): GifSearch = InMemoryGifs()

    @Provides @Singleton
    fun media(): MediaRepository = InMemoryMediaRepository()

    @Provides @Singleton
    fun recorder(b: InMemoryBackend): VoiceRecorder = InMemoryVoiceRecorder(b)

    @Provides @Singleton
    fun player(b: InMemoryBackend): VoicePlayer = InMemoryVoicePlayer(b)

    @Provides @Singleton
    fun calls(b: InMemoryBackend): CallManager = InMemoryCallManager(b)

    @Provides @Singleton
    fun video(): CallVideoSurfaces = InMemoryCallVideoSurfaces()
}
