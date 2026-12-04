package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.ChineseConverter
import com.ibm.icu.text.Transliterator
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CacheLookupTest {

    private val icuLock = Any()
    private val toTraditional by lazy { Transliterator.getInstance("Simplified-Traditional") }
    private val toSimplified by lazy { Transliterator.getInstance("Traditional-Simplified") }

    @Before
    fun setUp() {
        ChineseConverter.jvmOverride = { text, traditional ->
            synchronized(icuLock) {
                if (traditional) toTraditional.transliterate(text) else toSimplified.transliterate(text)
            }
        }
    }

    @After
    fun tearDown() {
        ChineseConverter.jvmOverride = null
    }

    @Test
    fun `isSpotifyTrackId accepts 22-char alphanumeric ids and rejects others`() {
        assertTrue(isSpotifyTrackId("4uLU6hMCjMI75M1A2tKUQC"))
        assertTrue(isSpotifyTrackId("0123456789abcdefghijkl"))

        assertFalse(isSpotifyTrackId("spotify:track:4uLU6hMCjMI75M1A2tKUQC"))
        assertFalse(isSpotifyTrackId("4uLU6hMCjMI75M1A2tKUQ")) // 21 chars
        assertFalse(isSpotifyTrackId("4uLU6hMCjMI75M1A2tKUQCX")) // 23 chars
        assertFalse(isSpotifyTrackId("123456789")) // numeric queue id
        assertFalse(isSpotifyTrackId(""))
        assertFalse(isSpotifyTrackId("4uLU6hMCjMI75M1A2tKUQ-"))
    }

    @Test
    fun `cacheMatchesTrack ignores title case and surrounding whitespace`() {
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "  Shape Of You ",
                entityArtist = "Ed Sheeran",
                entityDurationMs = 233_000L,
                title = "shape of you",
                artist = "Ed Sheeran",
                durationMs = 233_000L
            )
        )
        assertFalse(
            cacheMatchesTrack(
                entityTitle = "Shape of You",
                entityArtist = "Ed Sheeran",
                entityDurationMs = 233_000L,
                title = "Perfect",
                artist = "Ed Sheeran",
                durationMs = 233_000L
            )
        )
        assertFalse(
            cacheMatchesTrack(
                entityTitle = "   ",
                entityArtist = "Ed Sheeran",
                entityDurationMs = 233_000L,
                title = "   ",
                artist = "Ed Sheeran",
                durationMs = 233_000L
            )
        )
    }

    @Test
    fun `cacheMatchesTrack enforces 3000ms duration tolerance unless either duration is 0`() {
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "Song",
                entityArtist = "Artist",
                entityDurationMs = 200_000L,
                title = "Song",
                artist = "Artist",
                durationMs = 202_900L
            )
        )
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "Song",
                entityArtist = "Artist",
                entityDurationMs = 200_000L,
                title = "Song",
                artist = "Artist",
                durationMs = 203_000L
            )
        )
        assertFalse(
            cacheMatchesTrack(
                entityTitle = "Song",
                entityArtist = "Artist",
                entityDurationMs = 200_000L,
                title = "Song",
                artist = "Artist",
                durationMs = 203_500L
            )
        )
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "Song",
                entityArtist = "Artist",
                entityDurationMs = 0L,
                title = "Song",
                artist = "Artist",
                durationMs = 240_000L
            )
        )
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "Song",
                entityArtist = "Artist",
                entityDurationMs = 240_000L,
                title = "Song",
                artist = "Artist",
                durationMs = 0L
            )
        )
    }

    @Test
    fun `cacheMatchesTrack matches shared or first artists and rejects different ones`() {
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "珊瑚海",
                entityArtist = "Jay Chou, Lara",
                entityDurationMs = 250_000L,
                title = "珊瑚海",
                artist = "Jay Chou",
                durationMs = 250_000L
            )
        )
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "珊瑚海",
                entityArtist = "Jay Chou",
                entityDurationMs = 250_000L,
                title = "珊瑚海",
                artist = "Jay Chou, Lara",
                durationMs = 250_000L
            )
        )
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "千里之外",
                entityArtist = "周杰伦、费玉清",
                entityDurationMs = 256_000L,
                title = "千里之外",
                artist = "周杰伦",
                durationMs = 256_000L
            )
        )
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "千里之外",
                entityArtist = "周杰伦",
                entityDurationMs = 256_000L,
                title = "千里之外",
                artist = "周杰伦、费玉清",
                durationMs = 256_000L
            )
        )
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "Duet",
                entityArtist = "Jay Chou, Lara",
                entityDurationMs = 200_000L,
                title = "Duet",
                artist = "Jay Chou & Gary",
                durationMs = 200_000L
            )
        )
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "Duet",
                entityArtist = "Jay Chou feat. Lara",
                entityDurationMs = 200_000L,
                title = "Duet",
                artist = "Jay Chou ft. Gary",
                durationMs = 200_000L
            )
        )
        assertFalse(
            cacheMatchesTrack(
                entityTitle = "Song",
                entityArtist = "Jay Chou",
                entityDurationMs = 200_000L,
                title = "Song",
                artist = "JJ Lin",
                durationMs = 200_000L
            )
        )
        assertFalse(
            cacheMatchesTrack(
                entityTitle = "Song",
                entityArtist = "",
                entityDurationMs = 200_000L,
                title = "Song",
                artist = "Jay Chou",
                durationMs = 200_000L
            )
        )
    }

    @Test
    fun `cacheMatchesTrack matches Simplified and Traditional Chinese titles and artists`() {
        assertTrue(
            cacheMatchesTrack(
                entityTitle = "最佳损友",
                entityArtist = "陈奕迅",
                entityDurationMs = 234_000L,
                title = "最佳損友",
                artist = "陳奕迅",
                durationMs = 234_000L
            )
        )
    }
}
