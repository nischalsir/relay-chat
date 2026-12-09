package com.talkora.ui.profile

import com.talkora.core.contracts.SocialKind
import com.talkora.core.contracts.SocialLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SocialLinkRulesTest {
    @Test
    fun instagramAcceptsNamesHandlesAndPastedLinks() {
        assertEquals("john.doe", SocialLinkRules.normalize(SocialKind.INSTAGRAM, "john.doe"))
        assertEquals("john.doe", SocialLinkRules.normalize(SocialKind.INSTAGRAM, " @john.doe "))
        assertEquals("john_doe", SocialLinkRules.normalize(SocialKind.INSTAGRAM, "https://www.instagram.com/john_doe/?igsh=abc123"))
        assertEquals("john_doe", SocialLinkRules.normalize(SocialKind.INSTAGRAM, "instagram.com/john_doe"))
    }

    @Test
    fun instagramRejectsJunk() {
        assertNull(SocialLinkRules.normalize(SocialKind.INSTAGRAM, ""))
        assertNull(SocialLinkRules.normalize(SocialKind.INSTAGRAM, "john doe"))
        assertNull(SocialLinkRules.normalize(SocialKind.INSTAGRAM, "javascript:alert(1)"))
    }

    @Test
    fun facebookTakesUsernameButNotProfilePhp() {
        assertEquals("zuck", SocialLinkRules.normalize(SocialKind.FACEBOOK, "https://m.facebook.com/zuck"))
        assertEquals("zuck", SocialLinkRules.normalize(SocialKind.FACEBOOK, "fb.com/zuck"))
        assertNull(SocialLinkRules.normalize(SocialKind.FACEBOOK, "https://www.facebook.com/profile.php?id=100"))
    }

    @Test
    fun otherNeedsAWebLink() {
        assertEquals("https://example.com", SocialLinkRules.normalize(SocialKind.OTHER, "example.com"))
        assertEquals("http://my.site/page?a=1", SocialLinkRules.normalize(SocialKind.OTHER, "http://my.site/page?a=1"))
        assertNull(SocialLinkRules.normalize(SocialKind.OTHER, "intent://evil#Intent;end"))
        assertNull(SocialLinkRules.normalize(SocialKind.OTHER, "javascript:alert(1)"))
        assertNull(SocialLinkRules.normalize(SocialKind.OTHER, "localhost"))
        assertNull(SocialLinkRules.normalize(SocialKind.OTHER, "https://exa mple.com"))
    }

    @Test
    fun linksOpenAsWebPages() {
        assertEquals("https://instagram.com/a.b", SocialLinkRules.url(SocialLink(SocialKind.INSTAGRAM, "a.b")))
        assertEquals("https://facebook.com/zuck", SocialLinkRules.url(SocialLink(SocialKind.FACEBOOK, "zuck")))
        assertEquals("@a.b", SocialLinkRules.shown(SocialLink(SocialKind.INSTAGRAM, "a.b")))
        assertEquals("example.com/me", SocialLinkRules.shown(SocialLink(SocialKind.OTHER, "https://www.example.com/me/")))
        assertEquals("Instagram", SocialLinkRules.chipLabel(SocialLink(SocialKind.INSTAGRAM, "a.b")))
        assertEquals("Facebook", SocialLinkRules.chipLabel(SocialLink(SocialKind.FACEBOOK, "zuck")))
        assertEquals("WhatsApp", SocialLinkRules.chipLabel(SocialLink(SocialKind.OTHER, "https://wa.me/9779800000000")))
        assertEquals("YouTube", SocialLinkRules.chipLabel(SocialLink(SocialKind.OTHER, "https://youtube.com/@relay")))
        assertEquals("X", SocialLinkRules.chipLabel(SocialLink(SocialKind.OTHER, "https://x.com/relayapp")))
        assertEquals("Website", SocialLinkRules.chipLabel(SocialLink(SocialKind.OTHER, "https://www.example.com/me/")))
    }
}
