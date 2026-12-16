package com.talkora.core.contracts

import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

/** This phone's chat backup. [on] means this phone makes the backups. */
data class BackupStatus(
    val on: Boolean = false,
    val lastMadeAt: Instant? = null,
    val sizeBytes: Long? = null,
    val running: Boolean = false,
)

/** How often this phone backs up by itself. */
enum class BackupFrequency(val days: Int, val label: String) {
    OFF(0, "Off"), DAILY(1, "Daily"), WEEKLY(7, "Weekly"), MONTHLY(30, "Monthly"),
}

/** When the automatic backup may run: how often, whether mobile data may be used, and whether to wait for charging. */
data class AutoBackup(
    val frequency: BackupFrequency = BackupFrequency.DAILY,
    val mobileData: Boolean = false,
    val onlyWhileCharging: Boolean = true,
)

/** A backup in the account that this phone could restore. */
data class BackupOffer(val madeAt: Instant?, val sizeBytes: Long?, val triesLeft: Int)

sealed interface RestoreOutcome {
    data class Restored(val messages: Int) : RestoreOutcome
    data class WrongPin(val triesLeft: Int) : RestoreOutcome
    /** Too many wrong PINs: the backup is gone. */
    data object Deleted : RestoreOutcome
}

/**
 * Encrypted backups of messages (not photos or videos), locked with a 6-digit PIN. Made by themselves as [auto] says
 * (daily on Wi-Fi while charging unless changed), or when asked. A new phone can restore them after signing in.
 */
interface ChatBackups {
    val status: StateFlow<BackupStatus>
    /** A backup to restore here, unless this phone makes its own or the person said not now. */
    val offer: StateFlow<BackupOffer?>
    /** Asks the server how things stand: at most once a day unless [force]d. */
    suspend fun refresh(force: Boolean = false)
    suspend fun turnOn(pin: String): AppResult<Unit>
    suspend fun changePin(pin: String): AppResult<Unit>
    suspend fun backUpNow(): AppResult<Unit>
    /** Deletes the backup from the server. */
    suspend fun turnOff(): AppResult<Unit>
    suspend fun restore(pin: String): AppResult<RestoreOutcome>
    fun notNow()

    /** A backup on the server that this phone has not restored, even after "Not now": turning on would replace it. */
    val waiting: StateFlow<BackupOffer?> get() = offer

    /** The automatic backup's settings on this phone. */
    val auto: StateFlow<AutoBackup> get() = kotlinx.coroutines.flow.MutableStateFlow(AutoBackup())
    /** Saves new automatic-backup settings and plans the next backup by them. */
    fun setAuto(auto: AutoBackup) {}

    companion object {
        const val PIN_LENGTH = 6
        fun isPin(pin: String) = pin.length == PIN_LENGTH && pin.all { it in '0'..'9' }
    }
}
