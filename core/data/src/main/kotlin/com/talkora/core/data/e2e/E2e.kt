package com.talkora.core.data.e2e

import android.util.Base64
import java.io.File
import java.io.IOException
import com.talkora.core.data.LocalDatabase
import com.talkora.core.data.MessageRow
import com.talkora.core.data.ServerCodeException
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.signal.libsignal.protocol.DuplicateMessageException
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidMessageException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.kem.KEMPublicKey
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.message.SignalMessage
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import org.signal.libsignal.protocol.util.KeyHelper

/**
 * End-to-end encryption with the Signal protocol. Each phone has its own keys; a message is encrypted separately for
 * every phone of the other person and for the sender's own other phones. Only those phones can read it.
 */
internal class E2e(
    private val database: LocalDatabase,
    private val remote: E2eRemote,
    /** The same for every registration from this phone, so the server can replace this phone's earlier device. */
    private val install: () -> String? = { null },
) {
    private val dao = database.e2e()
    private val chats = database.chats()
    private val lock = Mutex()
    private var store: SignalStore? = null

    /**
     * Whether new messages go out encrypted. They do, to any chat whose phones all understand it ([LEVEL]); to the
     * rest they go the old way until those phones are updated.
     */
    @Volatile var sending = true

    /**
     * Who has which phones, kept for a short while so each message costs one trip to the server instead of three.
     * The server still checks every send against the real list and answers devices_changed when it moved on; the
     * list is then read again and the message goes once more.
     */
    private val deviceCache = java.util.concurrent.ConcurrentHashMap<List<String>, Pair<Long, List<DeviceCard>>>()

    private suspend fun devicesFor(people: List<String>): List<DeviceCard> {
        val key = people.distinct().sorted()
        val now = System.currentTimeMillis()
        deviceCache[key]?.takeIf { now - it.first in 0 until DEVICES_FOR_MS }?.let { return it.second }
        return remote.devicesOf(people).also { deviceCache[key] = now to it }
    }

    /** This phone's number on the server, once it has keys there. */
    suspend fun device(): Int? = io { dao.local()?.deviceId }

    /** Makes keys the first time, keeps one-time keys topped up, and replaces the signed key weekly. */
    suspend fun ensure(me: String) = lock.withLock {
        io {
            val local = dao.local()?.takeIf { it.userId == me && runCatching { Sealer.open(it.identity) }.isSuccess }
            if (local == null) register(me) else refill(local, me)
            dao.local()?.let { if (levelSent != it.deviceId) { remote.setLevel(it.deviceId, LEVEL); levelSent = it.deviceId } }
        }
    }

    @Volatile private var levelSent: Int? = null

    /** Asks to resend stop until then after the server says too many were made. */
    @Volatile private var asksPausedUntil = 0L

    private fun storeFor(local: E2eLocalRow): SignalStore? {
        store?.let { return it }
        if (runCatching { Sealer.open(local.identity) }.isFailure) return null
        return SignalStore(dao, local).also { store = it }
    }

    private suspend fun register(me: String) {
        wipeKeys()
        val identity = IdentityKeyPair.generate()
        val registration = KeyHelper.generateRegistrationId(false)
        val now = System.currentTimeMillis()
        val signed = signedKey(identity, 1, now)
        val last = kyberKey(identity, 1, now)
        val device = remote.register(
            registration, b64(identity.publicKey.serialize()),
            signed.id, b64(signed.keyPair.publicKey.serialize()), b64(signed.signature),
            last.id, b64(last.keyPair.publicKey.serialize()), b64(last.signature),
            runCatching { install() }.getOrNull(),
        )
        val local = E2eLocalRow(userId = me, deviceId = device, registrationId = registration, identity = Sealer.seal(identity.serialize()), signedRotatedAt = now)
        dao.putRecord(E2eRecordRow(SignalStore.SIGNED, signed.id, Sealer.seal(signed.serialize())))
        dao.putRecord(E2eRecordRow(SignalStore.KYBER_LAST, last.id, Sealer.seal(last.serialize())))
        dao.putLocal(local)
        store = SignalStore(dao, local)
        upload(local, identity, ec = true, kyber = true)
    }

    private suspend fun refill(local: E2eLocalRow, me: String) {
        val counts = try {
            remote.counts(local.deviceId)
        } catch (e: RestException) {
            // The server forgot this phone (unused for a month, or the account was signed out elsewhere).
            if (e.message.orEmpty().contains("unknown_device")) return register(me) else throw e
        }
        val identity = IdentityKeyPair(Sealer.open(local.identity))
        if (store == null) store = SignalStore(dao, local)
        if (counts.ec < LOW || counts.kyber < LOW) upload(local, identity, ec = counts.ec < LOW, kyber = counts.kyber < LOW)
        val now = System.currentTimeMillis()
        if (now - local.signedRotatedAt > WEEK) {
            val signed = signedKey(identity, (dao.maxId(SignalStore.SIGNED) ?: 0) + 1, now)
            val last = kyberKey(identity, (maxOf(dao.maxId(SignalStore.KYBER_LAST) ?: 0, dao.maxId(SignalStore.KYBER) ?: 0)) + 1, now)
            remote.rotate(local.deviceId, signed.id, b64(signed.keyPair.publicKey.serialize()), b64(signed.signature),
                last.id, b64(last.keyPair.publicKey.serialize()), b64(last.signature))
            dao.putRecord(E2eRecordRow(SignalStore.SIGNED, signed.id, Sealer.seal(signed.serialize())))
            dao.putRecord(E2eRecordRow(SignalStore.KYBER_LAST, last.id, Sealer.seal(last.serialize())))
            // Old ones stay a month: messages started with them may still be on the way.
            dao.records(SignalStore.SIGNED).map { SignedPreKeyRecord(Sealer.open(it.record)) }
                .filter { now - it.timestamp > MONTH }.forEach { dao.removeRecord(SignalStore.SIGNED, it.id) }
            dao.records(SignalStore.KYBER_LAST).mapNotNull { runCatching { KyberPreKeyRecord(Sealer.open(it.record)) }.getOrNull() }
                .filter { it.id != last.id && now - it.timestamp > MONTH }
                .forEach { dao.removeRecord(SignalStore.KYBER_LAST, it.id) }
            dao.putLocal(local.copy(signedRotatedAt = now))
            store = SignalStore(dao, dao.local()!!)
        }
    }

    private suspend fun upload(local: E2eLocalRow, identity: IdentityKeyPair, ec: Boolean, kyber: Boolean) {
        val now = System.currentTimeMillis()
        val ecKeys = if (!ec) emptyList() else {
            val first = (dao.maxId(SignalStore.PRE) ?: 0) + 1
            (first until first + BATCH).map { PreKeyRecord(it, ECKeyPair.generate()) }
        }
        val kyberKeys = if (!kyber) emptyList() else {
            val first = maxOf(dao.maxId(SignalStore.KYBER) ?: 0, dao.maxId(SignalStore.KYBER_LAST) ?: 0) + 1
            (first until first + BATCH).map { kyberKey(identity, it, now) }
        }
        // Kept here first: a session may be started with them as soon as the server has them.
        dao.putRecords(ecKeys.map { E2eRecordRow(SignalStore.PRE, it.id, Sealer.seal(it.serialize())) })
        dao.putRecords(kyberKeys.map { E2eRecordRow(SignalStore.KYBER, it.id, Sealer.seal(it.serialize())) })
        remote.upload(
            local.deviceId,
            ecKeys.map { it.id to b64(it.keyPair.publicKey.serialize()) },
            kyberKeys.map { Triple(it.id, b64(it.keyPair.publicKey.serialize()), b64(it.signature)) },
        )
    }

    /**
     * Sends a waiting text message encrypted. Null means the other person has no keys yet (an older app), and it
     * should go the old way.
     */
    suspend fun sendText(row: MessageRow): MessageRow? {
        if (!willEncrypt(row.conversationId)) return null
        // A link preview's picture is encrypted like any file.
        val previewJson = row.preview?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        val picture = previewJson?.get("local_image")?.jsonPrimitive?.contentOrNull?.let { File(it) }?.takeIf { it.isFile }
        var previewPath: String? = null
        var previewKey: FileKey? = null
        if (picture != null) {
            val path = "${row.conversationId}/${row.senderId}/${row.id}/p"
            previewKey = upload(path, picture)
            previewPath = path
        }
        val wirePreview = previewJson?.let {
            buildJsonObject {
                for (k in listOf("url", "title", "description", "site")) previewJson[k]?.let { put(k, it) }
                if (previewPath != null) {
                    put("image_path", previewPath)
                    put("image_key", previewKey!!.text)
                    put("image_digest", previewKey.digestText)
                }
            }
        }
        val content = buildJsonObject {
            put("v", 1)
            put("t", row.type)
            row.text?.let { put("text", it) }
            if (wirePreview != null) put("preview", wirePreview)
        }
        val files = previewPath?.let { buildJsonObject { put("preview_path", it) } }
        val card = send(row, content, files)
            ?: throw if (isGroup(row.conversationId)) ServerCodeException("encrypted_only") else IOException("e2e_send_failed")
        if (wirePreview != null) remember(fileKeysOf(null, wirePreview))
        val savedPreview = if (wirePreview != null && previewJson["local_image"] != null) {
            buildJsonObject {
                wirePreview.forEach { (k, v) -> put(k, v) }
                previewJson["local_image"]?.let { put("local_image", it) }
            }.toString()
        } else {
            wirePreview?.toString() ?: row.preview
        }
        // Keep encrypted preview metadata so cache eviction, restore, and resends keep working.
        return card.toRow().copy(type = row.type, text = row.text, preview = savedPreview, encrypted = true)
    }

    /** Keys of files this phone sent, so it can open them again later. */
    suspend fun remember(keys: List<E2eFileKeyRow>) {
        if (keys.isNotEmpty()) io { dao.putFileKeys(keys) }
    }

    /** Whether a message to this chat would go out encrypted now (sending is on, and the other person has keys). */
    suspend fun willEncrypt(conversation: String): Boolean {
        if (!sending) return false
        val chat = chats.conversation(conversation)
        // Stories use membership-gated authenticated media so they remain viewable after logout/login.
        if (chat?.story == true) return false
        // A channel's posts are readable by the server, so later followers can read them too.
        if (chat?.channel == true) return false
        // A group is always encrypted: everyone in it has an app that can.
        if (chat?.group == true) return true
        val local = io { dao.local() } ?: throw IOException("e2e keys not ready")
        val people = peopleOf(conversation, local.userId) ?: return false
        // Only when every phone in the chat can open what is sent; otherwise it goes the old way until they update.
        // Do not swallow RPC/network errors: transient failures must retry rather than downgrading to plaintext.
        val devices = devicesFor(people)
        return devices.any { it.userId != local.userId } && devices.all { it.level >= MESSAGE_LEVEL || (it.userId == local.userId && it.deviceId == local.deviceId) }
    }

    /** Whether [conversation] is a group chat (which must never fall back to plaintext). */
    suspend fun isGroup(conversation: String): Boolean = chats.conversation(conversation)?.group == true

    /** People in a story chat (not me) with no phone that can show stories; null if that can't be told now. */
    suspend fun withoutStories(conversation: String): List<String>? {
        val local = io { dao.local() } ?: return null
        val people = peopleOf(conversation, local.userId)?.filter { it != local.userId } ?: return null
        if (people.isEmpty()) return emptyList()
        val devices = runCatching { remote.devicesOf(people) }.getOrNull() ?: return null
        val able = devices.filter { it.level >= STORY_LEVEL }.map { it.userId }.toSet()
        return people.filter { it !in able }
    }

    /** Everyone a chat's messages are locked for, me included; null if the chat isn't here. */
    private suspend fun peopleOf(conversation: String, me: String): List<String>? {
        val row = chats.conversation(conversation) ?: return null
        return if (row.group || row.story) (row.memberIds() + me).distinct() else row.otherUserId?.let { listOf(me, it) }
    }

    /** Encrypts a file, uploads only the encrypted copy, and gives its key. */
    suspend fun upload(path: String, file: File, progress: (Float) -> Unit = {}): FileKey {
        val sealed = File.createTempFile("seal", null, file.parentFile)
        try {
            val key = io { FileCrypt.encrypt(file, sealed) }
            remote.upload(path, sealed, progress)
            return key
        } finally {
            sealed.delete()
        }
    }

    /**
     * Sends [content] encrypted to every phone in the chat, with the encrypted files' locations ([files]: path,
     * thumb_path, preview_path, once). Null if it could not go encrypted after all (sending off, or no keys).
     */
    suspend fun send(row: MessageRow, content: JsonObject, files: JsonObject?): com.talkora.core.data.MessageCard? = lock.withLock {
        if (!sending) return@withLock null
        val chat = chats.conversation(row.conversationId)
        val group = chat?.group == true
        val local = io { dao.local() } ?: throw IOException("e2e keys not ready")
        val store = io { storeFor(local) } ?: throw IOException("e2e keys not ready")
        val members = peopleOf(row.conversationId, local.userId) ?: return@withLock null
        val plain = content.toString().toByteArray()
        repeat(2) { attempt ->
            val story = chats.conversation(row.conversationId)?.story == true
            val envelopes = io { encryptFor(store, local, members, plain, story) } ?: return@withLock null
            try {
                return@withLock remote.send(row.id, row.conversationId, local.deviceId, envelopes, row.replyToId, row.forwarded, files)
            } catch (e: RestException) {
                val m = e.message.orEmpty()
                when {
                    "no_keys" in m -> {
                        deviceCache.clear()
                        if (group) throw ServerCodeException("encrypted_only") else return@withLock null
                    }
                    "devices_changed" in m && attempt == 0 -> deviceCache.clear()
                    else -> throw e
                }
            }
        }
        if (group) throw ServerCodeException("encrypted_only") else throw IOException("devices_changed")
    }

    /**
     * One envelope for every phone in the chat but this one. Null if the other person has no phone with keys. A [story]
     * goes only to phones that can show stories, and may go to none yet.
     */
    private suspend fun encryptFor(store: SignalStore, local: E2eLocalRow, members: List<String>, plain: ByteArray, story: Boolean = false): List<Envelope>? {
        val devices = devicesFor(members).filterNot { it.userId == local.userId && it.deviceId == local.deviceId }
            .filter { !story || it.level >= STORY_LEVEL }
        if (!story && devices.none { it.userId != local.userId }) return null
        devices.groupBy { it.userId }.forEach { (user, list) ->
            val missing = list.map { it.deviceId }.filter { !store.containsSession(SignalProtocolAddress(user, it)) }
            if (missing.isNotEmpty()) startSessions(store, user, missing)
        }
        return devices.map { d ->
            val message = SessionCipher(store, SignalProtocolAddress(d.userId, d.deviceId)).encrypt(plain)
            Envelope(d.userId, d.deviceId, message.type, b64(message.serialize()))
        }
    }

    /**
     * The identity keys of [me]'s and [other]'s phones as this phone uses them: its own, and for every other phone the
     * key its session was made with (a phone with no session yet gets one, as sending would). Not the keys the server
     * lists, so a key the server swapped shows up as a different safety number. Null if [other] has no phone with keys.
     */
    suspend fun safetyKeys(me: String, other: String): Pair<List<ByteArray>, List<ByteArray>>? = lock.withLock {
        io {
            val local = dao.local()?.takeIf { it.userId == me } ?: return@io null
            val store = storeFor(local) ?: return@io null
            val devices = remote.devicesOf(listOf(me, other)).filterNot { it.userId == me && it.deviceId == local.deviceId }
            if (devices.none { it.userId == other }) return@io null
            devices.groupBy { it.userId }.forEach { (user, list) ->
                val missing = list.map { it.deviceId }.filter { dao.identity(user, it) == null }
                if (missing.isNotEmpty()) startSessions(store, user, missing)
            }
            fun keysOf(user: String) = devices.filter { it.userId == user }.mapNotNull { dao.identity(user, it.deviceId)?.key }
            (keysOf(me) + store.identityKeyPair.publicKey.serialize()) to keysOf(other)
        }
    }

    /**
     * A call's key locked for each of [peer]'s phones with the chat's Signal sessions, as JSON. Null unless every one
     * of their phones understands sealed call setup ([CALL_LEVEL]).
     */
    suspend fun wrapCallKey(peer: String, key: ByteArray): String? = lock.withLock {
        io {
            val local = dao.local() ?: return@io null
            val store = storeFor(local) ?: return@io null
            val devices = remote.devicesOf(listOf(peer)).filter { it.userId == peer }
            if (devices.isEmpty() || devices.any { it.level < CALL_LEVEL }) return@io null
            val missing = devices.map { it.deviceId }.filter { !store.containsSession(SignalProtocolAddress(peer, it)) }
            if (missing.isNotEmpty()) startSessions(store, peer, missing)
            buildJsonObject {
                put("d", local.deviceId)
                put("k", buildJsonObject {
                    devices.forEach { d ->
                        val m = SessionCipher(store, SignalProtocolAddress(peer, d.deviceId)).encrypt(key)
                        put(d.deviceId.toString(), buildJsonObject { put("t", m.type); put("b", b64(m.serialize())) })
                    }
                })
            }.toString()
        }
    }

    /** This phone's copy of a call key from [sender]; null if none is for this phone or it won't open. */
    suspend fun openCallKey(sender: String, wrap: String): ByteArray? = lock.withLock {
        io {
            val local = dao.local() ?: return@io null
            val store = storeFor(local) ?: return@io null
            runCatching {
                val o = Json.parseToJsonElement(wrap).jsonObject
                val from = o["d"]!!.jsonPrimitive.content.toInt()
                val mine = o["k"]!!.jsonObject[local.deviceId.toString()]!!.jsonObject
                val bytes = unb64(mine["b"]!!.jsonPrimitive.content)
                val cipher = SessionCipher(store, SignalProtocolAddress(sender, from))
                if (mine["t"]!!.jsonPrimitive.content.toInt() == CiphertextMessage.PREKEY_TYPE) cipher.decrypt(PreKeySignalMessage(bytes))
                else cipher.decrypt(SignalMessage(bytes))
            }.getOrNull()?.takeIf { it.size == 32 }
        }
    }

    /** Whether all of [peer]'s phones seal call setup. */
    /** Whether every phone of [peer] understands sealed call setup. Throws on network/RPC error so callers fail closed. */
    suspend fun sealsCalls(peer: String): Boolean {
        val devices = remote.devicesOf(listOf(peer)).filter { it.userId == peer }
        return devices.isNotEmpty() && devices.all { it.level >= CALL_LEVEL }
    }

    private suspend fun startSessions(store: SignalStore, user: String, devices: List<Int>, replaceExisting: Boolean = false): Boolean {
        val bundles = remote.claim(user, devices)
        if (bundles.isEmpty()) return false
        for (b in bundles) {
            val address = SignalProtocolAddress(user, b.deviceId)
            val bundle = PreKeyBundle(
                b.registrationId, b.deviceId,
                b.preKeyId ?: PreKeyBundle.NULL_PRE_KEY_ID, b.preKey?.let { ECPublicKey(unb64(it)) },
                b.signedId, ECPublicKey(unb64(b.signedKey)), unb64(b.signedSignature),
                IdentityKey(unb64(b.identityKey)),
                b.kyberId, KEMPublicKey(unb64(b.kyberKey)), unb64(b.kyberSignature),
            )
            if (replaceExisting) store.deleteSession(address)
            SessionBuilder(store, address).process(bundle)
        }
        return true
    }

    /**
     * Opens messages that arrived encrypted: fetches this phone's envelopes, decrypts them and keeps the readable
     * message on this phone. What can't be opened is asked for again, a few times.
     */
    suspend fun openWaiting(me: String) {
        val local = io { dao.local() } ?: return
        val waiting = chats.waitingToOpen(200)
        // Envelopes for messages already opened here are edits (or answers to an earlier "send it again").
        val pending = runCatching { remote.pending(local.deviceId) }.getOrDefault(emptyList())
        val waitingIds = waiting.map { it.id }.toSet()
        val edits = pending.filter { it !in waitingIds }.mapNotNull { chats.message(it) }.filter { it.type != "encrypted" }
        if (waiting.isEmpty() && edits.isEmpty()) return
        // Fetched before taking the lock: a slow network never holds up sending or other decrypting.
        val envelopes = remote.envelopes(local.deviceId, (waiting + edits).map { it.id }).associateBy { it.messageId }
        val opened = mutableListOf<String>()
        val unopened = mutableListOf<String>()
        // Asked for again after the lock is let go.
        val toAsk = mutableListOf<String>()
        lock.withLock {
            // Keys may have been replaced (a sign-out) while the envelopes were fetched.
            if (io { dao.local() }?.deviceId != local.deviceId) return
            val store = io { storeFor(local) } ?: return
            val brokenSessions = mutableSetOf<SignalProtocolAddress>()
            val workingSessions = mutableSetOf<SignalProtocolAddress>()
            for (row in edits) {
                val e = envelopes[row.id] ?: continue
                val sender = e.senderId ?: row.senderId ?: continue
                val senderDevice = e.senderDevice
                var duplicate = false
                val plain = io {
                    runCatching { decrypt(store, sender, e) }.onFailure { err ->
                        when (err) {
                            is DuplicateMessageException -> duplicate = true
                            is InvalidMessageException, is NoSessionException ->
                                if (senderDevice != null) brokenSessions += SignalProtocolAddress(sender, senderDevice)
                        }
                    }.getOrNull()
                }
                if (plain != null) {
                    if (senderDevice != null) workingSessions += SignalProtocolAddress(sender, senderDevice)
                    val content = runCatching { Json.parseToJsonElement(plain.decodeToString()).jsonObject }.getOrNull()
                    if (content?.get("edit")?.jsonPrimitive?.contentOrNull == "true" || content?.get("edit")?.toString() == "true") {
                        content["text"]?.jsonPrimitive?.contentOrNull?.let { chats.editedHere(row.id, it) }
                    }
                    opened += row.id
                } else if (duplicate) {
                    // Already decrypted on an earlier pass whose ack failed: retire the stale envelope without dropping the session.
                    opened += row.id
                }
            }
            for (row in waiting) {
                // Scheduled from this phone: the server has no envelope for it here, but this phone kept what it said.
                val kept = if (row.senderId == me) io { dao.outgoing(row.id) } else null
                if (kept != null) {
                    val content = runCatching { Json.parseToJsonElement(kept.content).jsonObject }.getOrNull()
                    chats.opened(row.id, typeOf(content), textOf(content), previewOf(content), (content?.get("media") as? JsonObject)?.toString())
                    io { dao.removeOutgoing(row.id) }
                    continue
                }
                val e = envelopes[row.id]
                val sender = e?.senderId ?: row.senderId
                val senderDevice = e?.senderDevice
                val plain = if (e == null || sender == null || senderDevice == null) null else io {
                    runCatching { decrypt(store, sender, e) }.onFailure { err ->
                        when (err) {
                            is DuplicateMessageException -> Unit // Message key already consumed; keep the live session intact.
                            is InvalidMessageException, is NoSessionException ->
                                brokenSessions += SignalProtocolAddress(sender, senderDevice)
                        }
                    }.getOrNull()
                }
                if (plain != null) {
                    if (sender != null && senderDevice != null) workingSessions += SignalProtocolAddress(sender, senderDevice)
                    val content = runCatching { Json.parseToJsonElement(plain.decodeToString()).jsonObject }.getOrNull()
                    val type = typeOf(content)
                    val media = content?.get("media") as? JsonObject
                    // The keys first: the chat may fetch the files the moment the message shows.
                    val keys = fileKeysOf(media, content?.get("preview") as? JsonObject)
                    if (keys.isNotEmpty()) io { dao.putFileKeys(keys) }
                    chats.opened(row.id, type, textOf(content), previewOf(content), media?.toString())
                    chats.quoteOpened(row.id, type, (textOf(content) ?: media?.get("file_name")?.jsonPrimitive?.contentOrNull)?.take(200))
                    opened += row.id
                } else {
                    if (row.e2eTries < MAX_TRIES && !(row.senderId == me && e == null && row.e2eTries > 0)) toAsk += row.id
                    if (row.e2eTries in 1 until MessageRow.E2E_LOST) unopened += row.id
                }
            }
            // Defer session resets until the batch finishes, and never drop a session that decrypted another message cleanly.
            val toReset = brokenSessions - workingSessions
            if (toReset.isNotEmpty()) io { toReset.forEach { store.deleteSession(it) } }
        }
        for (id in toAsk) {
            if (System.currentTimeMillis() < asksPausedUntil) break
            // An ask that never reached the server, or that the server refused for its hourly cap,
            // isn't a real try, so it doesn't count. After a refusal, stop asking for a while rather
            // than firing the rest of the batch into the same cap.
            val asked = try {
                remote.askAgain(local.deviceId, id); true
            } catch (c: CancellationException) {
                throw c
            } catch (err: IOException) {
                false
            } catch (err: Exception) {
                val limited = "rate_limited" in err.message.orEmpty()
                if (limited) asksPausedUntil = System.currentTimeMillis() + ASK_PAUSE
                !limited
            }
            if (asked) chats.triedToOpen(id)
        }
        if (opened.isNotEmpty()) remote.ack(local.deviceId, opened)
        // Sent before this phone was set up, and no phone that had it is left: say so instead of waiting forever.
        if (unopened.isNotEmpty()) {
            runCatching { remote.unanswerable(local.deviceId, unopened) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }?.let { chats.cannotOpen(it) }
        }
    }

    private fun decrypt(store: SignalStore, sender: String, e: EnvelopeCard): ByteArray {
        val cipher = SessionCipher(store, SignalProtocolAddress(sender, e.senderDevice ?: error("no sending phone")))
        val bytes = unb64(e.body)
        return if (e.kind == CiphertextMessage.PREKEY_TYPE) cipher.decrypt(PreKeySignalMessage(bytes)) else cipher.decrypt(SignalMessage(bytes))
    }

    /** An edit of an encrypted message: the new words, encrypted again for every phone. */
    suspend fun edit(row: MessageRow, text: String): MessageRow = lock.withLock {
        val local = io { dao.local() } ?: error("no keys")
        val store = io { storeFor(local) } ?: error("no keys")
        val people = peopleOf(row.conversationId, local.userId) ?: error("no chat")
        val content = buildJsonObject {
            put("v", 1)
            put("t", "text")
            put("text", text)
            put("edit", true)
        }.toString().toByteArray()
        var last: Throwable? = null
        repeat(2) {
            val envelopes = io { encryptFor(store, local, people, content, chats.conversation(row.conversationId)?.story == true) } ?: error("no keys")
            try {
                val card = remote.edit(row.id, local.deviceId, envelopes)
                return@withLock card.toRow().copy(type = row.type, text = text, preview = row.preview, media = row.media, encrypted = true)
            } catch (e: RestException) {
                last = e
                if ("devices_changed" !in e.message.orEmpty()) throw e
                deviceCache.clear()
            }
        }
        throw last ?: IllegalStateException("not sent")
    }

    /** Scheduled, encrypted now for the phones there are; the server only releases it on time. False: not encrypted. */
    suspend fun schedule(messageId: String, conversation: String, text: String, at: String, replyTo: String?): Boolean = lock.withLock {
        if (!sending) return@withLock false
        val local = io { dao.local() } ?: throw IOException("e2e keys not ready")
        val store = io { storeFor(local) } ?: throw IOException("e2e keys not ready")
        val people = peopleOf(conversation, local.userId) ?: return@withLock false
        val content = buildJsonObject {
            put("v", 1)
            put("t", "text")
            put("text", text)
        }
        repeat(2) { attempt ->
            val envelopes = io { encryptFor(store, local, people, content.toString().toByteArray(), chats.conversation(conversation)?.story == true) } ?: return@withLock false
            try {
                remote.schedule(messageId, conversation, local.deviceId, envelopes, at, replyTo)
                io { dao.putOutgoing(E2eOutgoingRow(messageId, conversation, content.toString())) }
                return@withLock true
            } catch (e: RestException) {
                if ("devices_changed" !in e.message.orEmpty() || attempt == 1) throw e
                deviceCache.clear()
            }
        }
        false
    }

    /** What this phone scheduled encrypted in a chat, by message. */
    suspend fun scheduledHere(conversation: String): Map<String, String> = io {
        dao.outgoingIn(conversation).associate { row ->
            row.id to (runCatching { Json.parseToJsonElement(row.content).jsonObject["text"]?.jsonPrimitive?.contentOrNull }.getOrNull().orEmpty())
        }
    }

    internal data class OpenedIncoming(
        val rows: List<MessageRow>,
        val ackIds: List<String> = emptyList(),
        val outgoingIds: List<String> = emptyList(),
    )

    /**
     * Opens encrypted messages as they arrive, before they are stored, so the chat never shows them unopened.
     * Those that can't be opened yet are left for [openWaiting], which asks the sender again.
     * Callers MUST persist [OpenedIncoming.rows] to Room before calling [confirmOpened] so a crash never loses messages.
     */
    suspend fun openIncoming(rows: List<MessageRow>, me: String): OpenedIncoming {
        val need = rows.filter { it.type == "encrypted" && !it.unsent && !it.hidden }
        if (need.isEmpty()) return OpenedIncoming(rows)
        val local = io { dao.local() } ?: return OpenedIncoming(rows)
        // Fetched before taking the lock: a slow network never holds up sending or other decrypting.
        val envelopes = runCatching { remote.envelopes(local.deviceId, need.map { it.id }) }.getOrDefault(emptyList()).associateBy { it.messageId }
        return lock.withLock { openFetched(rows, need, local, envelopes, me) }
    }

    /** The lock's part of [openIncoming]: only the session state and this phone's own copies. */
    private suspend fun openFetched(
        rows: List<MessageRow>, need: List<MessageRow>, local: E2eLocalRow, envelopes: Map<String, EnvelopeCard>, me: String,
    ): OpenedIncoming {
        // Keys may have been replaced (a sign-out) while the envelopes were fetched.
        if (io { dao.local() }?.deviceId != local.deviceId) return OpenedIncoming(rows)
        val store = io { storeFor(local) } ?: return OpenedIncoming(rows)
        val opened = mutableListOf<String>()
        val outgoingIds = mutableListOf<String>()
        val decrypted = mutableMapOf<String, MessageRow>()
        val firstPass = rows.map { row ->
            if (row !in need) return@map row
            val kept = if (row.senderId == me) io { dao.outgoing(row.id) } else null
            val content = if (kept != null) {
                runCatching { Json.parseToJsonElement(kept.content).jsonObject }.getOrNull()?.also { outgoingIds += row.id }
            } else {
                val e = envelopes[row.id] ?: return@map row
                val sender = e.senderId ?: row.senderId ?: return@map row
                val plain = io { runCatching { decrypt(store, sender, e) }.getOrNull() } ?: return@map row
                opened += row.id
                runCatching { Json.parseToJsonElement(plain.decodeToString()).jsonObject }.getOrNull()
            }
            val type = typeOf(content)
            val text = textOf(content)
            val media = content?.get("media") as? JsonObject
            val keys = fileKeysOf(media, content?.get("preview") as? JsonObject)
            if (keys.isNotEmpty()) io { dao.putFileKeys(keys) }
            chats.quoteOpened(row.id, type, (text ?: media?.get("file_name")?.jsonPrimitive?.contentOrNull)?.take(200))
            row.copy(type = type, text = text, preview = previewOf(content), media = media?.toString() ?: row.media, encrypted = true)
                .also { decrypted[it.id] = it }
        }
        val result = if (decrypted.isEmpty()) firstPass else firstPass.map { row ->
            val q = if (row.replyToId != null && row.replyText == null && row.replyType == "encrypted") decrypted[row.replyToId] else null
            if (q == null || q.unsent) row else {
                val quote = q.text ?: q.media?.let { runCatching { com.talkora.core.data.mediaJson.decodeFromString(com.talkora.core.data.MediaInfo.serializer(), it).fileName }.getOrNull() }
                row.copy(replyText = quote?.take(200), replyType = q.type)
            }
        }
        return OpenedIncoming(result, opened, outgoingIds)
    }

    /** Retires server envelopes and local scheduled copies after decrypted rows are safely persisted in Room. */
    suspend fun confirmOpened(ackIds: List<String>, outgoingIds: List<String> = emptyList()) {
        if (outgoingIds.isNotEmpty()) io { outgoingIds.forEach { dao.removeOutgoing(it) } }
        if (ackIds.isEmpty()) return
        val deviceId = io { dao.local()?.deviceId } ?: return
        runCatching { remote.ack(deviceId, ackIds) }
    }

    /**
     * Other phones that could not open a message from this phone get a fresh envelope. The lock is held only to
     * renew each phone's session and seal its messages; asking and sending happen outside it.
     */
    suspend fun answerRequests() {
        val local = io { dao.local() } ?: return
        val asks = remote.asked(local.deviceId)
        if (asks.isEmpty()) return
        val membersCache = mutableMapOf<String, Set<String>?>()
        val eligible = asks.mapNotNull { ask ->
            val row = chats.message(ask.messageId)?.takeIf {
                it.encrypted && it.state == MessageRow.STORED && it.type != "encrypted" && !it.unsent && !it.hidden && (it.text != null || it.media != null)
            } ?: return@mapNotNull null
            val members = membersCache.getOrPut(row.conversationId) {
                peopleOf(row.conversationId, local.userId)?.toSet()
            } ?: return@mapNotNull null
            if (ask.userId !in members) return@mapNotNull null
            ask to row
        }
        for ((target, requests) in eligible.groupBy { (ask, _) -> ask.userId to ask.deviceId }) {
            val (userId, deviceId) = target
            val address = SignalProtocolAddress(userId, deviceId)
            val sealed = lock.withLock {
                // Keys may have been replaced (a sign-out) since this began.
                if (io { dao.local() }?.deviceId != local.deviceId) return
                val store = io { storeFor(local) } ?: return
                val ready = try {
                    startSessions(store, userId, listOf(deviceId), replaceExisting = true)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
                if (!ready) return@withLock emptyList()
                requests.mapNotNull { (ask, row) ->
                    runCatching { ask to io { SessionCipher(store, address).encrypt(contentOf(row).toString().toByteArray()) } }.getOrNull()
                }
            }
            for ((ask, message) in sealed) {
                runCatching {
                    remote.sendAgain(local.deviceId, ask.messageId, ask.userId, ask.deviceId, message.type, b64(message.serialize()))
                }
            }
        }
    }

    /** Tells the server this device is leaving while the session is still valid, without wiping local keys yet. */
    suspend fun forgetRemote() = lock.withLock {
        val local = io { dao.local() }
        if (local != null) runCatching { remote.forget(local.deviceId) }
    }

    /** Wipes local E2E keys and sessions after sign-out succeeds. */
    suspend fun wipeLocal() = lock.withLock {
        io { wipeKeys() }
    }

    /** Signing out: this phone's keys leave the server and the phone. */
    suspend fun forget() = lock.withLock {
        val local = io { dao.local() }
        if (local != null) runCatching { remote.forget(local.deviceId) }
        io { wipeKeys() }
    }

    private fun wipeKeys() {
        dao.clearLocal()
        dao.clearRecords()
        dao.clearSessions()
        dao.clearIdentities()
        store = null
        levelSent = null
        deviceCache.clear()
        asksPausedUntil = 0L
    }

    private fun signedKey(identity: IdentityKeyPair, id: Int, now: Long): SignedPreKeyRecord {
        val pair = ECKeyPair.generate()
        return SignedPreKeyRecord(id, now, pair, identity.privateKey.calculateSignature(pair.publicKey.serialize()))
    }

    private fun kyberKey(identity: IdentityKeyPair, id: Int, now: Long): KyberPreKeyRecord {
        val pair = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
        return KyberPreKeyRecord(id, now, pair, identity.privateKey.calculateSignature(pair.publicKey.serialize()))
    }

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    companion object {
        /** What this phone understands: 2 encrypted media and edits, 3 sealed call setup, 4 group chats, 5 stories. */
        const val LEVEL = 5
        /** How long a chat's list of phones is trusted before it is read again. */
        private const val DEVICES_FOR_MS = 120_000L
        /** What a phone needs to be shown stories. */
        const val STORY_LEVEL = 5
        /** What a phone needs to be sent encrypted messages. */
        const val MESSAGE_LEVEL = 2
        /** What a phone needs for sealed call setup. */
        const val CALL_LEVEL = 3
        private const val LOW = 20
        private const val BATCH = 100
        private const val MAX_TRIES = 3
        private const val ASK_PAUSE = 10L * 60_000
        private const val WEEK = 7L * 24 * 3_600_000
        private const val MONTH = 30L * 24 * 3_600_000

        fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
        fun unb64(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)

        /** What travels inside the encryption: the kind of message and what it says. */
        fun contentOf(row: MessageRow): JsonObject = buildJsonObject {
            put("v", 1)
            put("t", row.type)
            row.text?.let { put("text", it) }
            row.media?.let { m -> runCatching { Json.parseToJsonElement(m).jsonObject }.getOrNull()?.let { put("media", it) } }
            row.preview?.let { p ->
                runCatching { Json.parseToJsonElement(p).jsonObject }.getOrNull()?.let { o ->
                    put("preview", buildJsonObject {
                        for (k in listOf("url", "title", "description", "site", "image_path", "image_key", "image_digest")) o[k]?.let { put(k, it) }
                    })
                }
            }
        }

        private val KINDS = setOf("text", "image", "video", "file", "voice", "gif", "location")

        private fun typeOf(content: JsonObject?): String = content?.get("t")?.jsonPrimitive?.contentOrNull?.takeIf { it in KINDS } ?: "text"

        /** The words, or a photo's caption. */
        private fun textOf(content: JsonObject?): String? {
            val t = content?.get("t")?.jsonPrimitive?.contentOrNull
            return when {
                content == null -> "This message could not be read."
                t !in KINDS -> "This message needs a newer version of Relay."
                else -> content["text"]?.jsonPrimitive?.contentOrNull ?: if (t == "text") "" else null
            }
        }

        private fun previewOf(content: JsonObject?): String? = (content?.get("preview") as? JsonObject)?.toString()

        /** Where each encrypted file of a message is, with its key. */
        fun fileKeysOf(media: JsonObject?, preview: JsonObject?): List<E2eFileKeyRow> {
            fun s(o: JsonObject?, k: String) = o?.get(k)?.jsonPrimitive?.contentOrNull
            return listOfNotNull(
                Triple(s(media, "path"), s(media, "key"), s(media, "digest")),
                Triple(s(media, "thumb_path"), s(media, "thumb_key"), s(media, "thumb_digest")),
                Triple(s(preview, "image_path"), s(preview, "image_key"), s(preview, "image_digest")),
            ).mapNotNull { (path, key, digest) ->
                if (path.isNullOrEmpty()) return@mapNotNull null
                FileKey.of(key, digest)?.let { E2eFileKeyRow("${com.talkora.core.data.MediaOutbox.BUCKET}/$path", it.key, it.digest) }
            }
        }
    }
}
