package com.talkora.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatThemesTest {
    @Test
    fun wordsCanBeReadAnywhereOnEveryBubble() {
        for (theme in ChatThemes.all) for (step in 0..10) {
            val shade = lerp(theme.from, theme.to, step / 10f)
            assertTrue("${theme.name} at $step: ${contrast(theme.text, shade)}", contrast(theme.text, shade) >= 4.5f)
        }
    }

    @Test
    fun accentsCanBeReadOnBothBackgrounds() {
        for (theme in ChatThemes.all) for (background in listOf(TalkoraLightColors.background, TalkoraDarkColors.background)) {
            val accent = readable(theme.from, background)
            assertTrue("${theme.name}: ${contrast(accent, background)}", contrast(accent, background) >= 4.5f)
            assertTrue("button of ${theme.name}", maxOf(contrast(Color.White, accent), contrast(Color.Black, accent)) >= 4.5f)
        }
    }

    @Test
    fun unknownChoicesFallBack() {
        assertEquals(ChatThemes.default, ChatThemes.of("gone"))
        assertEquals(ChatBackdrops.NONE, ChatBackdrops.of("gone").id)
        assertEquals(ChatThemes.all.size, ChatThemes.all.map { it.id }.toSet().size)
        assertEquals(ChatBackdrops.all.size, ChatBackdrops.all.map { it.id }.toSet().size)
    }

    @Test
    fun freeAndVerifiedThemesSplitCleanly() {
        assertTrue(!ChatThemes.default.verifiedOnly)
        assertTrue(ChatThemes.all.count { !it.verifiedOnly } >= 6)
        assertTrue(ChatThemes.all.count { it.verifiedOnly } >= 10)
    }
}
