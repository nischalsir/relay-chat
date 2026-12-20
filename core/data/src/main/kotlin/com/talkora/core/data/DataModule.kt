package com.talkora.core.data

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.room.Room
import coil3.SingletonImageLoader
import com.talkora.core.contracts.AccountSwitcher
import com.talkora.core.contracts.ActiveConversation
import com.talkora.core.contracts.AppStartup
import com.talkora.core.contracts.AppearanceRepository
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.Features
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.PresenceRepository
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.SettingsRepository
import com.talkora.core.contracts.PrivacyLocks
import com.talkora.core.contracts.SoundRepository
import com.talkora.core.contracts.StickerRepository
import com.talkora.core.contracts.VoicePlayer
import com.talkora.core.contracts.VoiceRecorder
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal object DataModule {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides @Singleton
    fun vault(@ApplicationContext context: Context): AccountVault =
        AccountVault(AndroidVaultStore(context), restart = { AccountVault.restartProcess(context) })

    @Provides
    fun accountSwitcher(vault: AccountVault): AccountSwitcher = vault

    @Provides @Singleton
    fun store(@ApplicationContext context: Context, vault: AccountVault): SecureStore =
        KeystoreSecureStore(context, vault.scopedName("secure"))

    @Provides @Singleton
    fun sessions(store: SecureStore) = StoredSessionManager(store)

    @Provides @Singleton
    fun client(@ApplicationContext context: Context, config: BackendConfig, sessions: StoredSessionManager): SupabaseClient {
        // The proxy, if one is set, has to be known before the first connection is made.
        ProxyRoute.load(context)
        return createClient(config, sessions)
    }

    @Provides @Singleton
    fun account(client: SupabaseClient, store: SecureStore, sessions: StoredSessionManager, settings: SettingsSync) =
        Account(client, store, sessions, scope) { id, fresh -> settings.prepare(id, fresh) }

    @Provides @Singleton
    fun settingsSync(
        @ApplicationContext context: Context, client: SupabaseClient, vault: AccountVault,
        looks: DeviceAppearance, sounds: SoundRepository, locks: PrivacyLocks,
    ) = SettingsSync(context, client, vault, listOf(looks, sounds, locks).filterIsInstance<ReloadsSettings>(), scope)

    /** Keeps the multi-account switcher in sync with the signed-in account's latest profile. */
    @Provides @IntoSet
    fun vaultSync(account: Account, client: SupabaseClient, vault: AccountVault) = AppStartup {
        scope.launch {
            account.state.collect { state ->
                val signedIn = state as? AccountState.SignedIn ?: return@collect
                val profile = signedIn.profile ?: return@collect
                val username = profile.username ?: return@collect
                vault.recordSignedIn(
                    userId = signedIn.userId,
                    username = username,
                    displayName = profile.displayName,
                    email = client.auth.currentUserOrNull()?.email,
                    avatarPath = profile.avatarPath,
                )
            }
        }
    }

    @Provides @Singleton
    fun auth(
        @ApplicationContext context: Context,
        client: SupabaseClient, account: Account, store: SecureStore, config: BackendConfig, engine: SyncEngine,
        files: StoredFiles, preparer: MediaPreparer, looks: DeviceAppearance, stickers: DeviceStickers, drafts: DeviceDrafts,
        profileCache: ProfileCache,
        settings: SettingsSync,
        e2e: com.talkora.core.data.e2e.E2e,
        backupService: com.talkora.core.data.backup.ChatBackupService,
        sounds: DeviceSounds,
        locks: DeviceLocks,
        previews: DeviceLinkPreviews,
        safetyNumbers: com.talkora.core.data.e2e.SafetyNumberService,
        liveHub: LiveLocationHub,
        vault: AccountVault,
        before: Set<@JvmSuppressWildcards BeforeSignOut>,
        afterGlobalSignOutFailed: Set<@JvmSuppressWildcards AfterGlobalSignOutFailed>,
        remote: ChatRemote,
    ): AuthRepository =
        SupabaseAuthRepository(
            client, account, store, { createThrowawayClient(config) },
            wipe = {
                // Stop settings sync before clearing preferences so empty local prefs are never uploaded.
                settings.forget()
                backupService.forgetHere()
                liveHub.clear()
                e2e.wipeLocal()
                PresenceHeartbeatWorker.cancel(context)
                engine.wipe()
                files.clear()
                preparer.discardAll()
                looks.clear()
                sounds.clear()
                locks.clear()
                com.talkora.core.contracts.AppLockState.chatsOpen.value = false
                com.talkora.core.contracts.AppLockState.locked.value = false
                context.getSharedPreferences(vault.scopedName("privacy_flags"), Context.MODE_PRIVATE).edit().clear().apply()
                context.getSharedPreferences(vault.scopedName("recent_searches"), Context.MODE_PRIVATE).edit().clear().apply()
                account.userId?.let { uid ->
                    context.getSharedPreferences("pin_times_$uid", Context.MODE_PRIVATE).edit().clear().apply()
                }
                previews.clear()
                safetyNumbers.clear()
                drafts.clear()
                stickers.clear()
                profileCache.clear()
            },
            scope = scope,
            afterSignOut = { vault.onActiveSignedOut() },
            before = {
                attempt { kotlinx.coroutines.withTimeoutOrNull(4_000) { remote.goOffline() } }
                before.forEach { it.run() }
            },
            onGlobalSignOutFailed = {
                engine.recheckKeys()
                afterGlobalSignOutFailed.forEach { it.run() }
            },
            // One per install, outside any account's own storage, so signing out doesn't make this a new phone.
            deviceStore = KeystoreSecureStore(context, "device_trust"),
            deviceName = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim(),
        )

    @Provides @Singleton
    fun database(@ApplicationContext context: Context, vault: AccountVault): LocalDatabase =
        Room.databaseBuilder(context, LocalDatabase::class.java, vault.scopedName("chats.db"))
            .addMigrations(
                LocalDatabase.toVersion2, LocalDatabase.toVersion3, LocalDatabase.toVersion4, LocalDatabase.toVersion5,
                LocalDatabase.toVersion6, LocalDatabase.toVersion7, LocalDatabase.toVersion8, LocalDatabase.toVersion9,
                LocalDatabase.toVersion10, LocalDatabase.toVersion11, LocalDatabase.toVersion12, LocalDatabase.toVersion13,
            )
            .build()

    @Provides
    fun chats(database: LocalDatabase): ChatDao = database.chats()

    @Provides @Singleton
    fun r2(client: SupabaseClient, config: BackendConfig) = r2Files(client, config)

    @Provides @Singleton
    fun remote(client: SupabaseClient, r2: R2Files) = ChatRemote(client, r2)

    @Provides @Singleton
    fun e2e(@ApplicationContext context: Context, database: LocalDatabase, client: SupabaseClient, r2: R2Files) =
        com.talkora.core.data.e2e.E2e(database, com.talkora.core.data.e2e.E2eRemote(client, r2)) { e2eInstall(context) }

    /** This phone's keys leave the server while it can still be told; local keys are wiped only after sign-out succeeds. */
    @Provides @IntoSet
    fun forgetKeys(e2e: com.talkora.core.data.e2e.E2e) = BeforeSignOut { e2e.forgetRemote() }

    @Provides @Singleton
    fun engine(
        client: SupabaseClient, remote: ChatRemote, database: LocalDatabase, account: Account, outbox: MediaOutbox,
        e2e: com.talkora.core.data.e2e.E2e, @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
        dataSaver: com.talkora.core.contracts.DataSaver,
    ): SyncEngine {
        val foreground = ProcessLifecycleOwner.get().lifecycle.currentStateFlow
            .map { it.isAtLeast(Lifecycle.State.STARTED) }
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
        scope.launch {
            account.state
                .map {
                    when (it) {
                        is AccountState.SignedIn -> true
                        AccountState.SignedOut -> false
                        AccountState.Loading -> null
                    }
                }
                .distinctUntilChanged()
                .collect { signedIn ->
                    when (signedIn) {
                        true -> PresenceHeartbeatWorker.schedule(context)
                        false -> PresenceHeartbeatWorker.cancel(context)
                        null -> Unit
                    }
                }
        }
        val network = NetworkWatch(context)
        return SyncEngine(
            client, remote, database, account, outbox, foreground, scope, e2e, dataSaver::savingNow,
            wifi = { connectivity?.let { !it.isActiveNetworkMetered } ?: false },
            networkBack = network.back,
            wantBackgroundSend = { SendPendingWorker.enqueue(context) },
        )
    }

    @Provides @Singleton
    fun friends(
        client: SupabaseClient, account: Account, engine: SyncEngine, profileCache: ProfileCache,
    ): com.talkora.core.contracts.FriendRepository =
        SupabaseFriendRepository(client, account, engine.friendHints, scope, profileCache)

    @Provides @Singleton
    fun conversations(
        remote: ChatRemote, dao: ChatDao, engine: SyncEngine, account: Account, @ApplicationContext context: Context,
    ): ConversationRepository = SupabaseConversationRepository(remote, dao, engine, account, PinTimes(context))

    @Provides @Singleton
    fun messages(
        remote: ChatRemote, dao: ChatDao, engine: SyncEngine, account: Account, preparer: MediaPreparer, outbox: MediaOutbox,
        e2e: com.talkora.core.data.e2e.E2e,
    ): MessageRepository = SupabaseMessageRepository(remote, dao, engine, account, preparer, outbox, e2e)

    @Provides @Singleton
    fun groups(remote: ChatRemote, dao: ChatDao, engine: SyncEngine, account: Account): com.talkora.core.contracts.GroupRepository =
        SupabaseGroupRepository(remote, dao, engine, account)

    @Provides @Singleton
    fun phones(@ApplicationContext context: Context, client: SupabaseClient): com.talkora.core.contracts.PhoneRepository =
        SupabasePhoneRepository(context, client)

    @Provides @Singleton
    fun channels(
        remote: ChatRemote, engine: SyncEngine, account: Account, client: SupabaseClient, @ApplicationContext context: Context,
    ): com.talkora.core.contracts.ChannelRepository =
        SupabaseChannelRepository(
            remote, engine, account, client, BitmapPhotoEncoder(context), CoverPhotoEncoder(context), CoverPhotoEncoder(context, maxDim = 1600),
        )

    @Provides @Singleton
    fun stories(
        remote: ChatRemote, dao: ChatDao, engine: SyncEngine, account: Account, messages: MessageRepository,
        groups: com.talkora.core.contracts.GroupRepository, e2e: com.talkora.core.data.e2e.E2e,
        @ApplicationContext context: Context, outbox: MediaOutbox,
    ): com.talkora.core.contracts.StoryRepository =
        SupabaseStoryRepository(remote, dao, engine, account, messages, groups, e2e, StoryUploads(context, dao, outbox, scope))

    @Provides @Singleton
    fun badges(client: SupabaseClient): com.talkora.core.contracts.Badges = SupabaseBadges(client, scope)

    @Provides @Singleton
    fun relay(@ApplicationContext context: Context, client: SupabaseClient, account: Account, badges: com.talkora.core.contracts.Badges) =
        SupabaseRelay(context, client, account, badges)

    @Provides @Singleton
    fun extrasRepo(client: SupabaseClient, account: Account) = SupabaseExtrasRepository(client, account)

    @Provides
    fun extras(repo: SupabaseExtrasRepository): com.talkora.core.contracts.ExtrasRepository = repo

    @Provides @IntoSet
    fun extrasStartup(repo: SupabaseExtrasRepository, account: Account) = AppStartup {
        scope.launch {
            account.state.map { (it as? AccountState.SignedIn)?.userId }.distinctUntilChanged().collectLatest { user ->
                repo.clear()
                if (user != null) {
                    repo.refreshNotes()
                    repo.refreshCloseFriends()
                }
            }
        }
    }

    @Provides
    fun relayService(relay: SupabaseRelay): com.talkora.core.contracts.RelayService = relay

    @Provides
    fun relayAdmin(relay: SupabaseRelay): com.talkora.core.contracts.RelayAdmin = relay

    /** Who Relay is to this account: its chat, a verification under way, admin or not. */
    @Provides @IntoSet
    fun relayStartup(relay: SupabaseRelay, account: Account) = AppStartup {
        scope.launch {
            account.state.map { (it as? AccountState.SignedIn)?.userId }.distinctUntilChanged().collectLatest { user ->
                relay.clear()
                if (user != null) relay.refresh()
            }
        }
    }

    @Provides @Singleton
    fun walletRepo(
        @ApplicationContext context: Context,
        client: SupabaseClient,
        account: Account,
        relay: SupabaseRelay,
        badges: com.talkora.core.contracts.Badges,
    ) = SupabaseWalletRepository(context, client, account, relay, badges)

    @Provides
    fun walletRepository(repo: SupabaseWalletRepository): com.talkora.core.contracts.WalletRepository = repo

    @Provides @IntoSet
    fun walletStartup(repo: SupabaseWalletRepository, account: Account) = AppStartup {
        scope.launch {
            account.state.map { (it as? AccountState.SignedIn)?.userId }.distinctUntilChanged().collectLatest { user ->
                repo.clear()
                if (user != null) repo.refresh()
            }
        }
    }

    @Provides @Singleton
    fun preparer(@ApplicationContext context: Context, vault: AccountVault) =
        MediaPreparer(context, File(vault.scopedDir(context.filesDir), "outbox"))

    @Provides @Singleton
    fun outbox(
        remote: ChatRemote, preparer: MediaPreparer, files: StoredFiles, e2e: com.talkora.core.data.e2e.E2e, r2: R2Files,
        gallery: DeviceGallery, locks: PrivacyLocks,
    ) = MediaOutbox(remote, preparer, files, e2e, r2, gallery) { locks.chats.value }

    @Provides @Singleton
    fun deviceGallery(@ApplicationContext context: Context) = DeviceGallery(context)

    @Provides @Singleton
    fun gallerySaver(gallery: DeviceGallery): com.talkora.core.contracts.GallerySaver = gallery

    @Provides @Singleton
    fun files(@ApplicationContext context: Context, client: SupabaseClient, database: LocalDatabase, r2: R2Files, vault: AccountVault) =
        StoredFiles(
            context = context,
            client = client,
            root = vault.scopedDir(context.cacheDir),
            keys = database.e2e(),
            filesRoot = vault.scopedDir(context.filesDir),
            r2 = r2,
        )

    @Provides @Singleton
    fun presence(client: SupabaseClient, remote: ChatRemote, account: Account): PresenceRepository =
        SupabasePresenceRepository(client, remote, account, scope)

    @Provides @Singleton
    fun current() = CurrentConversation()

    @Provides
    fun active(current: CurrentConversation): ActiveConversation = current

    @Provides
    fun openChat(current: CurrentConversation): OpenChat = current

    @Provides
    fun pushSync(engine: SyncEngine): PushSync = engine

    @Provides @Singleton
    fun looks(@ApplicationContext context: Context, preparer: MediaPreparer, vault: AccountVault) =
        DeviceAppearance(
            context = context,
            photos = preparer,
            looksPrefs = vault.scopedName("looks"),
            sizesPrefs = vault.scopedName("text_size"),
            folder = File(vault.scopedDir(context.filesDir), "backgrounds"),
        )

    @Provides @Singleton
    fun stickers(@ApplicationContext context: Context, files: StoredFiles, preparer: MediaPreparer, vault: AccountVault) =
        DeviceStickers(
            context = context,
            files = files,
            photos = preparer,
            folder = File(vault.scopedDir(context.filesDir), "stickers"),
            emojiFolder = File(vault.scopedDir(context.cacheDir), "emoji"),
        )

    @Provides @Singleton
    fun devicePreviews(@ApplicationContext context: Context, vault: AccountVault) =
        DeviceLinkPreviews(context, File(vault.scopedDir(context.cacheDir), "previews"))

    @Provides
    fun previews(previews: DeviceLinkPreviews): com.talkora.core.contracts.LinkPreviews = previews

    @Provides @Singleton
    fun places(@ApplicationContext context: Context): com.talkora.core.contracts.DeviceLocation = DevicePlaces(context)

    @Provides @Singleton
    fun liveHub(
        @ApplicationContext context: Context, remote: ChatRemote, dao: ChatDao, messages: MessageRepository, engine: SyncEngine,
        vault: AccountVault,
    ) = LiveLocationHub(context, remote, dao, messages, engine, { vault.scopedName("live_location") }, scope)

    @Provides
    fun liveLocations(hub: LiveLocationHub): com.talkora.core.contracts.LiveLocations = hub

    /** A live location keeps going after the app is closed, and picks up again for the account it belongs to. */
    @Provides @IntoSet
    fun liveStartup(@ApplicationContext context: Context, hub: LiveLocationHub, account: Account): AppStartup = AppStartup {
        LiveLocationService.hub = hub
        val visible = ProcessLifecycleOwner.get().lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }
        scope.launch {
            account.state.map { (it as? AccountState.SignedIn)?.userId }.distinctUntilChanged().collectLatest { user ->
                if (user == null) {
                    LiveLocationService.stop(context)
                    return@collectLatest
                }
                hub.reload()
                // Android lets a location service start only while the app is on screen.
                combine(hub.sharing.map { it.isNotEmpty() }, visible) { on, shown -> on to shown }.collect { (on, shown) ->
                    if (on && shown) LiveLocationService.start(context)
                    if (!on) LiveLocationService.stop(context)
                }
            }
        }
    }

    @Provides @Singleton
    fun deviceLocks(@ApplicationContext context: Context, vault: AccountVault) =
        DeviceLocks(context, vault.scopedName("locks"))

    @Provides
    fun locks(locks: DeviceLocks): PrivacyLocks = locks

    /** Photos and videos keep sending when the app is left. */
    @Provides @IntoSet
    fun uploads(@ApplicationContext context: Context, dao: ChatDao): AppStartup = AppStartup {
        val visible = ProcessLifecycleOwner.get().lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }
        scope.launch {
            combine(dao.observeNextMedia().map { it != null }.distinctUntilChanged(), visible) { busy, shown -> busy to shown }
                .collect { (busy, shown) ->
                    if (busy && shown) UploadService.start(context)
                    if (!busy) UploadService.stop(context)
                }
        }
    }

    @Provides @Singleton
    fun deviceSounds(@ApplicationContext context: Context, vault: AccountVault) =
        DeviceSounds(context, vault.scopedName("sounds"), vault.scopedName("chat_sounds"))

    @Provides
    fun sounds(sounds: DeviceSounds): SoundRepository = sounds

    @Provides @Singleton
    fun dataSaver(@ApplicationContext context: Context): com.talkora.core.contracts.DataSaver = DeviceDataSaver(context)

    @Provides
    fun stickerRepository(stickers: DeviceStickers): StickerRepository = stickers

    @Provides
    fun appearance(looks: DeviceAppearance): AppearanceRepository = looks

    @Provides @Singleton
    fun avatars(files: StoredFiles): Avatars = StoredAvatars(files)

    @Provides @Singleton
    fun images(@ApplicationContext context: Context, files: StoredFiles) = StoredImages(context, files)

    @Provides @Singleton
    fun callKeys(e2e: com.talkora.core.data.e2e.E2e) = CallKeys(e2e)

    @Provides @Singleton
    fun safetyNumberService(@ApplicationContext context: Context, e2e: com.talkora.core.data.e2e.E2e, account: Account, vault: AccountVault) =
        com.talkora.core.data.e2e.SafetyNumberService(context, keys = e2e::safetyKeys, signedIn = { account.userId }, prefsName = vault.scopedName("safety_numbers"))

    @Provides
    fun safetyNumbers(service: com.talkora.core.data.e2e.SafetyNumberService): com.talkora.core.contracts.SafetyNumbers = service

    @Provides @Singleton
    fun backupService(
        @ApplicationContext context: Context, store: SecureStore, database: LocalDatabase, dao: ChatDao, client: SupabaseClient, config: BackendConfig,
        account: Account, engine: SyncEngine, vault: AccountVault,
    ) = com.talkora.core.data.backup.ChatBackupService(
        context, store, dao,
        backupRemote(client, config),
        user = { account.userId },
        schedule = com.talkora.core.data.backup.WorkBackupSchedule(context, vault.scopedName("chat-backup")),
        afterRestore = { engine.nudge() },
        prefsName = vault.scopedName("backup"),
        e2eDao = database.e2e(),
    )

    @Provides
    fun backups(service: com.talkora.core.data.backup.ChatBackupService): com.talkora.core.contracts.ChatBackups = service

    /** What came in since the last backup is backed up before signing out wipes it (see ChatBackupService.backUpBeforeSignOut). */
    @Provides @IntoSet
    fun backUpBeforeSignOut(service: com.talkora.core.data.backup.ChatBackupService) = BeforeSignOut { service.backUpBeforeSignOut() }

    @Provides @IntoSet
    fun backupStartup(service: com.talkora.core.data.backup.ChatBackupService, account: Account) = AppStartup {
        scope.launch {
            account.state.map { (it as? AccountState.SignedIn)?.userId }.distinctUntilChanged().collectLatest { user ->
                if (user != null) service.refresh()
            }
        }
    }

    @Provides @Singleton
    fun updates(@ApplicationContext context: Context, config: UpdateConfig): com.talkora.core.contracts.AppUpdates =
        GithubUpdates(context, config, android.os.Build.SUPPORTED_ABIS.toList())

    @Provides @Singleton
    fun contentPacks(@ApplicationContext context: Context, client: SupabaseClient): com.talkora.core.contracts.ContentPacks =
        RelayPacks(context, client)

    @Provides @Singleton
    fun gifs(config: KlipyConfig): com.talkora.core.contracts.GifSearch = KlipyGifs(config, animated = android.os.Build.VERSION.SDK_INT >= 28)

    /** Sync runs from the start of the process, not from the first screen that shows chats. */
    @Provides @IntoSet
    fun startup(images: StoredImages, engine: SyncEngine, files: StoredFiles, dao: ChatDao) = AppStartup {
        files.forgetOnce()
        scope.launch { files.settle { dao.fileDescriptions() } }
        SingletonImageLoader.setSafe { images.loader() }
        engine.nudge()
    }

    @Provides
    fun features() = Features(media = true, voice = true, calls = true, humanCheck = true)

    @Provides @Singleton
    fun media(@ApplicationContext context: Context, files: StoredFiles, dao: ChatDao): MediaRepository =
        StoredMediaRepository(context, files, dao)

    @Provides @Singleton
    fun networkProxy(@ApplicationContext context: Context, config: BackendConfig): com.talkora.core.contracts.NetworkProxy =
        DeviceProxy(context, config)

    @Provides @IntoSet
    fun proxyStartup(@ApplicationContext context: Context) = AppStartup { ProxyRoute.load(context) }

    @Provides @Singleton
    fun chatStorage(@ApplicationContext context: Context, files: StoredFiles, dao: ChatDao): com.talkora.core.contracts.ChatStorageManager =
        DeviceChatStorage(dao, files, File(context.cacheDir, "updates"))

    @Provides @Singleton
    fun recorder(@ApplicationContext context: Context, vault: AccountVault, drafts: DeviceDrafts): VoiceRecorder =
        DeviceVoiceRecorder(
            context = context,
            scope = scope,
            folder = File(vault.scopedDir(context.cacheDir), "voice"),
            protectedFiles = { drafts.all.value.values.mapNotNull { it.voice?.uri?.path }.toSet() },
        )

    @Provides @Singleton
    fun deviceDrafts(@ApplicationContext context: Context, vault: AccountVault) =
        DeviceDrafts(context, vault.scopedName("drafts"))

    @Provides
    fun drafts(store: DeviceDrafts): com.talkora.core.contracts.Drafts = store

    @Provides @Singleton
    fun player(@ApplicationContext context: Context, files: StoredFiles): VoicePlayer = DeviceVoicePlayer(context, files, scope)

    @Provides
    fun callHints(engine: SyncEngine): CallHints = engine

    @Provides @Singleton
    fun profileCache(@ApplicationContext context: Context, vault: AccountVault): ProfileCache =
        AndroidProfileCache(context, vault.scopedName("profile_cache"))

    @Provides @Singleton
    fun profiles(
        client: SupabaseClient,
        account: Account,
        dao: ChatDao,
        files: StoredFiles,
        profileCache: ProfileCache,
        @ApplicationContext context: Context,
    ): ProfileRepository =
        SupabaseProfileRepository(
            client = client,
            account = account,
            nicknames = dao::nickname,
            photos = BitmapPhotoEncoder(context),
            covers = CoverPhotoEncoder(context),
            cache = profileCache,
            prefetch = { path ->
                if (files.kept(path) == null) runCatching { files.get(path, confirmReceipt = false) }
            },
        )

    @Provides @Singleton
    fun settings(client: SupabaseClient, account: Account, store: SecureStore): SettingsRepository =
        SupabaseSettingsRepository(client, account, store)

    @Provides @Singleton
    fun supabaseAds(client: SupabaseClient, account: Account) = SupabaseAdsRepository(client, account)

    @Provides
    fun ads(repo: SupabaseAdsRepository): com.talkora.core.contracts.AdsRepository = repo

    @Provides @IntoSet
    fun adsStartup(repo: SupabaseAdsRepository, account: Account) = AppStartup {
        scope.launch {
            account.state.map { (it as? AccountState.SignedIn)?.userId }.distinctUntilChanged().collectLatest { user ->
                if (user != null) repo.refresh() else repo.clear()
            }
        }
    }
}

/**
 * This phone's key for its encryption device: a hash of the app's own Android ID, which stays the same across
 * sign-outs, clearing data and reinstalls (but not a factory reset), and which no other app sees.
 */
@android.annotation.SuppressLint("HardwareIds")
internal fun e2eInstall(context: Context): String? {
    val id = android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID)
        ?.takeIf { it.isNotBlank() } ?: return null
    val digest = java.security.MessageDigest.getInstance("SHA-256").digest("relay-e2e-install:$id".toByteArray())
    return digest.joinToString("") { "%02x".format(it) }
}
