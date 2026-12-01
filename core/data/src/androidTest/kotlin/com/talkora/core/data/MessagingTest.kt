package com.talkora.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.talkora.core.contracts.*
import io.github.jan.supabase.annotations.SupabaseInternal
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemoryCodeVerifierCache
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.storage.Storage
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Two people on real clients, a real device database and the local Supabase stack. */
@RunWith(AndroidJUnit4::class)
class MessagingTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(150)

    private val arguments = InstrumentationRegistry.getArguments()
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val url = arguments.getString("talkoraUrl").orEmpty()
    private val key = arguments.getString("talkoraKey").orEmpty()
    private val mail = arguments.getString("talkoraMail").orEmpty()
    private val devices = mutableListOf<Device>()

    @Before
    fun needsLocalStack() = assumeTrue(url.isNotEmpty() && key.isNotEmpty() && mail.isNotEmpty())

    @After
    fun close() = runBlocking {
        devices.forEach { it.close() }
        devices.map { it.installation }.distinct().forEach { context.deleteDatabase(it.database) }
    }

    /** What stays on a phone when the app restarts. */
    private class Installation {
        val database = "test-${UUID.randomUUID()}.db"
        val store = object : SecureStore {
            val values = ConcurrentHashMap<String, String>()
            override suspend fun get(name: String) = values[name]
            override suspend fun put(name: String, value: String) { values[name] = value }
            override suspend fun clear() = values.clear()
        }
    }

    @OptIn(SupabaseInternal::class)
    private inner class Device(val installation: Installation = Installation(), address: String = url) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val visible = MutableStateFlow(true)
        private val sessions = StoredSessionManager(installation.store)
        val client = createSupabaseClient(address, key) {
            httpEngine = OkHttp.create()
            install(Auth) {
                sessionManager = sessions
                codeVerifierCache = MemoryCodeVerifierCache()
                enableLifecycleCallbacks = false
                autoSetupPlatform = false
                autoLoadFromStorage = false
            }
            install(Postgrest)
            install(Storage)
            install(Functions)
            install(Realtime) { keepTrying() }
        }
        private val account = Account(client, installation.store, sessions, scope)
        val database = Room.databaseBuilder(context, LocalDatabase::class.java, installation.database).build()
        val remote = ChatRemote(client)
        private val engine = SyncEngine(client, remote, database, account, visible, scope)
        val auth = SupabaseAuthRepository(
            client, account, installation.store, { createThrowawayClient(BackendConfig(address, key)) }, engine::wipe, scope,
        )
        val profiles = SupabaseProfileRepository(client, account) { fail(AppError.Unknown) }
        val settings = SupabaseSettingsRepository(client, account, installation.store)
        val chats = SupabaseConversationRepository(remote, database.chats(), engine, account)
        val messages = SupabaseMessageRepository(remote, database.chats(), engine, account)
        val presence = SupabasePresenceRepository(client, remote, account, scope)
        private var closed = false

        init {
            devices += this
            scope.launch {
                if (!client.auth.loadFromStorage() && client.auth.sessionStatus.value is SessionStatus.Initializing) {
                    client.auth.setSessionStatus(SessionStatus.NotAuthenticated())
                }
            }
        }

        suspend fun close() {
            if (closed) return
            closed = true
            scope.coroutineContext.job.cancelAndJoin()
            runCatching { client.close() }
            database.close()
        }

        suspend fun ready(): UserId = withTimeout(20_000) { (auth.session.first { it is SessionState.Ready } as SessionState.Ready).userId }
        suspend fun page(c: ConversationId, what: String, ok: (List<Message>) -> Boolean): List<Message> {
            var seen: List<Message> = emptyList()
            return try {
                withTimeout(20_000) { messages.observe(c).first { seen = it.messages; ok(it.messages) }.messages }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                throw AssertionError("$what; last seen: " + seen.map { "${it.content}/${it.status}" })
            }
        }
        suspend fun inbox(what: String, ok: (List<ConversationSummary>) -> Boolean): List<ConversationSummary> {
            var seen: List<ConversationSummary> = emptyList()
            return try {
                withTimeout(20_000) { chats.observeInbox().first { seen = it; ok(it) } }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                throw AssertionError("$what; last seen: $seen")
            }
        }
        suspend fun say(c: ConversationId, text: String, replyTo: MessageId? = null) =
            (messages.sendText(c, text, replyTo) as AppResult.Success).value
    }

    private val Message.text get() = (content as? MessageContent.Text)?.text
    private fun List<Message>.texts() = map { it.text }

    private suspend fun Device.join(): UserId {
        val email = "m${UUID.randomUUID()}@example.com"
        assertEquals(done, auth.register(email, PASSWORD))
        val code = withTimeout(15_000) {
            while (true) {
                val list = URL("$mail/api/v1/search?query=to:$email").readText()
                val body = Regex("\"ID\":\"([^\"]+)\"").find(list)?.let { URL("$mail/api/v1/message/${it.groupValues[1]}").readText() }.orEmpty()
                val found = Regex("strong(?:>|\\\\u003e)(\\d{6})(?:<|\\\\u003c)").find(body)?.groupValues?.get(1)
                if (found != null) return@withTimeout found
                delay(200)
            }
            @Suppress("UNREACHABLE_CODE") ""
        }
        assertEquals(done, auth.verifyEmail(email, code))
        withTimeout(15_000) { auth.session.first { it is SessionState.NeedsProfile } }
        assertEquals(done, profiles.claimUsername("m" + UUID.randomUUID().toString().replace("-", "").take(12)))
        emails[ready()] = email
        return ready()
    }

    private val emails = ConcurrentHashMap<UserId, String>()

    private inner class Pair(val a: Device, val b: Device, val idA: UserId, val idB: UserId, val c: ConversationId)

    private suspend fun pair(): Pair {
        val a = Device()
        val b = Device()
        val idA = a.join()
        val idB = b.join()
        return Pair(a, b, idA, idB, (a.chats.openDirect(idB) as AppResult.Success).value)
    }

    @Test
    fun messagesArriveLiveWithReceiptsAndUnread() = runBlocking {
        val p = pair()
        val id = p.a.say(p.c, "hello 👋")
        assertEquals("hello 👋", p.b.inbox("b gets the chat") { it.firstOrNull()?.unreadCount == 1 }.single().lastMessage!!.text)
        p.b.page(p.c, "b gets the message") { it.texts() == listOf("hello 👋") }
        assertFalse(p.b.page(p.c, "from a") { true }.single().fromMe)
        p.a.page(p.c, "a sees delivered") { it.single().status == MessageStatus.DELIVERED }
        p.b.messages.markRead(p.c, id)
        p.a.page(p.c, "a sees read") { it.single().status == MessageStatus.READ }
        p.b.inbox("b has none unread") { it.single().unreadCount == 0 }
        assertEquals(MessageStatus.READ, p.a.inbox("inbox status") { it.single().lastMessage!!.status == MessageStatus.READ }.single().lastMessage!!.status)

        p.b.say(p.c, "hi", replyTo = id)
        val reply = p.a.page(p.c, "a gets the reply") { it.size == 2 }.first()
        assertEquals("hello 👋", reply.replyTo!!.text)
        assertEquals(id, reply.replyTo!!.messageId)
        assertEquals(1, p.a.chats.observeTotalUnread().first { it == 1 })
    }

    @Test
    fun unsendRemovesItForBothPeople() = runBlocking {
        val p = pair()
        val keep = p.a.say(p.c, "keep")
        val oops = p.a.say(p.c, "oops secret")
        p.b.page(p.c, "both arrive") { it.size == 2 }
        p.b.say(p.c, "what was that?", replyTo = oops)
        p.b.messages.react(p.c, oops, "😮")
        p.a.page(p.c, "a sees the reaction") { l -> l.any { it.id == oops && it.reactions.isNotEmpty() } }

        assertEquals(fail(AppError.PermissionDenied), p.b.messages.deleteForEveryone(p.c, oops))
        assertEquals(done, p.a.messages.deleteForEveryone(p.c, oops))
        for (d in listOf(p.a, p.b)) {
            val gone = d.page(p.c, "unsent everywhere") { l -> l.any { it.id == oops && it.content == MessageContent.Deleted } }
            val message = gone.first { it.id == oops }
            assertTrue(message.reactions.isEmpty())
            assertFalse(message.canEdit || message.canDeleteForEveryone)
            d.page(p.c, "the quote is gone") { l -> l.first { it.text == "what was that?" }.replyTo!!.text == "" }
            assertEquals("keep", gone.first { it.id == keep }.text)
        }
        // Nothing is left in either device's database file.
        for (d in listOf(p.a, p.b)) {
            d.database.openHelper.writableDatabase.query("SELECT COUNT(*) FROM messages WHERE text LIKE '%secret%' OR replyText LIKE '%secret%'")
                .use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        }
        val last = p.a.say(p.c, "newest")
        p.b.inbox("newest shows") { it.single().lastMessage!!.text == "newest" }
        p.a.messages.deleteForEveryone(p.c, last)
        val shown = p.b.inbox("unsent shows in the list") { it.single().lastMessage!!.unsent }.single()
        assertEquals("", shown.lastMessage!!.text)
        assertEquals(1, shown.unreadCount) // only "keep" is left unread
    }

    @Test
    fun unsendReachesAPhoneThatWasOff() = runBlocking {
        val p = pair()
        val id = p.a.say(p.c, "seen then unsent")
        p.b.page(p.c, "arrives") { it.size == 1 }
        p.b.close()
        p.a.page(p.c, "sent") { it.single().status!! >= MessageStatus.SENT }
        assertEquals(done, p.a.messages.deleteForEveryone(p.c, id))
        val back = Device(p.b.installation)
        back.ready()
        back.page(p.c, "learns it was unsent") { it.single().content == MessageContent.Deleted }
        Unit
    }

    @Test
    fun queuedOfflineThenSentInOrderExactlyOnce() = runBlocking {
        val p = pair()
        p.a.say(p.c, "first")
        p.b.page(p.c, "arrives") { it.size == 1 }
        p.a.page(p.c, "sent") { it.single().status!! >= MessageStatus.SENT }
        p.a.close()
        val offline = Device(p.a.installation, address = "http://127.0.0.1:9")
        offline.ready()
        assertEquals(listOf("first"), offline.page(p.c, "history is there offline") { it.isNotEmpty() }.texts())
        val ids = listOf("one", "two", "three").map { offline.say(p.c, it) }
        assertEquals(listOf("three", "two", "one", "first"), offline.page(p.c, "queued") { it.size == 4 }.texts())
        assertEquals(MessageStatus.SENDING, offline.page(p.c, "sending") { true }.first().status)
        assertEquals("three", offline.inbox("list shows the queued one") { it.single().lastMessage!!.text == "three" }.single().lastMessage!!.text)
        assertEquals(done, offline.messages.cancelSending(p.c, ids[1]))
        delay(2_500)
        offline.close()
        val online = Device(p.a.installation)
        online.ready()
        assertEquals(listOf("three", "one", "first"), p.b.page(p.c, "b gets them in order") { it.size == 3 }.texts())
        online.page(p.c, "all sent") { l -> l.size == 3 && l.all { it.status!! >= MessageStatus.SENT } }
        delay(1_500)
        assertEquals(3, p.b.page(p.c, "no duplicates") { true }.size)
    }

    @Test
    fun editReactHideAndForward() = runBlocking {
        val p = pair()
        val id = p.a.say(p.c, "typo")
        p.b.page(p.c, "arrives") { it.size == 1 }
        p.a.page(p.c, "sent") { it.single().status!! >= MessageStatus.SENT }
        assertEquals(done, p.a.messages.edit(p.c, id, "fixed"))
        assertTrue(p.b.page(p.c, "edit arrives") { it.single().text == "fixed" }.single().edited)
        assertEquals(fail(AppError.PermissionDenied), p.b.messages.edit(p.c, id, "hacked"))
        assertEquals(done, p.b.messages.react(p.c, id, "❤️"))
        p.a.page(p.c, "reaction arrives") { it.single().reactions == mapOf("❤️" to listOf(p.idB)) }
        assertEquals(done, p.b.messages.react(p.c, id, null))
        p.a.page(p.c, "reaction goes") { it.single().reactions.isEmpty() }
        assertEquals(done, p.b.messages.forward(p.c, id, listOf(p.c)))
        assertTrue(p.a.page(p.c, "forward arrives") { it.size == 2 }.first().forwarded)
        assertEquals(done, p.b.messages.deleteForMe(p.c, id))
        assertEquals(1, p.b.page(p.c, "hidden for b") { it.size == 1 }.size)
        delay(1_000)
        assertEquals(2, p.a.page(p.c, "not for a") { true }.size)
        assertEquals(fail(AppError.InvalidInput("text")), p.a.messages.sendText(p.c, "  "))
        assertEquals(fail(AppError.NotFound), p.a.messages.sendText(ConversationId(UUID.randomUUID().toString()), "x"))
    }

    @Test
    fun blockedMessagesFailAndCanBeRetried() = runBlocking {
        val p = pair()
        p.a.say(p.c, "before")
        p.b.page(p.c, "arrives") { it.size == 1 }
        assertEquals(done, p.b.profiles.block(p.idA))
        val id = p.a.say(p.c, "blocked")
        p.a.page(p.c, "fails") { l -> l.first { it.id == id }.status == MessageStatus.FAILED }
        p.a.say(p.c, "also blocked")
        p.a.page(p.c, "does not jam the queue") { l -> l.count { it.status == MessageStatus.FAILED } == 2 }
        assertEquals(fail(AppError.Blocked), p.a.chats.openDirect(p.idB))
        assertEquals(done, p.b.profiles.unblock(p.idA))
        assertEquals(done, p.a.messages.retry(p.c, id))
        p.b.page(p.c, "retry arrives") { it.texts() == listOf("blocked", "before") }
        val failed = p.a.page(p.c, "one left") { l -> l.count { it.status == MessageStatus.FAILED } == 1 }.first { it.status == MessageStatus.FAILED }
        assertEquals(done, p.a.messages.deleteForEveryone(p.c, failed.id))
        p.a.page(p.c, "a failed message just goes") { it.size == 2 }
        Unit
    }

    @Test
    fun longHistoryPagesAndOldEditsStayCorrect() = runBlocking {
        val p = pair()
        val first = p.a.say(p.c, "number 1")
        // 20 messages per 10 seconds each, so this waits for the rate limit along the way.
        for (i in 2..64) (if (i % 2 == 0) p.b else p.a).let { d -> if (i == 2) d.inbox("chat is there") { it.isNotEmpty() }; d.say(p.c, "number $i") }
        withTimeout(60_000) { p.a.messages.observe(p.c).first { l -> l.messages.size == 50 && l.messages.all { it.status != MessageStatus.SENDING } } }
        withTimeout(60_000) { p.b.messages.observe(p.c).first { l -> l.messages.size == 50 && l.messages.all { it.status != MessageStatus.SENDING } } }
        delay(2_000)

        val fresh = Device()
        fresh.auth.signIn(emails[p.idB]!!, PASSWORD)
        fresh.ready()
        val page = withTimeout(20_000) { fresh.messages.observe(p.c).first { it.messages.size == 50 } }
        assertTrue(page.hasMore)
        // Changed before its page has been loaded.
        assertEquals(done, p.a.messages.edit(p.c, first, "number 1 edited"))
        delay(2_000)
        assertEquals(50, fresh.page(p.c, "no hole in history") { true }.size)
        assertEquals(done, fresh.messages.loadOlder(p.c))
        val all = withTimeout(20_000) { fresh.messages.observe(p.c).first { it.messages.size == 64 } }
        assertFalse(all.hasMore)
        assertEquals("number 1 edited", all.messages.last().text)
        assertEquals(64, all.messages.map { it.id }.toSet().size)
    }

    @Test
    fun ownDevicesStayInStep() = runBlocking {
        val p = pair()
        val second = Device()
        second.auth.signIn(emails[p.idB]!!, PASSWORD)
        assertEquals(p.idB, second.ready())
        val id = p.a.say(p.c, "for both")
        second.inbox("second device gets it") { it.firstOrNull()?.unreadCount == 1 }
        p.b.page(p.c, "first device gets it") { it.size == 1 }
        p.b.messages.markRead(p.c, id)
        second.inbox("read there too") { it.single().unreadCount == 0 }
        p.b.say(p.c, "from the first device")
        assertTrue(second.page(p.c, "own message appears") { it.size == 2 }.first().fromMe)
        assertEquals(done, p.b.messages.deleteForMe(p.c, id))
        second.page(p.c, "hidden there too") { it.size == 1 }
        assertEquals(done, p.b.chats.setPinned(p.c, true))
        assertTrue(p.b.inbox("pinned") { it.single().pinned }.single().pinned)
    }

    @Test
    fun readReceiptsCanBeOff() = runBlocking {
        val p = pair()
        val id = p.a.say(p.c, "private read")
        p.b.page(p.c, "arrives") { it.size == 1 }
        assertEquals(done, p.b.settings.update(UserSettings(true, true, true, true, shareReadReceipts = false)))
        p.b.messages.markRead(p.c, id)
        p.b.inbox("b has none unread") { it.single().unreadCount == 0 }
        p.a.page(p.c, "delivered") { it.single().status == MessageStatus.DELIVERED }
        delay(2_000)
        assertEquals(MessageStatus.DELIVERED, p.a.page(p.c, "not read") { true }.single().status)
    }

    @Test
    fun readingOfflineIsReportedLater() = runBlocking {
        val p = pair()
        val id = p.a.say(p.c, "read me later")
        p.b.page(p.c, "arrives") { it.size == 1 }
        p.b.close()
        val offline = Device(p.b.installation, address = "http://127.0.0.1:9")
        offline.ready()
        offline.messages.markRead(p.c, id)
        offline.inbox("shows as read at once") { it.single().unreadCount == 0 }
        offline.close()
        Device(p.b.installation).ready()
        p.a.page(p.c, "reported after reconnecting") { it.single().status == MessageStatus.READ }
        Unit
    }

    /** Screens combine these, so one silent stream would leave the whole screen empty. */
    @Test
    fun everyStreamAnswersAtOnceEvenOffline() = runBlocking {
        val p = pair()
        p.a.say(p.c, "hello")
        p.b.page(p.c, "arrives") { it.size == 1 }
        p.b.close()
        for (d in listOf(Device(p.b.installation, address = "http://10.255.255.1:9"), Device(p.b.installation))) {
            d.ready()
            suspend fun <T> quick(what: String, flow: kotlinx.coroutines.flow.Flow<T>): T =
                kotlinx.coroutines.withTimeoutOrNull(2_000) { listOf(flow.first()) }?.single() ?: throw AssertionError("$what is silent")
            quick("inbox", d.chats.observeInbox())
            quick("unread", d.chats.observeTotalUnread())
            quick("conversation", d.chats.observe(p.c))
            quick("messages", d.messages.observe(p.c))
            quick("gallery", d.messages.observeGallery(p.c))
            quick("presence", d.presence.observe(p.idA))
            quick("typing", d.presence.observeTyping(p.c))
            quick("blocked", d.profiles.observeBlocked())
            quick("settings", d.settings.observe())
            quick("me", d.profiles.observeMe())
            kotlinx.coroutines.withTimeoutOrNull(2_000) { d.profiles.observe(p.idA).first(); true } ?: throw AssertionError("profile is silent")
            d.close()
        }
    }

    @Test
    fun recoversWhatItMissedWhileDisconnected() = runBlocking {
        val p = pair()
        p.a.say(p.c, "before")
        p.b.page(p.c, "arrives") { it.size == 1 }
        p.b.client.realtime.disconnect()
        p.a.say(p.c, "while disconnected")
        p.b.page(p.c, "found again") { it.size == 2 }
        p.a.say(p.c, "live again")
        p.b.page(p.c, "live again") { it.size == 3 }
        Unit
    }

    @Test
    fun signingOutRemovesChatsFromThePhone() = runBlocking {
        val p = pair()
        p.a.say(p.c, "private")
        p.b.page(p.c, "arrives") { it.size == 1 }
        assertEquals(done, p.b.auth.signOut())
        assertNull(p.b.database.chats().conversation(p.c.value))
        assertEquals(0, p.b.database.chats().allConversations().size)
        p.b.join()
        assertEquals(emptyList<ConversationSummary>(), p.b.inbox("the next account sees nothing") { true })
        delay(1_500)
        assertEquals(emptyList<Message>(), p.b.page(p.c, "no messages either") { true })
        assertEquals(fail(AppError.NotFound), p.b.messages.sendText(p.c, "x"))
    }

    @Test
    fun presenceAndTyping() = runBlocking {
        val p = pair()
        p.a.say(p.c, "hi")
        p.b.page(p.c, "arrives") { it.size == 1 }
        withTimeout(25_000) { p.a.presence.observe(p.idB).first { it == Presence.Online } }

        val typingAtA = async { withTimeout(25_000) { p.a.presence.observeTyping(p.c).first { it == listOf(p.idB) } } }
        val watching = p.b.scope.launch { p.b.presence.observeTyping(p.c).collect {} }
        val typing = p.b.scope.launch { while (true) { p.b.presence.setTyping(p.c, true); delay(500) } }
        assertEquals(listOf(p.idB), typingAtA.await())
        typing.cancelAndJoin()
        p.b.presence.setTyping(p.c, false)
        withTimeout(15_000) { p.a.presence.observeTyping(p.c).first { it.isEmpty() } }
        watching.cancelAndJoin()

        val offlineAtA = async { withTimeout(30_000) { p.a.presence.observe(p.idB).first { it is Presence.LastSeen } } }
        delay(1_000)
        p.b.visible.value = false
        assertTrue(offlineAtA.await() is Presence.LastSeen)

        val stranger = Device()
        stranger.join()
        assertEquals(Presence.Hidden, withTimeout(15_000) { stranger.presence.observe(p.idB).first() })
    }

    private companion object {
        const val PASSWORD = "correct horse"
    }
}
