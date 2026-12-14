package com.talkora.core.data

import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.ConversationId
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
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
import io.github.jan.supabase.storage.storage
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
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import java.io.File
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

    private suspend fun SecureStore.expireSession() {
        val name = "session"
        val session = checkNotNull(get(name)) { "no stored session" }
        put(name, session.replace(Regex("\"expiresAt\":\"[^\"]+\""), "\"expiresAt\":\"2020-01-01T00:00:00Z\"").also { check(it != session || "2020-01-01" in it) { it.take(200).replace(Regex("ey[A-Za-z0-9_.-]+"), "*") } })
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
        val r2 = r2Files(client, BackendConfig(address, key))
        val remote = ChatRemote(client, r2)
        private val preparer = MediaPreparer(context)
        val files = StoredFiles(context, client, File(context.cacheDir, installation.database), database.e2e(), File(context.filesDir, installation.database), r2)
        val e2e = com.talkora.core.data.e2e.E2e(database, com.talkora.core.data.e2e.E2eRemote(client, r2))
        val safety = com.talkora.core.data.e2e.SafetyNumberService(context, e2e::safetyKeys) { account.userId }
        private val outbox = MediaOutbox(client, remote, preparer, files, e2e, r2)
        val engine = SyncEngine(client, remote, database, account, outbox, visible, scope, e2e)
        val auth = SupabaseAuthRepository(
            client, account, installation.store, { createThrowawayClient(BackendConfig(address, key)) }, engine::wipe, scope,
            before = { e2e.forget() },
        )
        val profiles = SupabaseProfileRepository(client, account, database.chats()::nickname) { fail(AppError.Unknown) }
        val settings = SupabaseSettingsRepository(client, account, installation.store)
        val chats = SupabaseConversationRepository(remote, database.chats(), engine, account)
        val friends = SupabaseFriendRepository(client, account, engine.friendHints, scope)
        val messages = SupabaseMessageRepository(remote, database.chats(), engine, account, preparer, outbox, e2e)
        val media = StoredMediaRepository(context, files, database.chats())
        val presence = SupabasePresenceRepository(client, remote, account, scope)
        val groups = SupabaseGroupRepository(remote, database.chats(), engine, account)
        val stories = SupabaseStoryRepository(remote, database.chats(), engine, account, messages, groups, e2e)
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

    private suspend fun strangers(): Pair {
        val a = Device()
        val b = Device()
        val idA = a.join()
        val idB = b.join()
        return Pair(a, b, idA, idB, ConversationId(""))
    }

    /** Two friends and their chat. */
    private suspend fun pair(): Pair {
        val p = strangers()
        assertEquals(AppResult.Success(false), p.a.friends.add(p.idB))
        assertEquals(AppResult.Success(true), p.b.friends.add(p.idA))
        return Pair(p.a, p.b, p.idA, p.idB, (p.a.chats.openDirect(p.idB) as AppResult.Success).value)
    }

    /** Makes a group, waiting until every phone has told the server it can be in one. */
    private suspend fun Device.makeGroup(name: String, members: List<UserId>, vararg phones: Device): ConversationId =
        withTimeout(30_000) {
            while (true) {
                when (val r = groups.create(name, members)) {
                    is AppResult.Success -> return@withTimeout r.value
                    is AppResult.Failure -> {
                        assertEquals(AppError.InvalidInput("needsUpdate"), r.error)
                        (phones.toList() + this@makeGroup).forEach { it.engine.nudge() }
                        delay(500)
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE") ConversationId("")
        }

    @Test
    fun groupChats() = runBlocking {
        val ab = pair()
        val c = Device()
        val idC = c.join()
        assertEquals(AppResult.Success(false), ab.a.friends.add(idC))
        assertEquals(AppResult.Success(true), c.friends.add(ab.idA))
        val g = ab.a.makeGroup("Trip", listOf(ab.idB, idC), ab.b, c)
        val listed = ab.b.inbox("b sees the group") { l -> l.any { it.id == g } }.single { it.id == g }
        assertEquals("Trip", listed.title)
        assertEquals(setOf(ab.idA, ab.idB, idC), listed.group!!.members.toSet())
        assertFalse(listed.group!!.admin)
        assertTrue(ab.a.chats.observe(g).first()!!.group!!.admin)

        // Everyone reads everyone, and sees who wrote it.
        ab.a.say(g, "hi all")
        val atB = ab.b.page(g, "b reads a") { l -> l.any { it.text == "hi all" } }.first { it.text == "hi all" }
        assertNotNull("b sees who wrote it", atB.senderName)
        c.page(g, "c reads a") { l -> l.any { it.text == "hi all" } }
        ab.b.say(g, "hello from b")
        ab.a.page(g, "a reads b") { l -> l.any { it.text == "hello from b" } }
        c.page(g, "c reads b") { l -> l.any { it.text == "hello from b" && it.senderName != null } }
        assertTrue("the chat says it was made", c.page(g, "notices") { l -> l.any { it.content is MessageContent.System } }
            .any { (it.content as? MessageContent.System)?.text?.contains("created the group") == true })

        // Only admins rename; the name changes for everyone.
        assertEquals(fail(AppError.InvalidInput("notAdmin")), ab.b.groups.rename(g, "Mine"))
        assertEquals(done, ab.a.groups.rename(g, "Big trip"))
        c.inbox("c sees the new name") { l -> l.any { it.id == g && it.title == "Big trip" } }
        assertEquals(3, (ab.a.groups.members(g) as AppResult.Success).value.size)

        // Who got a message.
        val mine = ab.a.page(g, "a's own") { l -> l.any { it.text == "hi all" } }.first { it.text == "hi all" }
        val receipts = (ab.a.groups.receipts(mine.id) as AppResult.Success).value
        assertEquals(setOf(ab.idB, idC), receipts.map { it.user }.toSet())

        // Removed: keeps what came before, gets nothing after, can't write.
        assertEquals(done, ab.a.groups.remove(g, idC))
        c.inbox("c is out") { l -> l.any { it.id == g && it.group?.left == true } }
        ab.a.say(g, "after c left")
        ab.b.page(g, "b still gets it") { l -> l.any { it.text == "after c left" } }
        c.messages.sendText(g, "can I?")
        c.page(g, "c can't write") { l -> l.any { it.text == "can I?" && it.status == MessageStatus.FAILED } }
        delay(1_000)
        assertTrue("c keeps the old ones", c.page(g, "old") { true }.any { it.text == "hi all" })
        assertTrue("and gets no new ones", c.page(g, "new") { true }.none { it.text == "after c left" })

        // b leaves; a stays admin.
        assertEquals(done, ab.b.groups.leave(g))
        ab.a.inbox("a sees b gone") { l -> l.any { it.id == g && it.group?.members?.toSet() == setOf(ab.idA) } }
        Unit
    }

    private suspend fun Device.rings(what: String, ok: (List<com.talkora.core.contracts.StoryRing>) -> Boolean) = try {
        withTimeout(20_000) { while (true) { val now = stories.observe().first(); if (ok(now)) return@withTimeout now; engine.nudge(); delay(300) }
            @Suppress("UNREACHABLE_CODE") emptyList() }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("$what; last seen: " + stories.observe().first())
    }

    @Test
    fun stories() = runBlocking {
        val p = pair()
        val stranger = Device()
        stranger.join()
        assertEquals(1, p.a.rings("a's own story is listed, empty") { it.singleOrNull()?.mine == true }.size)
        // Posting waits until b's phone has said it can show stories.
        withTimeout(20_000) { while (!p.a.e2e.willEncrypt(p.c.value)) { p.a.engine.nudge(); delay(300) } }
        p.b.engine.nudge()
        assertEquals(done, p.a.stories.postText("at the beach"))
        val mine = p.a.rings("a sees the post") { l -> l.first().stories.size == 1 }.first()
        assertTrue(mine.mine)
        val ring = p.b.rings("b sees a's story") { l -> l.any { !it.mine && it.stories.isNotEmpty() } }.first { !it.mine }
        assertEquals(p.idA, ring.owner)
        val story = ring.stories.single()
        assertEquals("at the beach", (story.message.content as MessageContent.Text).text)
        assertFalse(story.seen)
        assertTrue("not in b's chat list", p.b.chats.observeInbox().first().none { it.id == ring.conversation })
        p.b.stories.markSeen(ring, story.message.id)
        p.b.rings("b has seen it") { l -> l.first { !it.mine }.stories.single().seen }
        withTimeout(20_000) {
            while ((p.a.stories.viewers(story.message.id) as AppResult.Success).value.none { it.user == p.idB }) delay(300)
        }
        assertTrue("a stranger sees nothing", stranger.rings("only theirs") { true }.none { !it.mine })
        // No longer friends: b no longer sees it.
        assertEquals(done, p.a.friends.remove(p.idB))
        p.b.rings("b loses a's story") { l -> l.none { !it.mine } }
        Unit
    }

    @Test
    fun messageRequestFromStrangerThenAcceptBecomesFriends() = runBlocking {
        val p = strangers()
        val reqChat = (p.a.chats.openDirect(p.idB) as AppResult.Success).value
        p.a.say(reqChat, "hey, can we talk?")
        val req = withTimeout(20_000) { p.b.chats.observeRequests().first { it.size == 1 } }.single()
        assertEquals(reqChat, req.id)
        assertEquals(done, p.b.chats.accept(reqChat))
        val chat = p.b.inbox("b has the chat now") { it.size == 1 }.single()
        assertTrue(chat.accepted)
        assertTrue(p.b.chats.observeRequests().first().isEmpty())
        withTimeout(20_000) { p.a.friends.observe().first { l -> l?.any { it.user == p.idB && it.state == FriendState.FRIEND } == true } }
        p.b.say(reqChat, "sure!")
        p.a.page(reqChat, "the answer arrives") { it.size == 2 }
        Unit
    }

    @Test
    fun friendsFirstThenTheChat() = runBlocking {
        val p = strangers()
        assertEquals(AppResult.Success(false), p.a.friends.add(p.idB))
        val asked = withTimeout(20_000) { p.b.friends.observe().first { l -> l?.any { it.state == FriendState.INCOMING } == true } }!!.single()
        assertEquals(p.idA, asked.user)
        assertEquals(FriendState.OUTGOING, p.a.friends.observe().first { it != null }!!.single().state)
        assertEquals(done, p.b.friends.answer(p.idA, true))
        // The asker hears of it without doing anything.
        withTimeout(20_000) { p.a.friends.observe().first { l -> l?.singleOrNull()?.state == FriendState.FRIEND } }
        val c = (p.a.chats.openDirect(p.idB) as AppResult.Success).value
        p.a.say(c, "friends now")
        val chat = p.b.inbox("b has the chat, no request") { it.size == 1 }.single()
        assertTrue(chat.accepted)
        assertTrue(p.b.chats.observeRequests().first().isEmpty())
        assertEquals(c, withTimeout(20_000) { p.b.friends.observe().first { l -> l?.singleOrNull()?.conversation != null } }!!.single().conversation)
        p.b.say(c, "yes")
        p.a.page(c, "the answer arrives") { it.size == 2 }
        Unit
    }

    @Test
    fun removedFriendsKeepTheChatButCannotWrite() = runBlocking {
        val p = pair()
        p.a.say(p.c, "before")
        p.b.page(p.c, "it arrives") { it.size == 1 }
        assertEquals(done, p.b.friends.remove(p.idA))
        withTimeout(20_000) { p.a.friends.observe().first { it?.isEmpty() == true } }
        p.a.messages.sendText(p.c, "after")
        p.a.page(p.c, "it cannot be sent") { l -> l.any { it.text == "after" && it.status == MessageStatus.FAILED } }
        assertEquals(1, p.b.page(p.c, "the old chat stays") { it.size == 1 }.size)
        // Asked again and answered: they talk again.
        assertEquals(AppResult.Success(false), p.b.friends.add(p.idA))
        assertEquals(AppResult.Success(true), p.a.friends.add(p.idB))
        p.b.say(p.c, "again")
        p.a.page(p.c, "and it works") { l -> l.any { it.text == "again" } }
        // Saying no tells the asker nothing.
        val q = strangers()
        assertEquals(AppResult.Success(false), q.a.friends.add(q.idB))
        withTimeout(20_000) { q.b.friends.observe().first { it?.isNotEmpty() == true } }
        assertEquals(done, q.b.friends.answer(q.idA, false))
        withTimeout(20_000) { q.b.friends.observe().first { it?.isEmpty() == true } }
        delay(1_000)
        assertEquals(FriendState.OUTGOING, q.a.friends.observe().first { it != null }!!.single().state)
        Unit
    }

    @Test
    fun aNicknameIsOnlyMine() = runBlocking {
        val p = pair()
        val real = p.a.inbox("start") { it.isNotEmpty() }.single().title
        assertEquals(done, p.a.chats.setNickname(p.c, "  Bestie "))
        assertEquals(real, p.a.inbox("renamed") { it.single().title == "Bestie" }.single().realName)
        assertEquals("Bestie", withTimeout(10_000) { p.a.profiles.observe(p.idB).first { it?.displayName == "Bestie" } }!!.displayName)
        val second = Device()
        assertEquals(done, second.auth.signIn(emails[p.idA]!!, PASSWORD))
        second.ready()
        second.inbox("my other phone knows") { l -> l.any { it.title == "Bestie" } }
        assertNull(p.b.inbox("b knows nothing") { it.isNotEmpty() }.single().nickname)
        assertEquals(done, p.a.chats.setNickname(p.c, " "))
        p.a.inbox("back to the real name") { it.single().title == real }
        assertEquals(fail(AppError.InvalidInput("nickname")), p.a.chats.setNickname(p.c, "x".repeat(51)))
    }

    @Test
    fun aDocumentIsNamedAndDownloadedOnce() = runBlocking {
        val p = pair()
        assertTrue(p.a.sendFile(p.c, temp("Report 2026.pdf", ByteArray(5000) { 1 }), MessageKind.FILE) is AppResult.Success)
        val got = p.b.page(p.c, "arrives") { it.size == 1 }.single()
        assertEquals("Report 2026.pdf", got.attachment().fileName)
        assertEquals(TransferState.NotDownloaded, got.attachment().transfer)
        assertEquals("Report 2026.pdf", p.b.inbox("the list names it") { it.single().lastMessage != null }.single().lastMessage!!.text)
        assertTrue(p.b.media.download(got.attachment().ref!!).toString(), runCatching { p.b.files.get(got.attachment().ref!!.path) }.isSuccess)
        p.b.page(p.c, "no longer offered for download") { it.single().attachment().transfer == TransferState.Ready }
        p.a.page(p.c, "never offered to its sender") { it.single().attachment().transfer == TransferState.Ready }
        p.b.say(p.c, "thanks", replyTo = got.id)
        assertEquals("Report 2026.pdf", p.a.page(p.c, "the reply names it") { it.size == 2 }.first().replyTo!!.text)
    }

    @Test
    fun aDeliveredPhotoLeavesTheServerButStaysOnThePhone() = runBlocking {
        val p = pair()
        val photo = bigPhoto()
        assertTrue(p.a.sendFile(p.c, photo, MessageKind.IMAGE) is AppResult.Success)
        val got = p.b.page(p.c, "arrives") { it.size == 1 && it.single().attachment().ref != null }.single()
        val ref = got.attachment().ref!!
        val objectPath = ref.path.substringAfter('/')
        assertTrue("on R2 until b has it", p.b.r2.open(objectPath) is R2Files.Opened.Url)

        val kept = p.b.files.get(ref.path)
        assertTrue(kept.length() > 0)
        // b's only phone has it: the server lets its copy go.
        withTimeout(20_000) { while (p.b.r2.open(objectPath) != R2Files.Opened.Gone) delay(500) }
        assertEquals(R2Files.Opened.Gone, p.a.r2.open(objectPath))
        // Still on b's phone, and still shown as ready.
        assertEquals(kept.readBytes().size, p.b.files.get(ref.path).readBytes().size)
        p.b.page(p.c, "still ready") { it.single().attachment().transfer == TransferState.Ready }
        Unit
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
            d.page(p.c, "the quote is gone") { l -> l.firstOrNull { it.text == "what was that?" }?.replyTo?.text == "" }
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
        // Blocking ended the friendship; they add each other again.
        assertEquals(AppResult.Success(false), p.b.friends.add(p.idA))
        assertEquals(AppResult.Success(true), p.a.friends.add(p.idB))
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
        // Its keys first: an edit only reaches phones that existed when it was made.
        withTimeout(20_000) { while (fresh.e2e.device() == null) delay(200) }
        val page = withTimeout(20_000) { fresh.messages.observe(p.c).first { it.messages.size == 50 } }
        assertTrue(page.hasMore)
        // Changed before its page has been loaded.
        assertEquals(done, p.a.messages.edit(p.c, first, "number 1 edited"))
        delay(2_000)
        // Caught up with the edit before that page is loaded, as a phone with the app open would be.
        fresh.engine.refresh()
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

    private fun temp(name: String, bytes: ByteArray) = File(context.cacheDir, name).apply { writeBytes(bytes) }

    /** A large, detailed photo with a location in it. */
    private fun bigPhoto(): File {
        val bitmap = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        val random = java.util.Random(1)
        val row = IntArray(4000)
        for (y in 0 until 3000) {
            for (x in row.indices) row[x] = (0xFF shl 24) or ((x / 16) shl 16) or ((y / 12) shl 8) or random.nextInt(60)
            bitmap.setPixels(row, 0, 4000, 0, y, 4000, 1)
        }
        val file = File(context.cacheDir, "IMG ${UUID.randomUUID()}.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 97, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "27/1,42/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        return file
    }

    /** A heavy 1080p video made on this device. */
    private suspend fun bigVideo(): File {
        val picture = bigPhoto()
        val out = File(context.cacheDir, "VID ${UUID.randomUUID()}.mp4")
        kotlinx.coroutines.withContext(Dispatchers.Main) {
            kotlinx.coroutines.suspendCancellableCoroutine { waiting ->
                val item = EditedMediaItem.Builder(
                    MediaItem.Builder().setUri(Uri.fromFile(picture)).setImageDurationMs(3000).build(),
                ).setFrameRate(30).setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(1920, 1080, 0)))).build()
                Transformer.Builder(context).setVideoMimeType("video/avc").setEncoderFactory(
                    DefaultEncoderFactory.Builder(context)
                        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(20_000_000).build()).build(),
                ).addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) = waiting.resumeWith(Result.success(Unit))
                    override fun onError(composition: Composition, result: ExportResult, exception: ExportException) =
                        waiting.resumeWith(Result.failure(exception))
                }).build().start(item, out.path)
            }
        }
        return out
    }

    private suspend fun Device.sendFile(c: ConversationId, file: File, kind: MessageKind, caption: String = "", hd: Boolean = false) =
        messages.sendMedia(c, listOf(OutgoingMedia(Uri.fromFile(file), kind, caption, hd)), null)

    private fun Message.attachment() = when (val c = content) {
        is MessageContent.Image -> c.media
        is MessageContent.Video -> c.media
        is MessageContent.File -> c.media
        else -> throw AssertionError("not media: $c")
    }

    private suspend fun Device.bytes(a: Attachment): ByteArray = files.get(a.ref!!.path).readBytes()

    @Test
    fun photosAreCompressedAndDocumentsAreNot() = runBlocking {
        val p = pair()
        val photo = bigPhoto()
        assertTrue(p.a.sendFile(p.c, photo, MessageKind.IMAGE, "view") is AppResult.Success)
        val got = p.b.page(p.c, "photo arrives") { it.size == 1 && it[0].content is MessageContent.Image }.single()
        assertEquals("view", (got.content as MessageContent.Image).caption)
        val sent = p.b.bytes(got.attachment())
        Log.i("MediaTest", "photo ${photo.length()} -> ${sent.size}")
        assertTrue("compressed: ${photo.length()} -> ${sent.size}", sent.size < photo.length() / 3)
        val file = temp("got.jpg", sent)
        val seen = BitmapFactory.decodeFile(file.path)
        assertEquals("turned upright and fitted", 1200 to 1600, seen.width to seen.height)
        assertEquals(1200 to 1600, got.attachment().width to got.attachment().height)
        assertNull("the location is removed", ExifInterface(file.path).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        val thumb = p.b.files.get(got.attachment().thumbnail!!.path)
        assertTrue("thumbnail ${thumb.length()}", thumb.length() < 60_000)

        assertTrue(p.a.sendFile(p.c, photo, MessageKind.FILE) is AppResult.Success)
        val document = p.b.page(p.c, "document arrives") { it.size == 2 && it[0].content is MessageContent.File }.first().attachment()
        assertEquals(photo.name, document.fileName)
        assertArrayEquals("a document is not changed", photo.readBytes(), p.b.bytes(document))
        p.a.page(p.c, "sender sees it sent") { l -> l.all { it.status!! >= MessageStatus.SENT && it.attachment().transfer == TransferState.Ready } }
        assertEquals(1, p.b.messages.observeGallery(p.c).first { it.isNotEmpty() }.size)

        assertTrue(p.a.sendFile(p.c, photo, MessageKind.IMAGE, hd = true) is AppResult.Success)
        val sharp = p.b.page(p.c, "HD photo arrives") { it.size == 3 && it[0].content is MessageContent.Image }.first().attachment()
        assertTrue(sharp.hd)
        assertFalse(got.attachment().hd)
        assertEquals("all its detail", 3000 to 4000, sharp.width to sharp.height)
        assertTrue("sharper and larger", p.b.bytes(sharp).size > sent.size * 3)
        assertEquals(done, p.b.media.saveToDevice(document.ref!!, "../../saved.jpg"))
    }

    @Test
    fun videosAreCompressedAndDocumentsAreNot() = runBlocking {
        val p = pair()
        val video = bigVideo()
        assertTrue(p.a.sendFile(p.c, video, MessageKind.VIDEO) is AppResult.Success)
        val got = p.b.page(p.c, "video arrives") { it.size == 1 && it[0].content is MessageContent.Video }.single().attachment()
        val sent = p.b.bytes(got)
        Log.i("MediaTest", "video ${video.length()} -> ${sent.size}, ${got.width}x${got.height}, ${got.durationMs} ms")
        assertTrue("compressed: ${video.length()} -> ${sent.size}", sent.size < video.length())
        assertEquals(720, minOf(got.width!!, got.height!!))
        assertTrue("length kept: ${got.durationMs}", got.durationMs!! in 2_500..3_500)
        assertTrue(got.thumbnail != null)

        assertTrue(p.a.sendFile(p.c, video, MessageKind.VIDEO, hd = true) is AppResult.Success)
        val sharp = p.b.page(p.c, "HD video arrives") { it.size == 2 && it[0].content is MessageContent.Video }.first().attachment()
        assertEquals(1080, minOf(sharp.width!!, sharp.height!!))
        assertTrue(sharp.hd)

        assertTrue(p.a.sendFile(p.c, video, MessageKind.FILE) is AppResult.Success)
        val document = p.b.page(p.c, "document arrives") { it.size == 3 && it[0].content is MessageContent.File }.first().attachment()
        assertArrayEquals("a document is not changed", video.readBytes(), p.b.bytes(document))
    }

    @Test
    fun mediaIsForwardedAndUnsent() = runBlocking {
        val p = pair()
        p.a.sendFile(p.c, bigPhoto(), MessageKind.IMAGE, "first")
        val first = p.b.page(p.c, "arrives") { it.size == 1 && it[0].content is MessageContent.Image }.single()
        val original = p.b.bytes(first.attachment())
        assertEquals(done, p.b.messages.forward(p.c, first.id, listOf(p.c)))
        val copy = p.a.page(p.c, "forward arrives") { it.size == 2 && it[0].forwarded }.first()
        assertArrayEquals("not compressed twice", original, p.a.bytes(copy.attachment()))
        assertEquals("first", (copy.content as MessageContent.Image).caption)

        val path = first.attachment().ref!!.path
        val thumb = first.attachment().thumbnail!!.path
        p.b.files.get(thumb)
        assertTrue(p.b.files.kept(path) != null)
        assertEquals(done, p.a.messages.deleteForEveryone(p.c, first.id))
        p.b.page(p.c, "unsent") { l -> l.any { it.id == first.id && it.content == MessageContent.Deleted } }
        assertNull("removed from the other phone", p.b.files.kept(path))
        assertNull(p.b.files.kept(thumb))
        assertTrue("and refused by the server", p.b.media.download(first.attachment().ref!!) is AppResult.Failure)
        assertArrayEquals("the forwarded copy stays", original, p.b.bytes(p.b.page(p.c, "still there") { it[0].attachment().ref != null }.first().attachment()))
    }

    @Test
    fun mediaQueuedOfflineIsSentLater() = runBlocking {
        val p = pair()
        p.a.inbox("the chat is on this phone") { it.isNotEmpty() }
        p.a.close()
        val offline = Device(p.a.installation, address = "http://127.0.0.1:9")
        offline.ready()
        val photo = bigPhoto()
        assertTrue(offline.sendFile(p.c, photo, MessageKind.IMAGE) is AppResult.Success)
        photo.delete() // Access to what was picked is often temporary.
        assertEquals(MessageStatus.SENDING, offline.page(p.c, "shown at once") { it.size == 1 }.single().status)
        delay(2_500)
        offline.close()
        Device(p.a.installation).ready()
        p.b.page(p.c, "arrives once") { it.size == 1 && it[0].content is MessageContent.Image }
        delay(1_500)
        assertEquals(1, p.b.page(p.c, "no duplicates") { true }.size)
    }

    @Test
    fun viewOnceIsOpenedOnceAndLeavesNothing() = runBlocking {
        val p = pair()
        val sent = p.a.messages.sendMedia(p.c, listOf(OutgoingMedia(Uri.fromFile(bigPhoto()), MessageKind.IMAGE, "secret", once = true)), null)
        assertTrue(sent is AppResult.Success)
        val got = p.b.page(p.c, "arrives") { it.size == 1 && it[0].content is MessageContent.Image }.single()
        assertTrue(got.attachment().once && !got.attachment().opened)
        assertNull("no way around opening it", got.attachment().ref ?: got.attachment().thumbnail)
        assertEquals(MessageKind.VIEW_ONCE, p.b.inbox("the list says only that") { it.single().lastMessage != null }.single().lastMessage!!.kind)
        p.a.page(p.c, "sent") { it.single().status!! >= MessageStatus.SENT }
        assertTrue("its sender cannot open it", p.a.messages.openOnce(p.c, got.id) is AppResult.Failure)
        assertTrue(p.b.messages.observeGallery(p.c).first().isEmpty())
        assertEquals(fail(AppError.PermissionDenied), p.b.messages.forward(p.c, got.id, listOf(p.c)))

        val opened = (p.b.messages.openOnce(p.c, got.id) as AppResult.Success).value
        assertFalse(opened.video)
        assertEquals(1600, BitmapFactory.decodeFile(opened.file.path).let { maxOf(it.width, it.height) })
        val path = opened.file.path!!
        p.b.messages.closeOnce(opened)
        assertFalse("nothing is left on the phone", File(path).exists())
        assertTrue("not a second time", p.b.messages.openOnce(p.c, got.id) is AppResult.Failure)
        for (d in listOf(p.a, p.b)) {
            val seen = d.page(p.c, "both see it was opened") { it.single().attachment().opened }.single()
            assertEquals("", (seen.content as MessageContent.Image).caption)
        }
    }

    @Test
    fun stickersKeepTheirShape() = runBlocking {
        val p = pair()
        val stickers = DeviceStickers(context, p.a.files, MediaPreparer(context))
        val emoji = (stickers.fromEmoji("🎉") as AppResult.Success).value
        assertTrue(p.a.messages.sendMedia(p.c, listOf(OutgoingMedia(emoji, MessageKind.IMAGE, sticker = true)), null) is AppResult.Success)
        val got = p.b.page(p.c, "arrives") { it.size == 1 && it[0].content is MessageContent.Image }.single().attachment()
        assertTrue(got.sticker)
        val picture = BitmapFactory.decodeFile(p.b.files.get(got.ref!!.path).path)
        assertEquals(512 to 512, picture.width to picture.height)
        assertEquals("still see-through", 0, android.graphics.Color.alpha(picture.getPixel(2, 2)))
        assertEquals(MessageKind.STICKER, p.b.inbox("listed as one") { it.single().lastMessage != null }.single().lastMessage!!.kind)

        val before = stickers.observe().first().size
        val own = (stickers.fromPhoto(Uri.fromFile(bigPhoto())) as AppResult.Success).value
        assertEquals(before + 1, stickers.observe().first().size)
        val cut = BitmapFactory.decodeFile(own.path)
        assertEquals(512 to 512, cut.width to cut.height)
        assertEquals("round corners", 0, android.graphics.Color.alpha(cut.getPixel(70, 2)))
        assertTrue(File(own.path!!).length() < 400_000)
        assertTrue(stickers.fromPhoto(Uri.fromFile(temp("no.txt", "x".toByteArray()))) is AppResult.Failure)
        stickers.remove(Uri.fromFile(temp("keep.txt", "x".toByteArray())))
        assertTrue("removes only stickers", File(context.cacheDir, "keep.txt").exists())
        stickers.remove(own)
        assertEquals(before, stickers.observe().first().size)
    }

    /** The sign-in must be renewed over the network, which is slow or gone. */
    @Test
    fun opensAtOnceWhileTheSignInIsRenewed() = runBlocking {
        val p = pair()
        p.a.say(p.c, "already here")
        p.b.page(p.c, "arrives") { it.size == 1 }
        p.b.close()
        p.b.installation.store.expireSession()
        for (address in listOf("http://10.255.255.1:9", url)) {
            val d = Device(p.b.installation, address = address)
            val started = System.currentTimeMillis()
            d.ready()
            assertEquals(listOf("already here"), d.page(p.c, "history shows") { it.isNotEmpty() }.texts())
            val took = System.currentTimeMillis() - started
            assertTrue("took $took ms", took < 2_000)
            if (address == url) {
                p.a.say(p.c, "while away")
                d.page(p.c, "then it catches up") { it.size == 2 }
                d.say(p.c, "and sends")
                p.a.page(p.c, "sent") { it.size == 3 }
            }
            d.close()
            p.b.installation.store.expireSession()
        }
    }

    /** What a push does in an app that was closed. */
    @Test
    fun aPushConfirmsDeliveryWithoutOpeningTheApp() = runBlocking {
        val p = pair()
        p.b.close()
        p.b.installation.store.expireSession()
        val id = p.a.say(p.c, "are you there?")
        p.a.page(p.c, "sent") { it.single().status == MessageStatus.SENT }
        val woken = Device(p.b.installation)
        woken.visible.value = false
        woken.ready()
        val seq = p.a.database.chats().message(id.value)!!.seq!!
        woken.engine.delivered(p.c.value, seq)
        p.a.page(p.c, "delivered") { it.single().status == MessageStatus.DELIVERED }
        assertEquals("but not online", true, withTimeout(10_000) { p.a.presence.observe(p.idB).first { it !is Presence.Online } } !is Presence.Online)
    }

    @Test
    fun onlineOnlyWhileTheAppIsOpen() = runBlocking {
        val p = pair()
        withTimeout(30_000) { p.a.presence.observe(p.idB).first { it is Presence.Online } }
        p.b.visible.value = false
        withTimeout(20_000) { p.a.presence.observe(p.idB).first { it !is Presence.Online } }
        p.b.visible.value = true
        withTimeout(30_000) { p.a.presence.observe(p.idB).first { it is Presence.Online } }
        p.b.close() // Swiped away.
        withTimeout(60_000) { p.a.presence.observe(p.idB).first { it is Presence.LastSeen } }
        Unit
    }

    @Test
    fun severalPhotosShowAtOnceAndArriveInOrder() = runBlocking {
        val p = pair()
        val photos = List(3) { bigPhoto() }
        val sending = async {
            p.a.messages.sendMedia(p.c, photos.mapIndexed { i, f -> OutgoingMedia(Uri.fromFile(f), MessageKind.IMAGE, "n$i") }, null)
        }
        val started = System.currentTimeMillis()
        val shown = p.a.page(p.c, "all three are in the chat") { it.size == 3 }
        assertTrue("took ${System.currentTimeMillis() - started} ms", System.currentTimeMillis() - started < 1_500)
        assertTrue(shown.all { it.attachment().localPreview != null || it.status!! >= MessageStatus.SENT })
        assertTrue(sending.await() is AppResult.Success)
        val got = p.b.page(p.c, "all arrive") { it.size == 3 && it.all { m -> m.content is MessageContent.Image } }
        assertEquals(listOf("n2", "n1", "n0"), got.map { (it.content as MessageContent.Image).caption })
    }

    @Test
    fun viewOnceIsFetchedBeforeItIsOpened() = runBlocking {
        val p = pair()
        p.a.messages.sendMedia(p.c, listOf(OutgoingMedia(Uri.fromFile(bigPhoto()), MessageKind.IMAGE, once = true)), null)
        val got = p.b.page(p.c, "arrives") { it.size == 1 && it[0].content is MessageContent.Image }.single()
        val path = MediaOutbox.BUCKET + "/" + mediaJson.decodeFromString(MediaInfo.serializer(), p.b.database.chats().message(got.id.value)!!.media!!).path
        withTimeout(10_000) { while (p.b.files.kept(path) == null) delay(50) }
        val started = System.currentTimeMillis()
        val opened = (p.b.messages.openOnce(p.c, got.id) as AppResult.Success).value
        assertTrue("opening took ${System.currentTimeMillis() - started} ms", System.currentTimeMillis() - started < 1_500)
        assertNull("and the copy fetched ahead is gone", p.b.files.kept(path))
        p.b.messages.closeOnce(opened)
        assertNull("nothing was fetched on the sender's phone", p.a.files.kept(path))
    }

    @Test
    fun voiceIsRecordedSentAndPlayed() = runBlocking {
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.RECORD_AUDIO)
        val p = pair()
        val recorder = DeviceVoiceRecorder(context, p.a.scope)
        assertTrue(recorder.start() is AppResult.Success)
        delay(1_600)
        val recording = (recorder.stop() as AppResult.Success).value
        assertTrue("${recording.durationMs} ms", recording.durationMs >= 1_500)
        assertEquals(48, recording.waveform.size)
        assertTrue(p.a.messages.sendVoice(p.c, recording, null) is AppResult.Success)
        val got = p.b.page(p.c, "arrives") { (it.singleOrNull()?.content as? MessageContent.Voice)?.media?.ref != null }.single()
        val voice = got.content as MessageContent.Voice
        assertEquals(recording.waveform, voice.waveform)
        assertTrue("${voice.media.durationMs}", (voice.media.durationMs ?: 0) >= 1_500)
        assertEquals("Voice message", p.b.inbox("the list says what it is") { it.single().lastMessage != null }.single().lastMessage!!.let {
            if (it.kind == MessageKind.VOICE) "Voice message" else it.kind.name
        })
        val player = DeviceVoicePlayer(context, p.b.files, p.b.scope)
        player.play(got.id, voice.media.ref!!)
        // A test runs in the background, where Android gives no sound, so this checks it is ready to play.
        val ready = withTimeoutOrNull(15_000) { player.state.first { it.messageId == got.id && it.durationMs >= 1_500 && !it.buffering } }
        assertNotNull("player: ${player.state.value}", ready)
        assertNull(player.state.value.error)
        player.stop()
        // A tap is not a message.
        assertTrue(recorder.start() is AppResult.Success)
        assertTrue(recorder.stop() is AppResult.Failure)
    }

    @Test
    fun disappearingMessagesAndVoiceOnce() = runBlocking {
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.RECORD_AUDIO)
        val p = pair()
        assertEquals(done, p.a.chats.setDisappearing(p.c, 604_800))
        p.b.inbox("both see the setting") { it.singleOrNull()?.disappearSeconds == 604_800 }
        val notice = p.b.page(p.c, "the chat says so") { it.any { m -> m.content is MessageContent.System } }
            .first { it.content is MessageContent.System }.content as MessageContent.System
        assertTrue(notice.text, notice.text.contains("7 days"))
        val id = p.a.say(p.c, "goes in a week")
        val stamped = withTimeout(10_000) { while (p.a.database.chats().message(id.value)?.expiresAt == null) delay(100); p.a.database.chats().message(id.value)!! }
        assertTrue("expires ${stamped.expiresAt}", stamped.expiresAt != null && stamped.expiresAt!! > System.currentTimeMillis() + 6 * 86_400_000L)
        assertEquals(done, p.b.chats.setDisappearing(p.c, null))
        p.a.inbox("turned off") { it.single().disappearSeconds == null }

        val recorder = DeviceVoiceRecorder(context, p.a.scope)
        assertTrue(recorder.start() is AppResult.Success)
        delay(900)
        recorder.pause()
        val paused = recorder.state.value as RecorderState.Recording
        assertTrue(paused.paused)
        delay(1_000)
        assertEquals("paused time is not counted", paused.elapsedMs, (recorder.state.value as RecorderState.Recording).elapsedMs)
        recorder.resume()
        delay(900)
        val recording = (recorder.stop() as AppResult.Success).value
        assertTrue("${recording.durationMs}", recording.durationMs in 1_600..2_600)
        assertTrue(p.a.messages.sendVoice(p.c, recording, null, once = true) is AppResult.Success)
        val got = p.b.page(p.c, "arrives") { l -> l.any { (it.content as? MessageContent.Voice)?.media?.once == true && it.status == null } }
            .first { it.content is MessageContent.Voice }
        val opened = (p.b.messages.openOnce(p.c, got.id) as AppResult.Success).value
        assertTrue(opened.voice)
        assertTrue(java.io.File(opened.file.path!!).length() > 0)
        p.b.messages.closeOnce(opened)
        assertTrue(p.b.messages.openOnce(p.c, got.id) is AppResult.Failure)
    }

    /** Both phones show the same code; a scan matches; a new phone on the other side is a change and ends "verified". */
    @Test
    fun safetyNumbersAndKeyChanges() = runBlocking {
        val p = pair()
        for (d in listOf(p.a, p.b)) withTimeout(20_000) { while (d.e2e.device() == null) { d.engine.nudge(); delay(300) } }
        val onA = (p.a.safety.number(p.idB) as AppResult.Success).value!!
        val onB = (p.b.safety.number(p.idA) as AppResult.Success).value!!
        assertEquals("both phones show the same code", onA.digits, onB.digits)
        assertEquals(60, onA.digits.length)
        assertFalse("the first code is simply trusted", p.a.safety.state(p.idB).first().changed)
        assertEquals(AppResult.Success(true), p.a.safety.matches(p.idB, onB.qr))
        assertEquals(AppResult.Success(null), p.a.safety.matches(p.idB, "relay://add/someone"))
        assertEquals(done, p.a.safety.setVerified(p.idB, true))
        assertTrue(p.a.safety.state(p.idB).first().verified)
        p.a.safety.check(p.idB)
        assertFalse("nothing changed", p.a.safety.state(p.idB).first().changed)

        // b signs in on a new phone: a's chat says the code changed, and it is no longer verified.
        val newPhone = Device()
        assertEquals(done, newPhone.auth.signIn(emails[p.idB]!!, PASSWORD))
        newPhone.ready()
        withTimeout(20_000) { while (newPhone.e2e.device() == null) { newPhone.engine.nudge(); delay(300) } }
        p.a.safety.check(p.idB)
        val after = p.a.safety.state(p.idB).first()
        assertTrue("a is told", after.changed)
        assertFalse("no longer verified", after.verified)
        val changed = (p.a.safety.number(p.idB) as AppResult.Success).value!!
        assertNotEquals(onA.digits, changed.digits)
        assertEquals("b's new phone shows the new code too", changed.digits, (newPhone.safety.number(p.idA) as AppResult.Success).value!!.digits)
        assertEquals("and b's old phone", changed.digits, (p.b.safety.number(p.idA) as AppResult.Success).value!!.digits)
        p.a.safety.dismissChange(p.idB)
        assertFalse(p.a.safety.state(p.idB).first().changed)
    }

    /** A call's key, locked with the chat's Signal sessions, opens only on the other person's phone. */
    @Test
    fun callKeysAndOlderPhones() = runBlocking {
        val p = pair()
        p.a.e2e.sending = true
        p.b.e2e.sending = true
        for (d in listOf(p.a, p.b)) withTimeout(20_000) { while (d.e2e.device() == null) { d.engine.nudge(); delay(300) } }
        withTimeout(20_000) { while (!p.a.e2e.sealsCalls(p.idB.value)) { p.b.engine.nudge(); delay(300) } }
        val key = ByteArray(32) { (it * 3).toByte() }
        val wrap = p.a.e2e.wrapCallKey(p.idB.value, key)!!
        assertArrayEquals(key, p.b.e2e.openCallKey(p.idA.value, wrap))
        assertNull("not for a's own phone", p.a.e2e.openCallKey(p.idB.value, wrap))
        assertNull("a changed copy won't open", p.b.e2e.openCallKey(p.idA.value, wrap.replace("\"d\":", "\"d\":1")))
        // Messages still open after the call used the same sessions.
        withTimeout(20_000) { while (!p.a.e2e.willEncrypt(p.c.value)) { p.a.engine.nudge(); delay(300) } }
        p.a.say(p.c, "after the call")
        p.b.page(p.c, "b opens it") { l -> l.any { (it.content as? MessageContent.Text)?.text == "after the call" } }
        // b's phone running an older app: calls go the old way, messages stay encrypted.
        com.talkora.core.data.e2e.E2eRemote(p.b.client, p.b.r2).setLevel(p.b.e2e.device()!!, 2)
        assertFalse(p.a.e2e.sealsCalls(p.idB.value))
        assertNull(p.a.e2e.wrapCallKey(p.idB.value, key))
        assertTrue("messages are still encrypted for it", p.a.e2e.willEncrypt(p.c.value))
    }

    @Test
    fun encryptedTextBetweenPhones() = runBlocking {
        val p = pair()
        p.a.e2e.sending = true
        p.b.e2e.sending = true
        // Keys are made at the first sync after signing in.
        for (d in listOf(p.a, p.b)) withTimeout(20_000) { while (d.e2e.device() == null) { d.engine.nudge(); delay(300) } }
        // And both have said they can read encrypted messages.
        withTimeout(20_000) { while (!p.a.e2e.willEncrypt(p.c.value) || !p.b.e2e.willEncrypt(p.c.value)) { p.a.engine.nudge(); p.b.engine.nudge(); delay(300) } }
        p.a.say(p.c, "only we can read this")
        val got = p.b.page(p.c, "b opens it") { l -> l.any { (it.content as? MessageContent.Text)?.text == "only we can read this" } }
        val id = got.first { (it.content as? MessageContent.Text)?.text == "only we can read this" }.id
        // The server has no readable copy.
        val onServer = p.b.remote.sync(p.c.value, 0, 100).first { it.id == id.value }
        assertEquals("encrypted", onServer.type)
        assertNull(onServer.text)
        assertEquals("only we can read this", p.b.inbox("the chat list shows it") { it.single().lastMessage?.text == "only we can read this" }.single().lastMessage!!.text)
        // A reply quotes it from the phone's own copy, and travels encrypted too.
        p.b.say(p.c, "and only you", replyTo = id)
        val reply = p.a.page(p.c, "a opens the reply") { l -> l.any { (it.content as? MessageContent.Text)?.text == "and only you" } }
            .first { (it.content as? MessageContent.Text)?.text == "and only you" }
        assertEquals("only we can read this", reply.replyTo?.text)
        assertTrue("b's own encrypted reply can be edited", p.b.page(p.c, "b has it") { l -> l.any { it.id == reply.id } }.first { it.id == reply.id }.canEdit)
        assertEquals(done, p.b.messages.edit(p.c, reply.id, "and only you, edited"))
        p.a.page(p.c, "the edit is opened on a") { l -> l.any { it.id == reply.id && (it.content as? MessageContent.Text)?.text == "and only you, edited" && it.edited } }
        assertEquals("encrypted", p.a.remote.sync(p.c.value, 0, 100).first { it.id == reply.id.value }.type)
        // Search runs on the phone, over what it opened.
        val found = (p.a.messages.search(p.c, "only you, ed") as AppResult.Success).value
        assertEquals(listOf(reply.id), found.map { it.id })
        // Scheduled: the server keeps only envelopes; this phone keeps the words.
        assertEquals(done, p.a.messages.schedule(p.c, "later, secretly", java.time.Instant.now().plusSeconds(3600)))
        val scheduled = (p.a.messages.scheduled(p.c) as AppResult.Success).value.single()
        assertEquals("later, secretly", scheduled.text)
        assertNull(p.a.remote.scheduled(p.c.value).single().body)
        // A's second phone was not there when these were sent: it asks, a's first phone (and b's) answer.
        val second = Device()
        second.e2e.sending = true
        assertEquals(done, second.auth.signIn(emails[p.idA]!!, PASSWORD))
        second.ready()
        withTimeout(20_000) { while (second.e2e.device() == null) { second.engine.nudge(); delay(300) } }
        val later = withTimeout(60_000) {
            var seen: List<Message> = emptyList()
            while (seen.count { it.content is MessageContent.Text } < 2) {
                p.a.engine.nudge(); p.b.engine.nudge(); second.engine.nudge()
                delay(1_000)
                seen = second.messages.observe(p.c).first().messages
            }
            seen
        }
        assertTrue(later.any { (it.content as? MessageContent.Text)?.text == "only we can read this" })
        assertTrue(later.any { (it.content as? MessageContent.Text)?.text == "and only you, edited" })
        // New messages reach both of a's phones at once.
        p.b.say(p.c, "to both your phones")
        p.a.page(p.c, "phone one") { l -> l.any { (it.content as? MessageContent.Text)?.text == "to both your phones" } }
        second.page(p.c, "phone two") { l -> l.any { (it.content as? MessageContent.Text)?.text == "to both your phones" } }
        // From the second phone: b and a's first phone both read it.
        second.say(p.c, "sent from my other phone")
        p.b.page(p.c, "b reads it") { l -> l.any { (it.content as? MessageContent.Text)?.text == "sent from my other phone" } }
        p.a.page(p.c, "so does my first phone") { l -> l.any { (it.content as? MessageContent.Text)?.text == "sent from my other phone" } }
        Unit
    }

    @Test
    fun encryptedFilesGifsAndPlaces() = runBlocking {
        val p = pair()
        p.a.e2e.sending = true
        p.b.e2e.sending = true
        for (d in listOf(p.a, p.b)) withTimeout(20_000) { while (d.e2e.device() == null) { d.engine.nudge(); delay(300) } }
        // And both have said they can read encrypted messages.
        withTimeout(20_000) { while (!p.a.e2e.willEncrypt(p.c.value) || !p.b.e2e.willEncrypt(p.c.value)) { p.a.engine.nudge(); p.b.engine.nudge(); delay(300) } }
        // A document comes back exactly as it was; the server holds only scrambled bytes of no known type.
        val original = ByteArray(300_000) { (it * 31 % 251).toByte() }
        assertTrue(p.a.sendFile(p.c, temp("notes.pdf", original), MessageKind.FILE) is AppResult.Success)
        val doc = p.b.page(p.c, "the document arrives") { l -> l.any { it.content is MessageContent.File } }.first { it.content is MessageContent.File }
        val ref = (doc.content as MessageContent.File).media.ref!!
        assertEquals("notes.pdf", (doc.content as MessageContent.File).media.fileName)
        // What R2 holds, read before b's phone has it (after that the server lets it go).
        val held = File(context.cacheDir, "held-${doc.id.value}")
        p.b.r2.fetch((p.b.r2.open(ref.path.substringAfter('/')) as R2Files.Opened.Url).url, held)
        val raw = held.readBytes()
        assertArrayEquals(original, p.b.files.get(ref.path).readBytes())
        assertFalse("the server copy is not the file", raw.contentEquals(original))
        assertTrue(raw.size >= original.size + 48)
        val onServer = p.b.remote.sync(p.c.value, 0, 100).first { it.id == doc.id.value }
        assertEquals("encrypted", onServer.type)
        assertFalse("no name, size or type on the server", onServer.media.toString().contains("notes") || onServer.media.toString().contains("mime"))
        // A photo with its caption and thumbnail.
        assertTrue(p.a.sendFile(p.c, bigPhoto(), MessageKind.IMAGE, "sunset") is AppResult.Success)
        val photo = p.b.page(p.c, "the photo arrives") { l -> l.any { it.content is MessageContent.Image } }.first { it.content is MessageContent.Image }
        assertEquals("sunset", (photo.content as MessageContent.Image).caption)
        assertEquals(1600, BitmapFactory.decodeFile(p.b.files.get((photo.content as MessageContent.Image).media.ref!!.path).path).let { maxOf(it.width, it.height) })
        // View once, end to end.
        assertTrue(p.a.messages.sendMedia(p.c, listOf(OutgoingMedia(Uri.fromFile(bigPhoto()), MessageKind.IMAGE, "once only", once = true)), null) is AppResult.Success)
        val once = p.b.page(p.c, "the view-once photo arrives") { l -> l.any { (it.content as? MessageContent.Image)?.media?.once == true } }.first { (it.content as? MessageContent.Image)?.media?.once == true }
        val opened = (p.b.messages.openOnce(p.c, once.id) as AppResult.Success).value
        assertEquals(1600, BitmapFactory.decodeFile(opened.file.path).let { maxOf(it.width, it.height) })
        p.b.messages.closeOnce(opened)
        assertTrue("not a second time", p.b.messages.openOnce(p.c, once.id) is AppResult.Failure)
        p.a.page(p.c, "the sender sees it was opened") { l -> l.any { it.id == once.id && (it.content as? MessageContent.Image)?.media?.opened == true } }
        // A GIF and a place.
        assertTrue(p.a.messages.sendGif(p.c, com.talkora.core.contracts.Gif(com.talkora.core.contracts.GifKind.GIF, "https://static.klipy.com/ii/e2e.webp", null, 200, 100, "e2e", "E2E")) is AppResult.Success)
        assertTrue(p.a.messages.sendLocation(p.c, com.talkora.core.contracts.Place(27.7, 85.3, 10, "Patan")) is AppResult.Success)
        val later = p.b.page(p.c, "both arrive") { l -> l.any { it.content is MessageContent.Gif } && l.any { it.content is MessageContent.Location } }
        assertEquals("https://static.klipy.com/ii/e2e.webp", (later.first { it.content is MessageContent.Gif }.content as MessageContent.Gif).gif.url)
        assertEquals("Patan", (later.first { it.content is MessageContent.Location }.content as MessageContent.Location).place.address)
        // Forwarded, it is encrypted again with a new key.
        assertEquals(done, p.b.messages.forward(p.c, photo.id, listOf(p.c)))
        val forwarded = p.a.page(p.c, "the forwarded photo arrives") { l -> l.any { it.forwarded && it.content is MessageContent.Image } }
            .first { it.forwarded && it.content is MessageContent.Image }
        assertEquals(1600, BitmapFactory.decodeFile(p.a.files.get((forwarded.content as MessageContent.Image).media.ref!!.path).path).let { maxOf(it.width, it.height) })
        // A link preview's picture is encrypted too.
        val picture = temp("preview.jpg", java.io.ByteArrayOutputStream().also {
            Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it)
        }.toByteArray())
        val link = "https://example.com/e2e"
        assertTrue(p.a.messages.sendText(p.c, "see $link", null,
            com.talkora.core.contracts.LinkPreview(link, "Encrypted page", null, "example.com", localImage = Uri.fromFile(picture))) is AppResult.Success)
        val shown = p.b.page(p.c, "the preview arrives") { l -> l.any { it.preview?.image != null } }.first { it.preview?.image != null }.preview!!
        assertEquals("Encrypted page", shown.title)
        assertEquals(64, BitmapFactory.decodeFile(p.b.files.get(shown.image!!.path).path).width)
        assertTrue(p.b.remote.sync(p.c.value, 0, 100).all { it.type == "encrypted" || it.type == "call" || it.type == "notice" })
    }

    @Test
    fun gifsStickersAndMemes() = runBlocking {
        val p = pair()
        val gif = com.talkora.core.contracts.Gif(
            com.talkora.core.contracts.GifKind.GIF, "https://static.klipy.com/ii/test/md.webp", "https://static.klipy.com/ii/test/md.gif",
            320, 180, "happy-dance", "Happy dance",
        )
        assertTrue(p.a.messages.sendGif(p.c, gif) is AppResult.Success)
        val got = p.b.page(p.c, "a GIF arrives") { l -> l.any { it.content is MessageContent.Gif } }.first { it.content is MessageContent.Gif }
        val shown = (got.content as MessageContent.Gif).gif
        assertEquals(gif.url, shown.url)
        assertEquals(gif.gifUrl, shown.gifUrl)
        assertEquals(320, shown.width)
        assertEquals("Happy dance", shown.title)
        assertEquals(MessageKind.GIF, p.b.inbox("listed as a GIF") { it.single().lastMessage?.kind == MessageKind.GIF }.single().lastMessage!!.kind)
        // Passed on, it is the same picture.
        assertEquals(done, p.b.messages.forward(p.c, got.id, listOf(p.c)))
        val passed = p.a.page(p.c, "the forwarded GIF arrives") { l -> l.count { it.content is MessageContent.Gif } >= 2 }
            .filter { it.content is MessageContent.Gif }
        assertTrue(passed.any { it.forwarded && (it.content as MessageContent.Gif).gif.url == gif.url })
        // A sticker is listed as a sticker; a meme by name.
        assertTrue(p.a.messages.sendGif(p.c, gif.copy(kind = com.talkora.core.contracts.GifKind.STICKER, url = "https://static.klipy.com/ii/s.webp")) is AppResult.Success)
        assertEquals(MessageKind.STICKER, p.b.inbox("listed as a sticker") { it.single().lastMessage?.kind == MessageKind.STICKER }.single().lastMessage!!.kind)
        assertTrue(p.a.messages.sendGif(p.c, gif.copy(kind = com.talkora.core.contracts.GifKind.MEME, url = "https://static.klipy.com/ii/m.webp", gifUrl = null)) is AppResult.Success)
        assertEquals("Meme", p.b.inbox("listed as a meme") { it.single().lastMessage?.text == "Meme" }.single().lastMessage!!.text)
        // Only KLIPY's addresses are taken.
        assertTrue(p.a.messages.sendGif(p.c, gif.copy(url = "https://evil.example.com/x.gif")) is AppResult.Failure)
    }

    @Test
    fun placesPreviewsInfoScheduleAndClear() = runBlocking {
        val p = pair()
        // A place.
        assertTrue(p.a.messages.sendLocation(p.c, com.talkora.core.contracts.Place(27.7172, 85.324, 15, "Thamel, Kathmandu")) is AppResult.Success)
        val place = (p.b.page(p.c, "a place arrives") { l -> l.any { it.content is MessageContent.Location } }
            .first { it.content is MessageContent.Location }.content as MessageContent.Location).place
        assertEquals("Thamel, Kathmandu", place.address)
        assertEquals(27.7172, place.latitude, 0.0001)
        // A link with its preview and picture.
        val picture = temp("preview.jpg", java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it)
        }.toByteArray())
        val link = "https://example.com/page"
        assertTrue(p.a.messages.sendText(p.c, "look at $link", null,
            com.talkora.core.contracts.LinkPreview(link, "Example page", "Words about it", "example.com", localImage = android.net.Uri.fromFile(picture))) is AppResult.Success)
        val shown = p.b.page(p.c, "the preview arrives") { l -> l.any { it.preview?.image != null } }.first { it.preview != null }.preview!!
        assertEquals("Example page", shown.title)
        assertTrue(runCatching { p.b.files.get(shown.image!!.path) }.isSuccess)
        // When it got there.
        val mine = p.a.page(p.c, "sent") { l -> l.size == 2 && l.all { it.status != MessageStatus.SENDING } }.first()
        p.b.messages.markRead(p.c, p.b.page(p.c, "both") { it.size == 2 }.first().id)
        val info = withTimeout(15_000) {
            var found = (p.a.messages.info(p.c, mine.id) as AppResult.Success).value
            while (found.readAt == null) { delay(300); found = (p.a.messages.info(p.c, mine.id) as AppResult.Success).value }
            found
        }
        assertNotNull(info.deliveredAt)
        // Scheduled for later, then cancelled.
        assertEquals(done, p.a.messages.schedule(p.c, "later on", java.time.Instant.now().plusSeconds(3600)))
        val waiting = (p.a.messages.scheduled(p.c) as AppResult.Success).value
        assertEquals(listOf("later on"), waiting.map { it.text })
        assertEquals(done, p.a.messages.cancelScheduled(p.c, waiting.single().id))
        assertTrue((p.a.messages.scheduled(p.c) as AppResult.Success).value.isEmpty())
        // Cleared for b only, then deleted, then back with a new message.
        assertEquals(done, p.b.chats.clear(p.c, remove = true))
        p.b.inbox("gone from the list") { it.isEmpty() }
        assertEquals(2, p.a.page(p.c, "a keeps it") { it.size == 2 }.size)
        p.a.say(p.c, "still there?")
        p.b.inbox("back with the new message") { it.size == 1 }
        assertEquals(listOf("still there?"), p.b.page(p.c, "only the new one") { it.size == 1 }.map { (it.content as MessageContent.Text).text })
    }

    @Test
    fun starsPinsAndSearch() = runBlocking {
        val p = pair()
        val id = p.a.say(p.c, "Meet at the Trail head")
        p.a.say(p.c, "something else")
        p.b.page(p.c, "arrives") { it.size == 2 }
        assertEquals(done, p.b.messages.star(p.c, id, true))
        p.b.page(p.c, "shown as starred") { l -> l.first { it.id == id }.starred }
        assertEquals(listOf(id), (p.b.messages.starred() as AppResult.Success).value.map { it.message.id })
        assertFalse("only mine", p.a.page(p.c, "sender") { it.size == 2 }.any { it.starred })
        assertEquals(done, p.a.messages.pin(p.c, id))
        p.b.inbox("pinned for both") { it.single().pinnedMessage == id }
        assertEquals(listOf(id), (p.b.messages.search(p.c, "TRAIL") as AppResult.Success).value.map { it.id })
        assertEquals(done, p.a.messages.deleteForEveryone(p.c, id))
        p.b.inbox("unsending unpins it") { it.single().pinnedMessage == null }
        // The chat list and the messages catch up separately: search reads the messages, so wait for the unsend there.
        p.b.page(p.c, "unsent here too") { l -> l.none { it.id == id && it.content != MessageContent.Deleted } }
        assertTrue((p.b.messages.search(p.c, "trail") as AppResult.Success).value.isEmpty())
    }

    @Test
    fun badFilesAreRefused() = runBlocking {
        val p = pair()
        assertTrue((p.a.sendFile(p.c, temp("note.txt", "hi".toByteArray()), MessageKind.IMAGE) as AppResult.Failure).error is AppError.UnsupportedType)
        val huge = File(context.cacheDir, "huge.bin").apply { java.io.RandomAccessFile(this, "rw").use { it.setLength(51L * 1024 * 1024) } }
        assertTrue((p.a.sendFile(p.c, huge, MessageKind.FILE) as AppResult.Failure).error is AppError.TooLarge)
        huge.delete()
        assertTrue(p.a.sendFile(p.c, temp("fake.jpg", "not a photo".toByteArray()), MessageKind.IMAGE) is AppResult.Success)
        assertEquals(MessageStatus.FAILED, p.a.page(p.c, "a broken photo fails") { it.single().status == MessageStatus.FAILED }.single().status)
    }

    /** Messages waiting on a phone survive the update that added media. */
    @Test
    fun oldDatabaseIsUpgraded() = runBlocking {
        val name = "test-${UUID.randomUUID()}.db"
        val sql = Room.databaseBuilder(context, LocalDatabase::class.java, name).build().let { db ->
            val found = mutableListOf<String>()
            db.openHelper.writableDatabase.query(
                "SELECT sql FROM sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'android%' AND name NOT LIKE 'sqlite%' AND name NOT LIKE 'room%'",
            ).use { while (it.moveToNext()) found += it.getString(0) }
            db.close()
            found.map {
                it.replace(", `media` TEXT, `localPath` TEXT", "")
                    .replace(", `accepted` INTEGER NOT NULL, `otherAccepted` INTEGER NOT NULL, `nickname` TEXT, `realName` TEXT NOT NULL, `pinnedMessageId` TEXT, `disappearSeconds` INTEGER", "")
                    .replace(", `starred` INTEGER NOT NULL, `expiresAt` INTEGER, `preview` TEXT", "")
                    .replace(", `encrypted` INTEGER NOT NULL, `e2eTries` INTEGER NOT NULL", "")
                    .replace(", `kind` TEXT NOT NULL, `members` TEXT, `admin` INTEGER NOT NULL, `hasLeft` INTEGER NOT NULL", "")
            }.filterNot { "e2e_" in it || "`restored`" in it || "`people`" in it }
        }
        assertTrue(sql.none { "localPath" in it || "nickname" in it })
        context.deleteDatabase(name)
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
            sql.forEach(old::execSQL)
            old.execSQL(
                "INSERT INTO messages (id, conversationId, changeSeq, type, text, forwarded, reactions, sentAt, edited, unsent, hidden, state) " +
                    "VALUES ('m', 'c', 0, 'text', 'waiting', 0, '{}', 1, 0, 0, 0, 1)",
            )
            old.version = 1
        }
        val db = Room.databaseBuilder(context, LocalDatabase::class.java, name).addMigrations(LocalDatabase.toVersion2, LocalDatabase.toVersion3, LocalDatabase.toVersion4, LocalDatabase.toVersion5, LocalDatabase.toVersion6, LocalDatabase.toVersion7, LocalDatabase.toVersion8, LocalDatabase.toVersion9, LocalDatabase.toVersion10, LocalDatabase.toVersion11, LocalDatabase.toVersion12, LocalDatabase.toVersion13).build()
        assertEquals("waiting", db.chats().message("m")!!.text)
        db.close()
        context.deleteDatabase(name)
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

    /** This phone's keys as the server lists them, once there are any. */
    private suspend fun Device.keysOnServer(who: UserId, what: String): List<com.talkora.core.data.e2e.DeviceCard> = try {
        withTimeout(30_000) {
            while (true) {
                engine.nudge()
                val mine = e2e.device()
                val listed = runCatching { com.talkora.core.data.e2e.E2eRemote(client, r2).devicesOf(listOf(who.value)) }.getOrDefault(emptyList())
                if (mine != null && listed.any { it.deviceId == mine && it.level >= com.talkora.core.data.e2e.E2e.LEVEL }) return@withTimeout listed
                delay(300)
            }
            @Suppress("UNREACHABLE_CODE") emptyList()
        }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("$what: this phone has no keys on the server")
    }

    @Test
    fun signingBackInMakesNewKeysStraightAway() = runBlocking {
        val phone = Device()
        val me = phone.join()
        phone.keysOnServer(me, "first sign-in")
        assertEquals(done, phone.auth.signOut())
        assertNull(phone.e2e.device())
        // The same app, still running: no restart in between.
        assertEquals(done, phone.auth.signIn(emails[me]!!, PASSWORD))
        phone.ready()
        phone.keysOnServer(me, "signed in again")
        Unit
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
