package com.talkora.core.contracts

import kotlinx.coroutines.flow.StateFlow

/**
 * Data saver, kept on this device. While it is on and the phone is on mobile data (or any connection Android calls
 * metered): photos, videos and documents wait for a tap instead of downloading by themselves, and calls send a lighter
 * picture and sound. On Wi-Fi nothing changes. Voice messages still download by themselves: they are small, and a
 * voice message that waits for a tap before it can play is worse than the little data it uses.
 */
interface DataSaver {
    val on: StateFlow<Boolean>
    fun set(on: Boolean)

    /** True when data saver is on and the phone is on a metered connection right now. */
    fun savingNow(): Boolean
}
