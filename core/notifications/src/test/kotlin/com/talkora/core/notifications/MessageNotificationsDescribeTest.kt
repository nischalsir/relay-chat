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

    @Test
    fun describe_turnsGiftCodeIntoWords() {
        val raw = "[[RELAY_GIFT]]{\"id\":\"fireworks\",\"name\":\"Fireworks\",\"emoji\":\"🎆\",\"stars\":999,\"accent\":\"#6366F1\",\"tx\":\"b42016e1-1234\"}"
        val words = MessageNotifications.describe("text", raw)
        assertEquals("Sent you Fireworks 🎆 · 999 Stars", words)
        assertEquals(false, words.contains("tx") || words.contains("{"))
        assertEquals("Sent you Rose 🌹 · 1 Star: for you", MessageNotifications.describe("encrypted", "[[RELAY_GIFT]]{\"name\":\"Rose\",\"emoji\":\"🌹\",\"stars\":1,\"note\":\"for you\"}"))
        assertEquals("🎁 Sent you a gift", MessageNotifications.describe("text", "[[RELAY_GIFT]]{broken"))
        assertEquals("✨ Sent you a sticker", MessageNotifications.describe("text", "[[RELAY_STAR_STICKER:golden_star]]"))
        assertEquals("5,000 Stars", com.talkora.core.contracts.GiftText.stars(5000))
    }

    @Test
    fun describe_showsQuantityAndGroupRecipient() {
        val many = "[[RELAY_GIFT]]{\"id\":\"blooming_rose\",\"name\":\"Blooming Rose\",\"emoji\":\"🌹\",\"stars\":150,\"qty\":3,\"unit\":50,\"tx\":\"x\"}"
        assertEquals("Sent you Blooming Rose ×3 🌹 · 150 Stars", MessageNotifications.describe("text", many))
        val group = "[[RELAY_GIFT]]{\"id\":\"momo\",\"name\":\"Momo\",\"emoji\":\"🥟\",\"stars\":20,\"to\":\"u1\",\"toName\":\"Asha\",\"tx\":\"x\"}"
        assertEquals("Sent Momo 🥟 to Asha · 20 Stars", MessageNotifications.describe("text", group))
    }
}
