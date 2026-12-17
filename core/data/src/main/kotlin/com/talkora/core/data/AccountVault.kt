package com.talkora.core.data

import android.content.Context
import android.content.Intent
import com.talkora.core.contracts.AccountSwitcher
import com.talkora.core.contracts.AppLockState
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.SavedAccount
import com.talkora.core.contracts.UserId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Thin persistence seam so [AccountVault] can be tested on the JVM without Android. */
internal interface VaultStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun purgeSlot(slotId: String)
}

internal class AndroidVaultStore(private val context: Context) : VaultStore {
    private val prefs = context.getSharedPreferences("account_vault", Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String?) {
        val ed = prefs.edit()
        if (value == null) ed.remove(key) else ed.putString(key, value)
        ed.commit()
    }

    override fun purgeSlot(slotId: String) {
        val dbName = AccountVault.scopedNameFor(slotId, "chats.db")
        runCatching { context.deleteDatabase(dbName) }
        runCatching {
            androidx.work.WorkManager.getInstance(context)
                .cancelUniqueWork(AccountVault.scopedNameFor(slotId, "chat-backup"))
        }
        for (base in listOf("secure", "drafts", "looks", "text_size", "backup", "locks", "sounds", "chat_sounds", "privacy_flags", "safety_numbers", "profile_cache", "recent_searches", "live_location", "live_location_secure")) {
            val name = AccountVault.scopedNameFor(slotId, base)
            runCatching { context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit() }
            if (slotId != AccountVault.DEFAULT_SLOT) {
                runCatching { context.deleteSharedPreferences(name) }
            }
        }
        if (slotId != AccountVault.DEFAULT_SLOT) {
            runCatching { File(context.cacheDir, "acct_$slotId").deleteRecursively() }
            runCatching { File(context.filesDir, "acct_$slotId").deleteRecursively() }
            runCatching { File(File(context.cacheDir, "shared"), "acct_$slotId").deleteRecursively() }
            runCatching { File(File(context.cacheDir, "capture"), "acct_$slotId").deleteRecursively() }
        }
    }
}

@Serializable
internal data class SavedAccountEntry(
    val slotId: String,
    val userId: String,
    val username: String,
    val displayName: String,
    val email: String? = null,
    val avatarPath: String? = null,
    val addedAtMs: Long = 0L,
)

/**
 * Coordinates isolated storage slots for multi-account switching.
 *
 * Slot `"default"` keeps the exact legacy file/database names (`chats.db`, `secure`, etc.) so existing
 * single-account installs upgrade with zero data migration. Every additional account gets its own
 * isolated Room DB (including Signal E2E keys), Keystore-encrypted session store, and media folder.
 */
internal class AccountVault(
    private val store: VaultStore,
    private val restart: () -> Unit,
    private val newSlotId: () -> String = { UUID.randomUUID().toString().replace("-", "").take(12) },
    private val nowMs: () -> Long = System::currentTimeMillis,
) : AccountSwitcher {
    private val json = Json { ignoreUnknownKeys = true }

    /** The slot active for the lifetime of this process. */
    val activeSlot: String = store.getString(KEY_ACTIVE_SLOT)?.takeIf { it.isNotBlank() } ?: DEFAULT_SLOT

    private val _accounts = MutableStateFlow<List<SavedAccount>>(emptyList())
    override val accounts: StateFlow<List<SavedAccount>> = _accounts.asStateFlow()

    private val _canReturnToPrevious = MutableStateFlow(false)
    override val canReturnToPrevious: StateFlow<Boolean> = _canReturnToPrevious.asStateFlow()

    private val _canAddMore = MutableStateFlow(true)
    override val canAddMore: StateFlow<Boolean> = _canAddMore.asStateFlow()

    init {
        publish()
    }

    fun scopedName(base: String): String = scopedNameFor(activeSlot, base)

    fun scopedDir(root: File): File = if (activeSlot == DEFAULT_SLOT) {
        root
    } else {
        File(root, "acct_$activeSlot").apply { mkdirs() }
    }

    /** Records or refreshes the currently signed-in account in the vault. */
    @Synchronized
    fun recordSignedIn(
        userId: String,
        username: String,
        displayName: String,
        email: String?,
        avatarPath: String?,
    ) {
        if (userId.isBlank()) return
        val current = loadEntries().toMutableList()
        // If this user was already saved under another slot, retire that older duplicate slot cleanly.
        val duplicates = current.filter { it.userId == userId && it.slotId != activeSlot }
        duplicates.forEach { old ->
            current.removeAll { it.slotId == old.slotId }
            store.purgeSlot(old.slotId)
        }
        val existing = current.firstOrNull { it.slotId == activeSlot }
        val entry = SavedAccountEntry(
            slotId = activeSlot,
            userId = userId,
            username = username,
            displayName = displayName.ifBlank { username.ifBlank { "Relay user" } },
            email = email ?: existing?.email,
            avatarPath = avatarPath,
            addedAtMs = existing?.addedAtMs ?: nowMs(),
        )
        current.removeAll { it.slotId == activeSlot }
        current.add(entry)
        saveEntries(current)
        // Once sign-in succeeds in a newly added slot, we're no longer in "add account" mode.
        store.putString(KEY_PREVIOUS_SLOT, null)
        publish()
    }

    /**
     * Called when the currently active account signs out or is deleted.
     * Removes its slot and, if another account is saved on this device, switches directly into it.
     */
    @Synchronized
    fun onActiveSignedOut() {
        AppLockState.chatsOpen.value = false
        AppLockState.locked.value = false
        val current = loadEntries().toMutableList()
        val removed = current.removeAll { it.slotId == activeSlot }
        if (removed) saveEntries(current)
        val prev = store.getString(KEY_PREVIOUS_SLOT)
        if (prev == activeSlot) store.putString(KEY_PREVIOUS_SLOT, null)

        val next = current.firstOrNull()
        if (next != null) {
            store.putString(KEY_ACTIVE_SLOT, next.slotId)
            store.putString(KEY_PREVIOUS_SLOT, null)
            store.purgeSlot(activeSlot)
            AppLockState.chatsOpen.value = false
            publish()
            restart()
        } else {
            if (activeSlot != DEFAULT_SLOT) {
                store.putString(KEY_ACTIVE_SLOT, DEFAULT_SLOT)
                store.putString(KEY_PREVIOUS_SLOT, null)
                store.purgeSlot(activeSlot)
                publish()
                restart()
            } else {
                publish()
            }
        }
    }

    @Synchronized
    override fun switchTo(userId: UserId) {
        val target = loadEntries().firstOrNull { it.userId == userId.value } ?: return
        if (target.slotId == activeSlot) return
        // If we were in an unused "add account" slot, clean it up before jumping back.
        val currentHasEntry = loadEntries().any { it.slotId == activeSlot }
        if (!currentHasEntry && activeSlot != DEFAULT_SLOT) {
            store.purgeSlot(activeSlot)
        }
        store.putString(KEY_ACTIVE_SLOT, target.slotId)
        store.putString(KEY_PREVIOUS_SLOT, null)
        AppLockState.chatsOpen.value = false
        publish()
        restart()
    }

    @Synchronized
    override fun addAccount() {
        val entries = loadEntries()
        if (entries.size >= MAX_ACCOUNTS) return
        val currentHasEntry = entries.any { it.slotId == activeSlot }
        if (currentHasEntry) {
            store.putString(KEY_PREVIOUS_SLOT, activeSlot)
        }
        val nextSlot = newSlotId()
        store.putString(KEY_ACTIVE_SLOT, nextSlot)
        AppLockState.chatsOpen.value = false
        publish()
        restart()
    }

    @Synchronized
    override fun cancelAddAccount() {
        val entries = loadEntries()
        val prev = store.getString(KEY_PREVIOUS_SLOT)
        val target = entries.firstOrNull { it.slotId == prev } ?: entries.firstOrNull() ?: return
        if (target.slotId == activeSlot) {
            store.putString(KEY_PREVIOUS_SLOT, null)
            publish()
            return
        }
        if (activeSlot != DEFAULT_SLOT && entries.none { it.slotId == activeSlot }) {
            store.purgeSlot(activeSlot)
        }
        store.putString(KEY_ACTIVE_SLOT, target.slotId)
        store.putString(KEY_PREVIOUS_SLOT, null)
        AppLockState.chatsOpen.value = false
        publish()
        restart()
    }

    private fun loadEntries(): List<SavedAccountEntry> {
        val raw = store.getString(KEY_ENTRIES) ?: return emptyList()
        return runCatching { json.decodeFromString(ListSerializer(SavedAccountEntry.serializer()), raw) }
            .getOrDefault(emptyList())
    }

    private fun saveEntries(entries: List<SavedAccountEntry>) {
        store.putString(KEY_ENTRIES, json.encodeToString(ListSerializer(SavedAccountEntry.serializer()), entries))
    }

    private fun publish() {
        val entries = loadEntries()
        val prev = store.getString(KEY_PREVIOUS_SLOT)
        val mapped = entries
            .sortedWith(
                compareByDescending<SavedAccountEntry> { it.slotId == activeSlot }
                    .thenByDescending { it.slotId == prev }
                    .thenBy { it.addedAtMs },
            )
            .map { e ->
                SavedAccount(
                    userId = UserId(e.userId),
                    username = e.username,
                    displayName = e.displayName,
                    email = e.email,
                    photo = e.avatarPath?.let { MediaRef("avatars/$it") },
                    active = e.slotId == activeSlot,
                )
            }
        _accounts.value = mapped
        _canAddMore.value = entries.size < MAX_ACCOUNTS
        _canReturnToPrevious.value = entries.isNotEmpty() && entries.none { it.slotId == activeSlot }
    }

    companion object {
        const val DEFAULT_SLOT = "default"
        const val MAX_ACCOUNTS = 5
        private const val KEY_ACTIVE_SLOT = "active_slot"
        private const val KEY_PREVIOUS_SLOT = "previous_slot"
        private const val KEY_ENTRIES = "entries"

        fun scopedNameFor(slotId: String, base: String): String {
            if (slotId == DEFAULT_SLOT) return base
            return if (base.endsWith(".db")) {
                "${base.removeSuffix(".db")}_$slotId.db"
            } else {
                "${base}_$slotId"
            }
        }

        fun restartProcess(context: Context) {
            runCatching { androidx.core.app.NotificationManagerCompat.from(context).cancelAll() }
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            context.startActivity(launch)
            Runtime.getRuntime().exit(0)
        }
    }
}
