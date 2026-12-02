package com.talkora.core.contracts

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [afterMs]: how long the app may be away before it asks again. 0 means at once. */
data class AppLockSetting(val enabled: Boolean, val afterMs: Long)

/** Kept on this device. */
interface PrivacyLocks {
    val app: StateFlow<AppLockSetting>
    /** Hidden from the chat list, behind the lock; their notifications say nothing. */
    val chats: StateFlow<Set<String>>
    fun setApp(setting: AppLockSetting)
    fun setChatLocked(id: ConversationId, locked: Boolean)
}

/** Whether the app is locked right now. */
object AppLockState {
    val locked = MutableStateFlow(false)
    /** Locked chats were opened with a fingerprint during this visit. */
    val chatsOpen = MutableStateFlow(false)
}
