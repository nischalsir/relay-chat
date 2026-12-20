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
    fun accountSwitcher(b: InMemoryBackend): AccountSwitcher = InMemoryAccountSwitcher(b)

    @Provides @Singleton
    fun profiles(b: InMemoryBackend): ProfileRepository = InMemoryProfileRepository(b)

    @Provides @Singleton
    fun extras(b: InMemoryBackend): ExtrasRepository = InMemoryExtrasRepository(b)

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

    @Provides @Singleton
    fun dataSaver(): DataSaver = InMemoryDataSaver()

    @Provides @Singleton
    fun gallerySaver(): com.talkora.core.contracts.GallerySaver = com.talkora.core.testing.InMemoryGallerySaver()

    /** The preview never offers an update. */
    @Provides @Singleton
    fun updates(): AppUpdates = object : AppUpdates {
        override val available = kotlinx.coroutines.flow.MutableStateFlow<AppUpdate?>(null)
        override suspend fun check(force: Boolean) = true
        override fun later() {}
    }

    @Provides @Singleton
    fun contentPacks(): com.talkora.core.contracts.ContentPacks = object : com.talkora.core.contracts.ContentPacks {
        override val catalog = kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.talkora.core.contracts.ContentPack>())
        override val installed = kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.talkora.core.contracts.InstalledPack>())
        override val downloading = kotlinx.coroutines.flow.MutableStateFlow(emptyMap<String, Float>())
        override val eventIcon = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        override suspend fun refresh(force: Boolean) = com.talkora.core.contracts.AppResult.Success(Unit)
        override suspend fun download(id: String) = com.talkora.core.contracts.AppResult.Success(Unit)
        override suspend fun remove(id: String) {}
    }

    @Provides @Singleton
    fun safetyNumbers(): com.talkora.core.contracts.SafetyNumbers = com.talkora.core.testing.InMemorySafety()

    @Provides @Singleton
    fun groups(): com.talkora.core.contracts.GroupRepository = com.talkora.core.testing.InMemoryGroups()

    @Provides
    @Singleton
    fun channels(): com.talkora.core.contracts.ChannelRepository = com.talkora.core.testing.InMemoryChannels()

    @Provides @Singleton
    fun phones(): com.talkora.core.contracts.PhoneRepository = com.talkora.core.contracts.PhoneRepository.None

    @Provides @Singleton
    fun stories(): com.talkora.core.contracts.StoryRepository = com.talkora.core.testing.InMemoryStories().apply {
        val now = java.time.Instant.now()
        seenBy = listOf(
            com.talkora.core.contracts.Receipt(com.talkora.core.contracts.UserId("asha"), "Asha R.", now, now.minusSeconds(60)),
            com.talkora.core.contracts.Receipt(com.talkora.core.contracts.UserId("ben"), "Ben T.", now, now.minusSeconds(400)),
        )
    }

    @Provides @Singleton
    fun backups(): com.talkora.core.contracts.ChatBackups = object : com.talkora.core.contracts.ChatBackups {
        override val status = kotlinx.coroutines.flow.MutableStateFlow(com.talkora.core.contracts.BackupStatus())
        override val offer = kotlinx.coroutines.flow.MutableStateFlow<com.talkora.core.contracts.BackupOffer?>(null)
        override suspend fun refresh(force: Boolean) {}
        override suspend fun turnOn(pin: String): AppResult<Unit> {
            status.value = com.talkora.core.contracts.BackupStatus(on = true, lastMadeAt = java.time.Instant.now(), sizeBytes = 48_000)
            return AppResult.Success(Unit)
        }
        override suspend fun changePin(pin: String): AppResult<Unit> = AppResult.Success(Unit)
        override suspend fun backUpNow(): AppResult<Unit> {
            status.value = status.value.copy(lastMadeAt = java.time.Instant.now())
            return AppResult.Success(Unit)
        }
        override suspend fun turnOff(): AppResult<Unit> {
            status.value = com.talkora.core.contracts.BackupStatus()
            return AppResult.Success(Unit)
        }
        override suspend fun restore(pin: String): AppResult<com.talkora.core.contracts.RestoreOutcome> =
            AppResult.Success(com.talkora.core.contracts.RestoreOutcome.Restored(0))
        override fun notNow() {}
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
    fun chatStorage(): com.talkora.core.contracts.ChatStorageManager = com.talkora.core.testing.InMemoryChatStorage()

    @Provides @Singleton
    fun networkProxy(): com.talkora.core.contracts.NetworkProxy = com.talkora.core.testing.InMemoryProxy()

    @Provides @Singleton
    fun recorder(b: InMemoryBackend): VoiceRecorder = InMemoryVoiceRecorder(b)

    @Provides @Singleton
    fun player(b: InMemoryBackend): VoicePlayer = InMemoryVoicePlayer(b)

    @Provides @Singleton
    fun calls(b: InMemoryBackend): CallManager = InMemoryCallManager(b)

    @Provides
    fun groupCalls(): com.talkora.core.contracts.GroupCallManager = com.talkora.core.contracts.GroupCallManager.None

    @Provides @Singleton
    fun video(): CallVideoSurfaces = InMemoryCallVideoSurfaces()

    @Provides
    fun groupVideo(): com.talkora.core.contracts.GroupCallVideo = com.talkora.core.contracts.GroupCallVideo.None

    @Provides @Singleton
    fun previewBadges() = InMemoryBadges()

    @Provides
    fun badges(b: InMemoryBadges): Badges = b

    @Provides @Singleton
    fun previewRelay(b: InMemoryBackend, badges: InMemoryBadges) = InMemoryRelay(b, badges)

    @Provides
    fun relay(r: InMemoryRelay): RelayService = r

    @Provides
    fun relayAdmin(r: InMemoryRelay): RelayAdmin = r

    @Provides @Singleton
    fun previewWallet() = InMemoryWallet()

    @Provides
    fun wallet(w: InMemoryWallet): WalletRepository = w

    @Provides @Singleton
    fun ads(): AdsRepository = InMemoryAds()

    @Provides
    fun adUnits() = AdUnitIds(enabledInBuild = false)
}
