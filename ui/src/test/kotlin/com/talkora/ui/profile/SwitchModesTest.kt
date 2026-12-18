package com.talkora.ui.profile

import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.MyChannel
import org.junit.Assert.assertEquals
import org.junit.Test

class SwitchModesTest {
    private val club = MyChannel(ConversationId("c1"), "Kathmandu Book Club", 12)
    private val clubMode = AppMode.Channel(ConversationId("c1"), "Kathmandu Book Club", 12)

    @Test fun aNormalUserSeesNothingNew() {
        assertEquals(emptyList<AppMode>(), switchModes(admin = false, channels = emptyList()))
    }

    @Test fun anAdminWithoutChannels() {
        assertEquals(listOf(AppMode.Account, AppMode.Admin), switchModes(admin = true, channels = emptyList()))
    }

    @Test fun aChannelOwner() {
        assertEquals(listOf(AppMode.Account, clubMode), switchModes(admin = false, channels = listOf(club)))
    }

    @Test fun bothChannelAndAdmin() {
        assertEquals(listOf(AppMode.Account, clubMode, AppMode.Admin), switchModes(admin = true, channels = listOf(club)))
    }

    @Test fun subtitles() {
        assertEquals("Channel · 1 follower", modeSubtitle(AppMode.Channel(ConversationId("c"), "x", 1)))
        assertEquals("Channel · 12 followers", modeSubtitle(clubMode))
        assertEquals("Your chats and profile", modeSubtitle(AppMode.Account))
        assertEquals("Relay admin tools", modeSubtitle(AppMode.Admin))
    }
}
