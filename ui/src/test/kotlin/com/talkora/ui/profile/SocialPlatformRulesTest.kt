package com.talkora.ui.profile

import com.talkora.core.contracts.SocialKind
import com.talkora.core.contracts.SocialLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialPlatformRulesTest {
    private fun other(url: String) = SocialLink(SocialKind.OTHER, url)

    @Test
    fun newPlatformsAcceptNamesAndPastedLinks() {
        assertEquals(other("https://www.tiktok.com/@dance.cat"), SocialLinkRules.normalize(SocialPlatform.TIKTOK, "@dance.cat"))
        assertEquals(other("https://www.tiktok.com/@dance.cat"), SocialLinkRules.normalize(SocialPlatform.TIKTOK, "https://www.tiktok.com/@dance.cat?lang=en"))
        assertEquals(other("https://x.com/relay_app"), SocialLinkRules.normalize(SocialPlatform.X, "relay_app"))
        assertEquals(other("https://x.com/relay_app"), SocialLinkRules.normalize(SocialPlatform.X, "https://twitter.com/relay_app/"))
        assertEquals(other("https://www.youtube.com/@relay"), SocialLinkRules.normalize(SocialPlatform.YOUTUBE, "@relay"))
        assertEquals(other("https://www.youtube.com/channel/UC123abc"), SocialLinkRules.normalize(SocialPlatform.YOUTUBE, "youtube.com/channel/UC123abc"))
        assertEquals(other("https://www.linkedin.com/in/jane-doe"), SocialLinkRules.normalize(SocialPlatform.LINKEDIN, "https://www.linkedin.com/in/jane-doe/"))
        assertEquals(other("https://www.linkedin.com/in/jane-doe"), SocialLinkRules.normalize(SocialPlatform.LINKEDIN, "jane-doe"))
        assertEquals(other("https://github.com/octocat"), SocialLinkRules.normalize(SocialPlatform.GITHUB, "github.com/octocat"))
        assertEquals(other("https://example.com"), SocialLinkRules.normalize(SocialPlatform.WEBSITE, "example.com"))
        assertEquals(SocialLink(SocialKind.INSTAGRAM, "john.doe"), SocialLinkRules.normalize(SocialPlatform.INSTAGRAM, "@john.doe"))
    }

    @Test
    fun aLinkFromAnotherSiteIsRejected() {
        assertNull(SocialLinkRules.normalize(SocialPlatform.TIKTOK, "https://instagram.com/someone"))
        assertNull(SocialLinkRules.normalize(SocialPlatform.YOUTUBE, "youtube.com/watch?v=abc"))
        assertNull(SocialLinkRules.normalize(SocialPlatform.GITHUB, "two words"))
        assertNull(SocialLinkRules.normalize(SocialPlatform.X, "javascript:alert(1)"))
        assertNull(SocialLinkRules.normalize(SocialPlatform.LINKEDIN, "linkedin.com/feed"))
    }

    @Test
    fun savedLinksAreRecognisedAgain() {
        assertEquals(SocialPlatform.TIKTOK, SocialLinkRules.platformOf(other("https://www.tiktok.com/@a")))
        assertEquals(SocialPlatform.X, SocialLinkRules.platformOf(other("https://twitter.com/a")))
        assertEquals(SocialPlatform.YOUTUBE, SocialLinkRules.platformOf(other("https://m.youtube.com/@a")))
        assertEquals(SocialPlatform.WEBSITE, SocialLinkRules.platformOf(other("https://notyoutube.com/a")))
        assertEquals(SocialPlatform.INSTAGRAM, SocialLinkRules.platformOf(SocialLink(SocialKind.INSTAGRAM, "a")))
        assertEquals("@dance.cat", SocialLinkRules.shown(other("https://www.tiktok.com/@dance.cat")))
        assertEquals("@relay_app", SocialLinkRules.shown(other("https://x.com/relay_app")))
        assertEquals("octocat", SocialLinkRules.shown(other("https://github.com/octocat")))
        // What the editor shows turns back into the same link.
        listOf(
            other("https://www.tiktok.com/@dance.cat"),
            other("https://www.youtube.com/channel/UC123abc"),
            other("https://www.linkedin.com/in/jane-doe"),
            other("https://example.com/me"),
            SocialLink(SocialKind.FACEBOOK, "zuck"),
        ).forEach { link ->
            val draft = SocialLinkRules.draft(link)
            assertEquals(link, SocialLinkRules.normalize(draft.platform, draft.text))
        }
    }

    @Test
    fun atMostTwoLinksAndNoPlatformTwice() {
        val ok = SocialLinkRules.check(
            listOf(SocialDraft(SocialPlatform.INSTAGRAM, "a.b"), SocialDraft(SocialPlatform.GITHUB, "octocat"), SocialDraft(SocialPlatform.X, " ")),
        )
        assertTrue(ok.errors.isEmpty())
        assertEquals(2, ok.links.size)

        val tooMany = SocialLinkRules.check(
            listOf(
                SocialDraft(SocialPlatform.INSTAGRAM, "a.b"),
                SocialDraft(SocialPlatform.GITHUB, "octocat"),
                SocialDraft(SocialPlatform.X, "relay"),
            ),
        )
        assertEquals(setOf(2), tooMany.errors.keys)

        // A website link that is really a TikTok profile still counts as TikTok.
        val twice = SocialLinkRules.check(
            listOf(SocialDraft(SocialPlatform.TIKTOK, "@cat"), SocialDraft(SocialPlatform.WEBSITE, "https://tiktok.com/@dog")),
        )
        assertEquals(setOf(1), twice.errors.keys)

        val bad = SocialLinkRules.check(listOf(SocialDraft(SocialPlatform.YOUTUBE, "not a link")))
        assertEquals(setOf(0), bad.errors.keys)
        assertEquals(2, SocialLinkRules.MAX)
    }
}
