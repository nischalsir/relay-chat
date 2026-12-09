package com.talkora.ui.stories

import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.NoteSong
import com.talkora.core.testing.InMemoryBackend
import com.talkora.core.testing.InMemoryExtrasRepository
import com.talkora.ui.conversation.MessageTranslator
import com.talkora.ui.conversation.StoryReplyCodec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAndSmartToolsTest {

    @Test
    fun translatorDefaultsDevanagariToEnglishAndLatinToNepali() {
        assertEquals("en", MessageTranslator.defaultTargetFor("नमस्ते, के छ खबर?"))
        assertEquals("en", MessageTranslator.defaultTargetFor("Hello नमस्ते"))
        assertEquals("ne", MessageTranslator.defaultTargetFor("Hey, how are you doing?"))
        assertEquals("Nepali", MessageTranslator.labelFor("ne"))
        assertEquals("English", MessageTranslator.labelFor("en"))
    }

    @Test
    fun noteSupportsSongOnlyAndSongWithTextAndCloseFriendsAudience() = runTest {
        val backend = InMemoryBackend(backgroundScope)
        val extras = InMemoryExtrasRepository(backend)
        val song = NoteSong(
            title = "Resham Firiri",
            artist = "Nepali Folk",
            artworkUrl = "https://example.com/art.jpg",
            previewUrl = "https://example.com/preview.m4a",
            startMs = 5_000,
        )

        // Song-only note should succeed and auto-fill display text with song title.
        val res1 = extras.setStatusNote(note = "", closeFriendsOnly = true, song = song)
        assertTrue(res1 is AppResult.Success)
        val saved1 = extras.notes.value[backend.me.id]
        assertNotNull(saved1)
        assertEquals("🎵 Resham Firiri", saved1!!.text)
        assertEquals("close_friends", saved1.audience)
        assertEquals(song, saved1.song)

        // Song + custom text note preserves custom text.
        val res2 = extras.setStatusNote(note = "Late night vibes", closeFriendsOnly = false, song = song)
        assertTrue(res2 is AppResult.Success)
        val saved2 = extras.notes.value[backend.me.id]
        assertEquals("Late night vibes", saved2!!.text)
        assertEquals("friends", saved2.audience)
        assertEquals(song, saved2.song)

        // Empty text + null song clears note.
        val res3 = extras.setStatusNote(note = "", closeFriendsOnly = false, song = null)
        assertTrue(res3 is AppResult.Success)
        assertNull(extras.notes.value[backend.me.id])
    }

    @Test
    fun storyReplyCodecRoundTripsMediaReply() {
        val encoded = StoryReplyCodec.encodeMediaReply(isVideo = true, reply = "So cool!")
        val parsed = StoryReplyCodec.parse(encoded)
        assertNotNull(parsed)
        assertEquals("video", parsed!!.kind)
        assertEquals("So cool!", parsed.replyText)
    }

    @Test
    fun onlineMusicEngineExtractsYouTubeVideoIdsAndRejectsLegacyItunesUrls() {
        assertEquals("dQw4w9WgXcQ", OnlineMusicEngine.extractYouTubeVideoId("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", OnlineMusicEngine.extractYouTubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=30"))
        assertEquals("dQw4w9WgXcQ", OnlineMusicEngine.extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ"))
        assertNull(OnlineMusicEngine.extractYouTubeVideoId("https://audio-ssl.itunes.apple.com/itunes-assets/preview.m4a"))
        assertTrue(OnlineMusicEngine.isYouTubeTrackUrl(OnlineMusicEngine.canonicalTrackUrl("dQw4w9WgXcQ")))
    }

    @Test
    fun onlineMusicEngineParsesDurationAndInnerTubeResponsiveSongs() {
        assertEquals(225, OnlineMusicEngine.parseDurationSeconds("3:45"))
        assertEquals(3730, OnlineMusicEngine.parseDurationSeconds("1:02:10"))
        assertNull(OnlineMusicEngine.parseDurationSeconds("Song"))

        val sampleJson = org.json.JSONObject(
            """
            {
              "contents": {
                "musicResponsiveListItemRenderer": {
                  "playlistItemData": { "videoId": "abc123XYZ_9" },
                  "flexColumns": [
                    {
                      "musicResponsiveListItemFlexColumnRenderer": {
                        "text": { "runs": [ { "text": "Hataarindai Bataasindai" } ] }
                      }
                    },
                    {
                      "musicResponsiveListItemFlexColumnRenderer": {
                        "text": {
                          "runs": [
                            { "text": "Song" },
                            { "text": " • " },
                            { "text": "Sajjan Raj Vaidya", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC12345" } } },
                            { "text": " • " },
                            { "text": "4:21" }
                          ]
                        }
                      }
                    }
                  ],
                  "thumbnail": {
                    "musicThumbnailRenderer": {
                      "thumbnail": {
                        "thumbnails": [
                          { "url": "https://lh3.googleusercontent.com/art=w120-h120-l90-rj" }
                        ]
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )
        val parsed = OnlineMusicEngine.parseSongRenderers(sampleJson)
        assertEquals(1, parsed.size)
        val song = parsed.first()
        assertEquals("Hataarindai Bataasindai", song.title)
        assertEquals("Sajjan Raj Vaidya", song.artist)
        assertEquals("https://music.youtube.com/watch?v=abc123XYZ_9", song.previewUrl)
        assertEquals("https://lh3.googleusercontent.com/art=w544-h544-l90-rj", song.artworkUrl)
        assertEquals(261_000L, song.durationMs)
    }

    @Test
    fun chunkedRangeDataSourceParsesContentRangeTotal() {
        assertEquals(
            3456789L,
            ChunkedRangeDataSource.parseContentRangeTotal(mapOf("Content-Range" to listOf("bytes 0-524287/3456789"))),
        )
        assertEquals(
            androidx.media3.common.C.LENGTH_UNSET.toLong(),
            ChunkedRangeDataSource.parseContentRangeTotal(emptyMap()),
        )
    }

    @Test
    fun musicStickerHitTestingAndStyleCyclingWork() {
        val sticker = MusicSticker(
            title = "Hataarindai Bataasindai",
            artist = "Sajjan Raj Vaidya",
            x = 0.5f,
            y = 0.7f,
            scale = 1f,
            rotation = 0f,
            variant = MusicStickerVariant.DARK_CARD,
        )
        assertEquals(MusicStickerVariant.LIGHT_CARD, sticker.nextVariant())
        assertEquals(MusicStickerVariant.ALBUM_SQUARE, sticker.copy(variant = MusicStickerVariant.LIGHT_CARD).nextVariant())
        assertEquals(MusicStickerVariant.COMPACT_PILL, sticker.copy(variant = MusicStickerVariant.ALBUM_SQUARE).nextVariant())
        assertEquals(MusicStickerVariant.VINYL, sticker.copy(variant = MusicStickerVariant.COMPACT_PILL).nextVariant())
        assertEquals(MusicStickerVariant.DARK_CARD, sticker.copy(variant = MusicStickerVariant.VINYL).nextVariant())

        // AUDIO_ONLY never hit-tests on canvas.
        assertTrue(!StoryArt.hitMusicSticker(sticker.copy(variant = MusicStickerVariant.AUDIO_ONLY), androidx.compose.ui.geometry.Offset(540f, 1344f), 1080f, 1920f))

        // Center of sticker hits; far corner misses.
        assertTrue(StoryArt.hitMusicSticker(sticker, androidx.compose.ui.geometry.Offset(540f, 1344f), 1080f, 1920f))
        assertTrue(!StoryArt.hitMusicSticker(sticker, androidx.compose.ui.geometry.Offset(40f, 40f), 1080f, 1920f))

        // Rotated 90 degrees: vertical offset within half-width hits, horizontal offset beyond half-height misses.
        val rotated = sticker.copy(rotation = 90f)
        assertTrue(StoryArt.hitMusicSticker(rotated, androidx.compose.ui.geometry.Offset(540f, 1344f + 220f), 1080f, 1920f))
        assertTrue(!StoryArt.hitMusicSticker(rotated, androidx.compose.ui.geometry.Offset(540f + 220f, 1344f), 1080f, 1920f))
    }

    @Test
    fun savedMusicStoreRoundTripsTracks() {
        val tracks = listOf(
            NoteSong(
                title = "Megalomaniac",
                artist = "KMFDM",
                artworkUrl = "https://example.com/art.jpg",
                previewUrl = "https://music.youtube.com/watch?v=abc123XYZ_9",
                durationMs = 259_000L,
            ),
        )
        val encoded = SavedMusicStore.encode(tracks)
        val decoded = SavedMusicStore.decode(encoded)
        assertEquals(1, decoded.size)
        assertEquals("Megalomaniac", decoded.first().title)
        assertEquals("KMFDM", decoded.first().artist)
        assertEquals(259_000L, decoded.first().durationMs)
    }

    @Test
    fun keyboardEmojiExtractionAcceptsAnyEmojiAndIgnoresSearchWords() {
        assertEquals("🫶", com.talkora.ui.conversation.extractKeyboardEmoji("🫶"))
        assertEquals("🇳🇵", com.talkora.ui.conversation.extractKeyboardEmoji("🇳🇵"))
        assertEquals("❤️‍🔥", com.talkora.ui.conversation.extractKeyboardEmoji("❤️‍🔥"))
        assertNull(com.talkora.ui.conversation.extractKeyboardEmoji("heart"))
        assertNull(com.talkora.ui.conversation.extractKeyboardEmoji(""))
    }
}
