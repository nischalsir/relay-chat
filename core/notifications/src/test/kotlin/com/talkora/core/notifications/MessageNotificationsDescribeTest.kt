package com.talkora.core.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageNotificationsDescribeTest {

    @Test
    fun describe_storyReactionUsesPreviewOrFallback() {
        assertEquals("Reacted ❤️ to your story", MessageNotifications.describe("story_react", "Reacted ❤️ to your story"))
        assertEquals("Reacted to your story", MessageNotifications.describe("story_react", ""))
    }

    @Test
    fun describe_stripsStoryReplyHeader() {
        assertEquals("Replied to your story: So cool!", MessageNotifications.describe("image", "[relay-story-reply:photo]\nSo cool!"))
        assertEquals("Replied to your story", MessageNotifications.describe("text", "[relay-story-reply:text:Hello]\n"))
    }

    @Test
    fun describe_formatsMediaAndHiddenPreviews() {
        assertEquals("\uD83D\uDCF7 Photo", MessageNotifications.describe("image", ""))
        assertEquals("\uD83D\uDCF7 Sunset", MessageNotifications.describe("image", "Sunset"))
        assertEquals("\uD83C\uDFA4 Voice message", MessageNotifications.describe("voice", ""))
        assertEquals("New message", MessageNotifications.describe(null, ""))
        assertEquals("Hello there", MessageNotifications.describe("text", "Hello there"))
    }
}
