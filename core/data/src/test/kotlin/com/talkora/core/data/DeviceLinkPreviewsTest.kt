package com.talkora.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLinkPreviewsTest {
    @Test
    fun `extracts YouTube video IDs from watch, short links, shorts, and live URLs`() {
        assertEquals("dQw4w9WgXcQ", LinkPreviewParser.youtubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s"))
        assertEquals("dQw4w9WgXcQ", LinkPreviewParser.youtubeVideoId("https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertEquals("dQw4w9WgXcQ", LinkPreviewParser.youtubeVideoId("https://youtube.com/shorts/dQw4w9WgXcQ?feature=share"))
        assertEquals("dQw4w9WgXcQ", LinkPreviewParser.youtubeVideoId("https://m.youtube.com/live/dQw4w9WgXcQ"))
        assertNull(LinkPreviewParser.youtubeVideoId("https://example.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun `parses HTML meta tags with reversed attributes, apostrophes, and hex emoji entities`() {
        val html = """
            <html><head>
              <meta content="Alice's Reel &#x1f525; &amp; Chill" property="og:title" />
              <meta name='twitter:description' content='Watch "Behind the Scenes" now &#8212; full clip!' />
              <meta property="og:image:secure_url" content="https://cdn.example.com/reel-thumb.jpg?a=1&amp;b=2" />
              <meta property="og:site_name" content="Instagram" />
            </head></html>
        """.trimIndent()

        val parsed = LinkPreviewParser.parseHtml(html, "https://www.instagram.com/reel/C8xYz1234/")
        assertNotNull(parsed)
        assertEquals("Alice's Reel 🔥 & Chill", parsed!!.title)
        assertEquals("Watch \"Behind the Scenes\" now — full clip!", parsed.description)
        assertEquals("https://cdn.example.com/reel-thumb.jpg?a=1&b=2", parsed.imageUrl)
        assertEquals("Instagram Reel", LinkPreviewParser.friendlySiteName("https://www.instagram.com/reel/C8xYz1234/", parsed.site))
    }

    @Test
    fun `builds GitHub repository fallback card and friendly site names`() {
        val gh = LinkPreviewParser.githubFallback("https://github.com/torvalds/linux")
        assertNotNull(gh)
        assertEquals("torvalds/linux", gh!!.title)
        assertEquals("https://opengraph.githubassets.com/1/torvalds/linux", gh.imageUrl)
        assertEquals("GitHub", LinkPreviewParser.friendlySiteName("https://github.com/torvalds/linux", null))
        assertEquals("Facebook Reel", LinkPreviewParser.friendlySiteName("https://www.facebook.com/reel/1234567890", "Facebook"))
        assertEquals("Facebook Reel", LinkPreviewParser.friendlySiteName("https://fb.watch/abc123/", null))
        assertEquals("YouTube Shorts", LinkPreviewParser.friendlySiteName("https://youtube.com/shorts/dQw4w9WgXcQ", "YouTube"))
    }

    @Test
    fun `detects generic login walls without real description`() {
        val wall = LinkPreviewParser.ParsedMeta(title = "Log in to Facebook", description = null, site = "Facebook", imageUrl = null)
        assertTrue(LinkPreviewParser.isLowQualityWall(wall, "https://www.facebook.com/reel/123"))

        val realReel = LinkPreviewParser.ParsedMeta(
            title = "Amazing street food in Kathmandu",
            description = "24K likes, 120 comments",
            site = "Instagram",
            imageUrl = "https://scontent.cdninstagram.com/thumb.jpg",
        )
        assertFalse(LinkPreviewParser.isLowQualityWall(realReel, "https://www.instagram.com/reel/abc"))
    }
}
