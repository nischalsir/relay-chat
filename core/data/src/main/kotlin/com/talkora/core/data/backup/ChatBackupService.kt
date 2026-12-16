package com.talkora.core.data.backup

import android.content.Context
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.BackupOffer
import com.talkora.core.contracts.BackupStatus
import com.talkora.core.contracts.ChatBackups
import com.talkora.core.contracts.RestoreOutcome
import com.talkora.core.data.ChatDao
import com.talkora.core.data.SecureStore
import com.talkora.core.data.toAppError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.talkora.core.data.dueAgain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.util.Base64

/**
 * Turns backups on and off, makes them, and restores them. See [BackupCrypto] for how they are locked.
 * Base64 from the server is read with the MIME decoder: Postgres breaks it into 76-character lines.
 */
internal class ChatBackupService(
    context: Context,
    private val store: SecureStore,
    private val dao: ChatDao,
    private val remote: BackupRemote,
    private val user: () -> String?,
    private val schedule: BackupSchedule,
    /** Runs sync again once restored messages are in, so the chat list shows their words. */
    private val afterRestore: () -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    prefsName: String = "backup",
    private val e2eDao: com.talkora.core.data.e2e.E2eDao? = null,
) : ChatBackups {
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val _status = MutableStateFlow(BackupStatus())
    override val status: StateFlow<BackupStatus> = _status.asStateFlow()
    private val _offer = MutableStateFlow<BackupOffer?>(null)
    override val offer: StateFlow<BackupOffer?> = _offer.asStateFlow()
    private val _waiting = MutableStateFlow<BackupOffer?>(null)
    override val waiting: StateFlow<BackupOffer?> = _waiting.asStateFlow()
    private val _auto = MutableStateFlow(
        com.talkora.core.contracts.AutoBackup(
            frequency = runCatching { com.talkora.core.contracts.BackupFrequency.valueOf(prefs.getString(AUTO_FREQ, null) ?: "DAILY") }
                .getOrDefault(com.talkora.core.contracts.BackupFrequency.DAILY),
            mobileData = prefs.getBoolean(AUTO_MOBILE, false),
            onlyWhileCharging = prefs.getBoolean(AUTO_CHARGING, true),
        ),
    )
    override val auto: StateFlow<com.talkora.core.contracts.AutoBackup> = _auto.asStateFlow()

    override fun setAuto(auto: com.talkora.core.contracts.AutoBackup) {
        prefs.edit()
            .putString(AUTO_FREQ, auto.frequency.name)
            .putBoolean(AUTO_MOBILE, auto.mobileData)
            .putBoolean(AUTO_CHARGING, auto.onlyWhileCharging)
            .apply()
        _auto.value = auto
        // Only a phone that makes backups has one planned.
        if (_status.value.on) schedule.start(auto)
    }

    private suspend fun key(): ByteArray? = store.get(KEY)?.takeIf { it.isNotEmpty() }?.let { Base64.getDecoder().decode(it) }

    private fun local(on: Boolean) = BackupStatus(
        on = on,
        lastMadeAt = prefs.getLong(MADE_AT, 0).takeIf { on && it > 0 }?.let(Instant::ofEpochMilli),
        sizeBytes = prefs.getLong(SIZE, 0).takeIf { on && it > 0 },
    )

    override suspend fun refresh(force: Boolean) {
        val me = user() ?: return
        val on = key() != null
        _status.update { local(on).copy(running = it.running) }
        // Asked at most once a day on resume. In between, a phone making backups shows what it knows, and one that
        // doesn't shows the kept answer, so a backup waiting to be restored is still offered.
        if (!force && !dueAgain(prefs.getLong(INFO_AT + me, 0), now(), INFO_EVERY_MS) && prefs.contains(INFO + me)) {
            if (on) return
            val kept = prefs.getString(INFO + me, null)
                ?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            showOffer(me, kept)
            return
        }
        val info = runCatching { remote.info() }.getOrElse { return }
        prefs.edit().putLong(INFO_AT + me, now()).putString(INFO + me, info?.toString() ?: "null").apply()
        if (on) {
            // Turned off on another phone, or deleted after wrong PINs: this phone stops too.
            if (info == null) forgetHere() else {
                info.instant("made_at")?.let { prefs.edit().putLong(MADE_AT, it.toEpochMilli()).apply() }
                info.long("size")?.let { prefs.edit().putLong(SIZE, it).apply() }
                _status.update { local(true).copy(running = it.running) }
                schedule.start(_auto.value)
            }
            _offer.value = null
            _waiting.value = null
        } else {
            showOffer(me, info)
        }
    }

    private fun showOffer(me: String, info: JsonObject?) {
        _waiting.value = info?.takeIf { it.instant("made_at") != null }
            ?.let { BackupOffer(it.instant("made_at"), it.long("size"), it.int("tries_left") ?: 0) }
        _offer.value = _waiting.value?.takeIf { prefs.getString(NOT_NOW, null) != me }
    }

    /** The kept server answer no longer holds after a change made here: the next refresh asks again. */
    private fun forgetInfo() {
        val me = user() ?: return
        prefs.edit().remove(INFO_AT + me).remove(INFO + me).apply()
    }

    override suspend fun turnOn(pin: String): AppResult<Unit> {
        forgetInfo()
        if (!ChatBackups.isPin(pin)) return AppResult.Failure(AppError.InvalidInput("pin"))
        val setUp = tryBackup {
            lock.withLock {
                val d = BackupCrypto.random(32)
                setPin(pin, d, keep = false)
                store.put(KEY, Base64.getEncoder().encodeToString(d))
                prefs.edit().remove(MADE_AT).remove(SIZE).apply()
                _status.value = local(true)
                _offer.value = null
                _waiting.value = null
                schedule.start(_auto.value)
            }
        }
        if (setUp is AppResult.Failure) return setUp
        return backUpNow()
    }

    override suspend fun changePin(pin: String): AppResult<Unit> {
        if (!ChatBackups.isPin(pin)) return AppResult.Failure(AppError.InvalidInput("pin"))
        return tryBackup {
            lock.withLock { setPin(pin, key() ?: throw BackupRefused(AppError.NotFound), keep = true) }
        }
    }

    private suspend fun setPin(pin: String, d: ByteArray, keep: Boolean) {
        val me = user() ?: throw BackupRefused(AppError.NotSignedIn)
        val salt = BackupCrypto.random(16)
        val share = BackupCrypto.random(32)
        val stretched = withContext(Dispatchers.Default) { BackupCrypto.stretch(pin, salt) }
        val wrapped = BackupCrypto.seal(BackupCrypto.wrappingKey(stretched, share), d, BackupCrypto.wrapContext(me))
        remote.setPin(salt, BackupCrypto.proof(stretched), share, wrapped, keep)
    }

    override suspend fun backUpNow(): AppResult<Unit> = tryBackup {
        forgetInfo()
        lock.withLock {
            val me = user() ?: throw BackupRefused(AppError.NotSignedIn)
            val d = key() ?: throw BackupRefused(AppError.NotFound)
            _status.update { it.copy(running = true) }
            try {
                dao.pruneRestored()
                val file = withContext(Dispatchers.Default) {
                    val nicknames = dao.allConversations().mapNotNull { c -> c.nickname?.let { c.id to it } }.toMap()
                    val contents = Backups.contents(me, now(), dao.backupCandidates(), dao.allRestored(), nicknames)
                    BackupCrypto.sealFile(d, Backups.encode(contents), me)
                }
                try {
                    remote.upload(file)
                } catch (e: BackupRefused) {
                    // The backup was turned off elsewhere, or deleted after wrong PINs.
                    if (e.error == AppError.NotFound) forgetHereLocked()
                    throw e
                }
                prefs.edit().putLong(MADE_AT, now()).putLong(SIZE, file.size.toLong()).apply()
            } finally {
                _status.value = local(key() != null)
            }
        }
    }

    override suspend fun turnOff(): AppResult<Unit> = tryBackup {
        forgetInfo()
        lock.withLock {
            remote.delete()
            forgetHereLocked()
        }
    }

    override suspend fun restore(pin: String): AppResult<RestoreOutcome> {
        forgetInfo()
        if (!ChatBackups.isPin(pin)) return AppResult.Failure(AppError.InvalidInput("pin"))
        return tryBackup {
            lock.withLock {
                val me = user() ?: throw BackupRefused(AppError.NotSignedIn)
                val info = remote.info() ?: throw BackupRefused(AppError.NotFound)
                val salt = Base64.getMimeDecoder().decode(info.text("salt") ?: throw BackupRefused(AppError.NotFound))
                val stretched = withContext(Dispatchers.Default) { BackupCrypto.stretch(pin, salt) }
                val answer = remote.unlock(BackupCrypto.proof(stretched))
                if (answer.bool("ok") != true) {
                    return@withLock if (answer.bool("deleted") == true) {
                        _offer.value = null
                        _waiting.value = null
                        RestoreOutcome.Deleted
                    } else {
                        val left = answer.int("tries_left") ?: 0
                        _offer.update { it?.copy(triesLeft = left) }
                        _waiting.update { it?.copy(triesLeft = left) }
                        RestoreOutcome.WrongPin(left)
                    }
                }
                val share = Base64.getMimeDecoder().decode(answer.text("server_share") ?: throw BackupRefused(AppError.Unknown))
                val wrapped = Base64.getMimeDecoder().decode(answer.text("wrapped_key") ?: throw BackupRefused(AppError.Unknown))
                val d = BackupCrypto.open(BackupCrypto.wrappingKey(stretched, share), wrapped, BackupCrypto.wrapContext(me))
                var count = 0
                if (answer.bool("has_file") == true) {
                    val contents = withContext(Dispatchers.Default) { Backups.decode(BackupCrypto.openFile(d, remote.download(), me)) }
                    if (contents.user != me) throw BackupRefused(AppError.PermissionDenied)
                    dao.putRestored(contents.messages.map(Backups::rowOf))
                    val restoredKeys = contents.messages.flatMap { msg ->
                        val mObj = msg.media?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                        val pObj = msg.preview?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                        com.talkora.core.data.e2e.E2e.fileKeysOf(mObj, pObj)
                    }
                    // A blocking database call: never on the main thread, where Android refuses it and the restore failed.
                    if (restoredKeys.isNotEmpty()) withContext(Dispatchers.IO) { e2eDao?.putFileKeys(restoredKeys) }
                    dao.applyRestored()
                    val needQuote = dao.unquotedReplyTargets().toSet()
                    if (needQuote.isNotEmpty()) {
                        for (msg in contents.messages) {
                            if (msg.id !in needQuote) continue
                            val fileName = msg.media?.let {
                                runCatching {
                                    com.talkora.core.data.mediaJson.decodeFromString(com.talkora.core.data.MediaInfo.serializer(), it)
                                        .fileName.takeIf { s -> s.isNotEmpty() }
                                }.getOrNull()
                            }
                            dao.quoteOpened(msg.id, msg.type, (msg.text ?: fileName)?.take(200))
                        }
                    }
                    // Restored copies stay until the next backup prunes them: a sync that was already under way can still
                    // store the server's unreadable copy over a message restored just now, and the store puts the restored
                    // words back (ChatDao.storeFirstPage and friends). Pruned here, they were lost and showed "Waiting".
                    contents.nicknames.forEach { (chat, name) ->
                        if (dao.conversation(chat)?.nickname == null) dao.setNickname(chat, name)
                    }
                    count = contents.messages.size
                }
                // This phone carries on making the backups, with the same PIN.
                store.put(KEY, Base64.getEncoder().encodeToString(d))
                info.instant("made_at")?.let { prefs.edit().putLong(MADE_AT, it.toEpochMilli()).apply() }
                info.long("size")?.let { prefs.edit().putLong(SIZE, it).apply() }
                _status.value = local(true)
                _offer.value = null
                _waiting.value = null
                schedule.start(_auto.value)
                afterRestore()
                RestoreOutcome.Restored(count)
            }
        }
    }

    override fun notNow() {
        user()?.let { prefs.edit().putString(NOT_NOW, it).apply() }
        _offer.value = null
    }

    /**
     * Signing out wipes this phone's messages, and only a backup brings them back. So a phone that makes backups makes
     * one more first, with what came in since the last one; without it those messages came back as "Waiting".
     * Never fails and never takes long: signing out must still work offline.
     */
    suspend fun backUpBeforeSignOut() {
        runCatching {
            if (key() == null) return
            kotlinx.coroutines.withTimeoutOrNull(SIGN_OUT_BACKUP_MS) { backUpNow() }
        }
    }

    /** Stops backups on this phone only. Signing out calls this too. */
    suspend fun forgetHere() = lock.withLock {
        forgetHereLocked()
    }

    private suspend fun forgetHereLocked() {
        forgetInfo()
        store.put(KEY, "")
        prefs.edit().remove(MADE_AT).remove(SIZE).apply()
        schedule.stop()
        _status.value = BackupStatus()
        _offer.value = null
        _waiting.value = null
    }

    private companion object {
        const val KEY = "backup_key"
        /** When backup_info was last asked, and its answer, per account. */
        const val INFO_AT = "infoAt:"
        const val INFO = "info:"
        const val INFO_EVERY_MS = 24 * 60 * 60_000L
        const val MADE_AT = "madeAt"
        const val SIZE = "size"
        const val NOT_NOW = "notNow"
        const val AUTO_FREQ = "autoFrequency"
        const val AUTO_MOBILE = "autoMobileData"
        const val AUTO_CHARGING = "autoCharging"
        const val SIGN_OUT_BACKUP_MS = 15_000L
    }

    private fun JsonObject.bool(name: String) = this[name]?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() }
    private fun JsonObject.int(name: String) = this[name]?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
    private fun JsonObject.long(name: String) = text(name)?.toLongOrNull()
    private fun JsonObject.instant(name: String) = text(name)?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() }
}

/** Like [attempt], but a refusal the server named keeps its meaning, and a backup that will not open is not "offline". */
private suspend fun <T> tryBackup(block: suspend () -> T): AppResult<T> = try {
    AppResult.Success(block())
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: BackupRefused) {
    AppResult.Failure(e.error)
} catch (e: java.security.GeneralSecurityException) {
    android.util.Log.w("ChatBackup", "backup failed", e)
    AppResult.Failure(AppError.Unknown)
} catch (e: IllegalArgumentException) {
    android.util.Log.w("ChatBackup", "backup failed", e)
    AppResult.Failure(AppError.Unknown)
} catch (e: Exception) {
    android.util.Log.w("ChatBackup", "backup failed", e)
    AppResult.Failure(e.toAppError())
}

/** The automatic backup, planned by its settings (daily on Wi-Fi while charging unless changed); off stops it. */
internal interface BackupSchedule {
    fun start(auto: com.talkora.core.contracts.AutoBackup)
    fun stop()
}
