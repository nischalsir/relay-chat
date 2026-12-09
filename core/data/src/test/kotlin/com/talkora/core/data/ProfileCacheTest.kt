package com.talkora.core.data

import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.NoteSong
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.SocialKind
import com.talkora.core.contracts.SocialLink
import com.talkora.core.contracts.UserId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class ProfileCacheTest {
    @Test
    fun `profile round-trips with cover photo, avatar, bio, verified time, and social links`() {
        val original = Profile(
            id = UserId("user-42"),
            username = "alex",
            displayName = "Alex Rivera",
            bio = "Coffee and code",
            photo = MediaRef("avatars/user-42/p1.webp"),
            usernameChangedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            accentColor = "#5B65F5",
            coverPhoto = MediaRef("covers/user-42/bg1.webp"),
            verifiedAt = Instant.ofEpochMilli(1_710_000_000_000L),
            socialLinks = listOf(
                SocialLink(SocialKind.INSTAGRAM, "alex.ig"),
                SocialLink(SocialKind.FACEBOOK, "alex.fb"),
                SocialLink(SocialKind.OTHER, "https://wa.me/9779800000000"),
            ),
            song = NoteSong(
                title = "Sajni",
                artist = "Arijit Singh",
                artworkUrl = "https://lh3.googleusercontent.com/example",
                previewUrl = "https://music.youtube.com/watch?v=k3g_QW2sA0M",
                startMs = 15_000,
                clipDurationMs = 30_000,
            ),
            nameStyle = "aurora",
        )

        val encoded = ProfileCacheCodec.encodeProfile(original)
        val decoded = ProfileCacheCodec.decodeProfile(encoded)

        assertEquals(original, decoded)
    }

    @Test
    fun `profile list round-trips and ignores malformed payloads`() {
        val list = listOf(
            Profile(
                id = UserId("u1"),
                username = "sam",
                displayName = "Sam",
                bio = "",
                photo = null,
                coverPhoto = null,
            ),
        )
        assertEquals(list, ProfileCacheCodec.decodeProfileList(ProfileCacheCodec.encodeProfileList(list)))
        assertNull(ProfileCacheCodec.decodeProfile("{not-json"))
    }
}
