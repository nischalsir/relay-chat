package com.talkora.core.data

import com.talkora.core.contracts.*
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.annotations.SupabaseInternal
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemoryCodeVerifierCache
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.storage.resumable.MemoryResumableCache
import io.github.jan.supabase.storage.storage
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.storage.Storage
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Runs against the local Supabase stack; skipped when its address is not given. */
class AccountsIntegrationTest {
    private val url = System.getenv("TALKORA_TEST_URL").orEmpty()
    private val key = System.getenv("TALKORA_TEST_KEY").orEmpty()
    private val mail = System.getenv("TALKORA_TEST_MAIL").orEmpty()
    private val devices = mutableListOf<Device>()

    @get:Rule
    val timeout: Timeout = Timeout.seconds(90)

    @Before
    fun needsLocalStack() = assumeTrue(url.isNotEmpty() && key.isNotEmpty() && mail.isNotEmpty())

    @After
    fun close() = devices.forEach { it.close() }

    private class MemoryStore : SecureStore {
        val values = ConcurrentHashMap<String, String>()
        override suspend fun get(name: String) = values[name]
        override suspend fun put(name: String, value: String) { values[name] = value }
        override suspend fun clear() = values.clear()
    }

    /** One installed app. Passing the same [store] again is a restart. */
    @OptIn(SupabaseInternal::class)
    private inner class Device(val store: MemoryStore = MemoryStore(), address: String = url) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val sessions = StoredSessionManager(store)
        val client: SupabaseClient = createSupabaseClient(address, key) {
            httpEngine = OkHttp.create()
            install(Auth) {
                sessionManager = sessions
                codeVerifierCache = MemoryCodeVerifierCache()
                enableLifecycleCallbacks = false
                autoSetupPlatform = false
                autoLoadFromStorage = false
            }
            install(Postgrest)
            install(Storage) { resumable { cache = MemoryResumableCache() } }
            install(Functions)
        }
        val account = Account(client, store, sessions, scope)
        val auth = SupabaseAuthRepository(client, account, store, { createThrowawayClient(BackendConfig(address, key)) }, {}, scope)
        val profiles = SupabaseProfileRepository(client, account, photos = { fail(AppError.Unknown) })
        val settings = SupabaseSettingsRepository(client, account, store)

        init {
            devices += this
            // What the Android platform setup does, which cannot run on the JVM.
            scope.launch {
                if (!client.auth.loadFromStorage() && client.auth.sessionStatus.value is SessionStatus.Initializing) {
                    client.auth.setSessionStatus(SessionStatus.NotAuthenticated())
                }
            }
        }

        fun close() = scope.cancel()

        suspend inline fun <reified T : SessionState> await(): T = withTimeout(15_000) { auth.session.first { it is T } as T }
    }

    private fun newEmail() = "t${UUID.randomUUID()}@example.com"
    private fun newName() = "u" + UUID.randomUUID().toString().replace("-", "").take(12)

    /** The newest 6-digit code sent to [email], waiting for one that is not [not]. */
    private suspend fun code(email: String, not: String? = null): String = withTimeout(15_000) {
        while (true) {
            val list = URI("$mail/api/v1/search?query=to:$email").toURL().readText()
            val id = Regex("\"ID\":\"([^\"]+)\"").find(list)?.groupValues?.get(1)
            val body = id?.let { URI("$mail/api/v1/message/$it").toURL().readText() }.orEmpty()
            val found = Regex("<strong>(\\d{6})</strong>").find(body.replace("\\u003c", "<").replace("\\u003e", ">"))?.groupValues?.get(1)
            if (found != null && found != not) return@withTimeout found
            delay(200)
        }
        @Suppress("UNREACHABLE_CODE") ""
    }

    private suspend fun Device.join(email: String = newEmail(), name: String = newName()): String {
        assertEquals(done, auth.register(email, PASSWORD))
        assertEquals(done, auth.verifyEmail(email, code(email)))
        await<SessionState.NeedsProfile>()
        assertEquals(done, profiles.claimUsername(name))
        await<SessionState.Ready>()
        return email
    }

    private fun wrongCode(real: String) = if (real == "123456") "654321" else "123456"

    @Test
    fun registersVerifiesAndReachesReady() = runBlocking {
        val d = Device()
        val email = newEmail()
        d.await<SessionState.SignedOut>()
        assertEquals(fail(AppError.WeakPassword), d.auth.register(email, "ninechars"))
        assertEquals(done, d.auth.register(email, PASSWORD))
        assertEquals(email, d.await<SessionState.NeedsEmailVerification>().email)
        val real = code(email)
        assertEquals(fail(AppError.InvalidCode), d.auth.verifyEmail(email, wrongCode(real)))
        assertEquals(done, d.auth.verifyEmail(email, real))
        d.await<SessionState.NeedsProfile>()
        assertEquals(fail(AppError.InvalidInput("username")), d.profiles.claimUsername("no spaces"))
        val name = newName()
        assertEquals(done, d.profiles.claimUsername(name.uppercase()))
        d.await<SessionState.Ready>()
        assertEquals(name, d.profiles.observeMe().first { it != null }!!.username)
    }

    @Test
    fun signInErrorsAreDistinct() = runBlocking {
        val email = Device().join()
        val d = Device()
        assertEquals(fail(AppError.InvalidCredentials), d.auth.signIn(email, "not the password"))
        assertEquals(fail(AppError.InvalidCredentials), d.auth.signIn(newEmail(), PASSWORD))
        assertEquals(done, d.auth.signIn("  $email ", PASSWORD))
        d.await<SessionState.Ready>()

        val fresh = newEmail()
        val e = Device()
        e.auth.register(fresh, PASSWORD)
        val f = Device()
        assertEquals(fail(AppError.EmailNotVerified), f.auth.signIn(fresh, PASSWORD))
        assertEquals(fresh, f.await<SessionState.NeedsEmailVerification>().email)
    }

    @Test
    fun registeringAnExistingEmailRevealsNothing() = runBlocking {
        val email = Device().join()
        val d = Device()
        assertEquals(done, d.auth.register(email, PASSWORD))
        d.await<SessionState.NeedsEmailVerification>()
        assertEquals(done, d.auth.sendPasswordReset(newEmail()))
    }

    @Test
    fun resetNeverSignsInAndEndsOldSessions() = runBlocking {
        val old = Device()
        val email = old.join()
        val d = Device()
        d.await<SessionState.SignedOut>()
        val signUpCode = code(email)
        delay(1_100) // The server allows one email a second per address.
        assertEquals(done, d.auth.sendPasswordReset(email))
        val first = code(email, not = signUpCode)

        assertEquals(fail(AppError.WeakPassword), d.auth.resetPassword(email, first, "short"))
        assertEquals(fail(AppError.InvalidCode), d.auth.resetPassword(email, wrongCode(first), NEW_PASSWORD))
        // The server rejects reusing the old password after accepting the code.
        assertEquals(fail(AppError.InvalidInput("password")), d.auth.resetPassword(email, first, PASSWORD))
        delay(500)
        assertEquals(SessionState.SignedOut, d.auth.session.value)
        assertFalse(d.store.values["session"].orEmpty().isNotEmpty())

        delay(1_100)
        assertEquals(done, d.auth.sendPasswordReset(email))
        assertEquals(done, d.auth.resetPassword(email, code(email, not = first), NEW_PASSWORD))
        assertEquals(SessionState.SignedOut, d.auth.session.value)
        assertEquals(fail(AppError.InvalidCredentials), d.auth.signIn(email, PASSWORD))
        assertEquals(done, d.auth.signIn(email, NEW_PASSWORD))
        d.await<SessionState.Ready>()

        // The other device's session was revoked.
        assertTrue(old.auth.changePassword("yet another pw") is AppResult.Failure)
    }

    @Test
    fun staysSignedInAfterRestartWithoutNetwork() = runBlocking {
        val store = MemoryStore()
        val online = Device(store)
        online.join()
        online.close()
        val offline = Device(store, address = "http://127.0.0.1:9")
        offline.await<SessionState.Ready>()
        assertTrue(offline.profiles.observeMe().first { it != null }!!.username.startsWith("u"))
        assertEquals(fail(AppError.Offline), offline.profiles.search("abc"))
        delay(1_000)
        offline.await<SessionState.Ready>()
        Unit
    }

    @Test
    fun staysSignedInWhenAnExpiredTokenCannotBeRefreshed() = runBlocking {
        val store = MemoryStore()
        val online = Device(store)
        online.join()
        online.close()
        store.values["session"] = store.values["session"]!!
            .replace(Regex("\"expiresAt\":\"[^\"]+\""), "\"expiresAt\":\"2020-01-01T00:00:00Z\"")
        assertTrue(store.values["session"]!!.contains("2020-01-01"))
        val offline = Device(store, address = "http://127.0.0.1:9")
        offline.await<SessionState.Ready>()
        delay(2_000)
        assertTrue(offline.auth.session.value is SessionState.Ready)
    }

    @Test
    fun signOutClearsTheDeviceEvenOffline() = runBlocking {
        val store = MemoryStore()
        val online = Device(store)
        online.join()
        online.close()
        val offline = Device(store, address = "http://127.0.0.1:9")
        offline.await<SessionState.Ready>()
        assertEquals(done, offline.auth.signOut())
        offline.await<SessionState.SignedOut>()
        assertTrue(store.values.values.all { it.isEmpty() })
        Device(store).await<SessionState.SignedOut>()
        Unit
    }

    @Test
    fun anotherAccountOnTheSameDeviceSeesOnlyItsOwnProfile() = runBlocking {
        val d = Device()
        val first = newName()
        d.join(name = first)
        d.auth.signOut()
        d.await<SessionState.SignedOut>()
        val second = newName()
        d.join(name = second)
        assertEquals(second, d.profiles.observeMe().first { it != null }!!.username)
    }

    @Test
    fun changesPasswordAfterReauthentication() = runBlocking {
        val d = Device()
        val email = d.join()
        assertEquals(fail(AppError.InvalidCredentials), d.auth.reauthenticate("not the password"))
        d.await<SessionState.Ready>()
        assertEquals(done, d.auth.reauthenticate(PASSWORD))
        assertEquals(done, d.auth.changePassword(NEW_PASSWORD))
        assertTrue(d.auth.session.value is SessionState.Ready)
        assertEquals(done, Device().auth.signIn(email, NEW_PASSWORD))
    }

    @Test
    fun signOutEverywhereRevokesOtherDevices() = runBlocking {
        val a = Device()
        val email = a.join()
        val b = Device()
        b.auth.signIn(email, PASSWORD)
        b.await<SessionState.Ready>()
        assertEquals(done, a.auth.signOutEverywhere())
        a.await<SessionState.SignedOut>()
        assertTrue(b.auth.changePassword(NEW_PASSWORD) is AppResult.Failure)
    }

    @Test
    fun searchBlockAndUnblock() = runBlocking {
        val a = Device()
        val b = Device()
        val nameA = newName()
        val nameB = newName()
        a.join(name = nameA)
        b.join(name = nameB)
        assertEquals(fail(AppError.UsernameTaken), b.profiles.claimUsername(nameA))
        assertEquals(fail(AppError.InvalidInput("usernamePrefix")), b.profiles.search("ab"))
        val found = (b.profiles.search(nameA.take(10)) as AppResult.Success).value.single { it.username == nameA }
        assertEquals(nameA, b.profiles.observe(found.id).first { it != null }!!.displayName)

        assertEquals(done, b.profiles.block(found.id))
        assertEquals(listOf(nameA), b.profiles.observeBlocked().first().map { it.username })
        assertEquals(emptyList<Profile>(), (b.profiles.search(nameA) as AppResult.Success).value)
        assertEquals(null, b.profiles.observe(found.id).first())
        assertEquals(emptyList<Profile>(), (a.profiles.search(nameB) as AppResult.Success).value)

        assertEquals(done, b.profiles.unblock(found.id))
        assertEquals(emptyList<Profile>(), b.profiles.observeBlocked().first())
        assertEquals(nameA, b.profiles.observe(found.id).first()!!.username)
        assertEquals(done, b.profiles.report(found.id, null, "spam"))
        assertEquals(fail(AppError.InvalidInput("reason")), b.profiles.report(found.id, null, " "))
    }

    @Test
    fun editsProfileAndSettings() = runBlocking {
        val store = MemoryStore()
        val d = Device(store)
        d.join()
        assertEquals(done, d.profiles.update("  Näme 👋 ", "bio"))
        assertEquals("Näme 👋", d.profiles.observeMe().first { it?.bio == "bio" }!!.displayName)
        assertEquals(fail(AppError.InvalidInput("displayName")), d.profiles.update(" ", ""))
        assertEquals(UserSettings(true, true, true, true, true), d.settings.observe().first())
        val changed = UserSettings(false, true, false, true, false)
        assertEquals(done, d.settings.update(changed))
        assertEquals(changed, d.settings.observe().first())
        d.close()
        val restarted = Device(store)
        restarted.await<SessionState.Ready>()
        assertEquals(changed, restarted.settings.observe().first())
    }

    private suspend fun Device.setPhoto() = profiles.uploadPhoto(account.userId!!, WEBP)
    private suspend fun Device.photoPath() =
        profiles.observeMe().first { it?.photo != null }!!.photo!!.path.removePrefix("avatars/")
    private suspend fun Device.canRead(path: String) =
        attempt { client.storage.from("avatars").downloadAuthenticated(path) } is AppResult.Success

    @Test
    fun photosAreStoredReplacedAndReadableOnlyWhenAllowed() = runBlocking {
        val a = Device()
        val b = Device()
        val nameA = newName()
        a.join(name = nameA)
        b.join()
        assertEquals(done, a.setPhoto())
        val first = a.photoPath()
        assertTrue(WEBP.contentEquals(b.client.storage.from("avatars").downloadAuthenticated(first)))
        assertFalse(Device().canRead(first))

        assertEquals(done, a.setPhoto())
        val second = a.photoPath()
        assertFalse(first == second)
        assertFalse(b.canRead(first))
        assertTrue(b.canRead(second))

        val target = (b.profiles.search(nameA) as AppResult.Success).value.single().id
        b.profiles.block(target)
        assertFalse(b.canRead(second))
        b.profiles.unblock(target)
        assertEquals(done, a.profiles.removePhoto())
        assertFalse(b.canRead(second))
        assertEquals(null, a.profiles.observeMe().first()!!.photo)
    }

    @Test
    fun deletingTheAccountRemovesEverything() = runBlocking {
        val a = Device()
        val other = Device()
        val watcher = Device()
        watcher.join()
        val name = newName()
        val email = a.join(name = name)
        a.setPhoto()
        val photo = a.photoPath()
        assertTrue(watcher.canRead(photo))
        other.auth.signIn(email, PASSWORD)
        other.await<SessionState.Ready>()
        assertEquals(email, a.auth.email.first { it != null })

        // Verifying by code is not a password sign-in, so it does not count as recent.
        assertEquals(fail(AppError.RequiresRecentLogin), a.auth.deleteAccount())
        a.await<SessionState.Ready>()
        assertEquals(done, a.auth.reauthenticate(PASSWORD))
        assertEquals(done, a.auth.deleteAccount())
        a.await<SessionState.SignedOut>()
        assertTrue(a.store.values.values.all { it.isEmpty() })
        assertFalse(watcher.canRead(photo))
        assertEquals(fail(AppError.InvalidCredentials), a.auth.signIn(email, PASSWORD))
        // The other device still holds an unexpired token.
        assertEquals(fail(AppError.NotSignedIn), other.profiles.search("abc"))
        assertTrue(other.auth.deleteAccount() is AppResult.Failure)
        Device().join(name = name)
        Unit
    }

    @Test
    fun everythingNeedsASession() = runBlocking {
        val d = Device()
        d.await<SessionState.SignedOut>()
        assertTrue(d.profiles.search("abc") is AppResult.Failure)
        assertTrue(d.profiles.update("x", "") is AppResult.Failure)
        assertEquals(fail(AppError.NotSignedIn), d.auth.reauthenticate(PASSWORD))
        assertEquals(fail(AppError.NotSignedIn), d.auth.deleteAccount())
    }

    private companion object {
        const val PASSWORD = "correct horse"
        const val NEW_PASSWORD = "battery staple"
        val WEBP = byteArrayOf(82, 73, 70, 70, 4, 0, 0, 0, 87, 69, 66, 80)
    }
}
