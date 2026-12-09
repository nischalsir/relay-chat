package com.talkora.ui.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardDesignsTest {
    @Test
    fun threeFreeAndThreeVerifiedDesigns() {
        assertEquals(listOf("mint", "bloom", "pop"), CardDesign.entries.filter { !it.premium }.map { it.key })
        assertEquals(listOf("code", "gold", "silver"), CardDesign.entries.filter { it.premium }.map { it.key })
    }

    @Test
    fun unknownKeysFallBackToMint() {
        assertEquals(CardDesign.GOLD, CardDesigns.fromKey("gold"))
        assertEquals(CardDesign.MINT, CardDesigns.fromKey("rainbow"))
        assertEquals(CardDesign.MINT, CardDesigns.fromKey(null))
    }

    @Test
    fun lapsedVerifiedShowsMintButKeepsTheChoice() {
        assertEquals(CardDesign.GOLD, CardDesigns.shown(CardDesign.GOLD, verified = true))
        assertEquals(CardDesign.MINT, CardDesigns.shown(CardDesign.GOLD, verified = false))
        assertEquals(CardDesign.POP, CardDesigns.shown(CardDesign.POP, verified = false))
    }

    @Test
    fun onlyVerifiedDesignsLock() {
        assertTrue(CardDesigns.locked(CardDesign.SILVER, verified = false))
        assertFalse(CardDesigns.locked(CardDesign.SILVER, verified = true))
        assertFalse(CardDesigns.locked(CardDesign.BLOOM, verified = false))
    }

    @Test
    fun initialsForThePhotoPlaceholder() {
        assertEquals("MJ", initialsOf("maggie  jones lee"))
        assertEquals("R", initialsOf("  "))
    }

    @Test
    fun theCodeHoldsThePublicCardLink() {
        assertEquals("https://relay-chat-1fg.pages.dev/u/maggie", Invite.webLink("maggie"))
        assertEquals("maggie", Invite.username(Invite.webLink("maggie")))
    }
}
