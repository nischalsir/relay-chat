package com.talkora.core.testing

import com.talkora.core.contracts.AppLockSetting
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.PrivacyLocks
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class InMemoryLocks : PrivacyLocks {
    override val app = MutableStateFlow(AppLockSetting(false, 0))
    override val chats = MutableStateFlow(emptySet<String>())
    override fun setApp(setting: AppLockSetting) { app.value = setting }
    override fun setChatLocked(id: ConversationId, locked: Boolean) = chats.update { if (locked) it + id.value else it - id.value }
}
