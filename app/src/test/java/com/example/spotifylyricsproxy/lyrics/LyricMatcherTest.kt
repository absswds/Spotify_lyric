package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.ChineseConverter
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.lyrics.lrclib.LyricsSearchRequest
import com.ibm.icu.text.Transliterator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LyricMatcherTest {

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
    fun `perfect match scores high`() {
        val candidate = LyricCandidate(
            trackName = "Shape of You",
            artistName = "Ed Sheeran",
            albumName = "Divide",
            durationMs = 233000,
            syncedLyrics = "[00:10.00]Test"
        )
        val result = LyricMatcher.score(
            candidate, "Shape of You", "Ed Sheeran", "Divide", 233000
        )
        assertTrue(result.score >= 75) // Auto accept
    }

    @Test
    fun `cleaned title match`() {
        val candidate = LyricCandidate(
            trackName = "Shape of You",
            artistName = "Ed Sheeran",
            syncedLyrics = "[00:10.00]Test"
        )
        val result = LyricMatcher.score(
            candidate, "Shape of You (Remastered)", "Ed Sheeran"
        )
        assertTrue(result.score >= 65) // Title(35) + Artist(20) + Synced(12) = 67
    }

    @Test
    fun `plain only lyrics get penalty`() {
        val candidate = LyricCandidate(
            trackName = "Test Song",
            artistName = "Test Artist",
            plainLyrics = "Some plain lyrics"
        )
        val result = LyricMatcher.score(
            candidate, "Test Song", "Test Artist"
        )
        assertTrue(result.score < 75) // Should not auto-accept
    }

    @Test
    fun `duration match within 2 seconds`() {
        val candidate = LyricCandidate(
            trackName = "Test",
            artistName = "Artist",
            durationMs = 200000,
            syncedLyrics = "[00:10.00]Test"
        )
        val result = LyricMatcher.score(
            candidate, "Test", "Artist", expectedDurationMs = 201000
        )
        assertTrue(result.score >= 18) // Duration bonus
    }

    @Test
    fun `duration diff over 5 seconds no bonus`() {
        val candidate = LyricCandidate(
            trackName = "Test",
            artistName = "Artist",
            durationMs = 200000,
            syncedLyrics = "[00:10.00]Test"
        )
        val result = LyricMatcher.score(
            candidate, "Test", "Artist", expectedDurationMs = 210000
        )
        assertTrue(result.score < 75)
    }

    @Test
    fun `thresholds are correct`() {
        assertTrue(LyricMatcher.isAutoAccept(75))
        assertTrue(LyricMatcher.isAutoAccept(90))
        assertFalse(LyricMatcher.isAutoAccept(74))

        assertTrue(LyricMatcher.needsManualReview(60))
        assertTrue(LyricMatcher.needsManualReview(74))
        assertFalse(LyricMatcher.needsManualReview(59))
        assertFalse(LyricMatcher.needsManualReview(75))
    }

    @Test
    fun `case 1 full-width dot title and cross-script artist score at least 50`() {
        val candidate = LyricCandidate(
            trackName = "我落泪情绪零碎",
            artistName = "周杰伦",
            durationMs = 258_000,
            syncedLyrics = "[00:10.00]Test",
            source = "qqmusic"
        )
        val result = LyricMatcher.score(
            candidate = candidate,
            expectedTitle = "我落淚．情緒零碎",
            expectedArtist = "Jay Chou",
            expectedDurationMs = 258_146
        )
        assertTrue("Expected score >= 50, got ${result.score}", result.score >= 50)
        assertEquals(53, result.score)
    }

    @Test
    fun `case 2 remix candidate outranks word-timed original despite word bonus`() {
        val remix = LyricCandidate(
            id = 1L,
            trackName = "We Don't Talk Anymore (Mr. Collipark Remix)",
            artistName = "Charlie Puth, Selena Gomez, Mr. Collipark",
            durationMs = 254_400,
            syncedLyrics = "[00:18.00]We don't talk anymore",
            source = "netease"
        )
        val original = LyricCandidate(
            id = 2L,
            trackName = "We Don't Talk Anymore",
            artistName = "Charlie Puth, Selena Gomez",
            durationMs = 217_756,
            syncedLyrics = "[540,4230](540,270,0)We (810,210,0)don't (1020,420,0)talk (1440,960,0)anymore",
            source = "netease"
        )
        val ranked = LyricRanker.rank(
            candidates = listOf(original, remix),
            title = "We Don't Talk Anymore (feat. Selena Gomez) - Mr. Collipark Remix",
            artist = "Charlie Puth",
            album = "We Don't Talk Anymore (feat. Selena Gomez) [Remixes]",
            durationMs = 254_400,
            preferWords = true
        )
        assertEquals(1L, ranked.first().id)
        assertEquals("We Don't Talk Anymore (Mr. Collipark Remix)", ranked.first().trackName)
        assertTrue(ranked.first().score >= LyricRanker.MIN_ACCEPT_SCORE)
        assertTrue(ranked.last().score < LyricRanker.MIN_ACCEPT_SCORE)
    }

    @Test
    fun `artist alias matches expected artist for full 30 points`() {
        val withAlias = LyricCandidate(
            trackName = "晴天",
            artistName = "周杰伦",
            artistAliases = listOf("Jay Chou"),
            durationMs = 269_000,
            syncedLyrics = "[00:10.00]Test"
        )
        val withoutAlias = withAlias.copy(artistAliases = emptyList())

        val aliasScore = LyricMatcher.score(withAlias, "晴天", "Jay Chou", expectedDurationMs = 269_000).score
        val crossScriptNeutralScore = LyricMatcher.score(withoutAlias, "晴天", "Jay Chou", expectedDurationMs = 269_000).score

        assertEquals(83, aliasScore)
        assertEquals(53, crossScriptNeutralScore)
        assertEquals(30, aliasScore - crossScriptNeutralScore)
    }

    @Test
    fun `cross-script artist with 20s duration gap gets artist and duration penalties`() {
        val candidate = LyricCandidate(
            trackName = "晴天",
            artistName = "周杰伦",
            durationMs = 249_000,
            syncedLyrics = "[00:10.00]Test"
        )
        val result = LyricMatcher.score(
            candidate = candidate,
            expectedTitle = "晴天",
            expectedArtist = "Jay Chou",
            expectedDurationMs = 269_000
        )
        // Title(30) + Artist(-18) + Duration(-25) + Synced(8) = -5
        assertEquals(-5, result.score)
    }

    @Test
    fun `same-script different artist still gets -18 penalty`() {
        val candidate = LyricCandidate(
            trackName = "Test Song",
            artistName = "JJ Lin",
            durationMs = 200_000,
            syncedLyrics = "[00:10.00]Test"
        )
        val result = LyricMatcher.score(
            candidate = candidate,
            expectedTitle = "Test Song",
            expectedArtist = "Jay Chou",
            expectedDurationMs = 200_000
        )
        // Title(30) + Artist(-18) + Duration(15) + Synced(8) = 35
        assertEquals(35, result.score)
    }

    @Test
    fun `loose title ignores apostrophes and punctuation for full 30 points`() {
        val candidate = LyricCandidate(
            trackName = "we dont talk anymore",
            artistName = "Charlie Puth",
            durationMs = 217_000,
            syncedLyrics = "[00:10.00]Test"
        )
        val result = LyricMatcher.score(
            candidate = candidate,
            expectedTitle = "We Don't Talk Anymore",
            expectedArtist = "Charlie Puth",
            expectedDurationMs = 217_000
        )
        assertEquals(83, result.score)
    }

    @Test
    fun `searchTitle replaces middle-dot and full-width dot punctuation with collapsed spaces`() {
        assertEquals("我落淚 情緒零碎", LyricsSearchRequest("我落淚．情緒零碎", "Jay Chou").searchTitle)
        assertEquals("a b c d e f", LyricsSearchRequest("a．b·c・d•e‧f。", "Artist").searchTitle)
        assertEquals("Mr. Brightside", LyricsSearchRequest("Mr. Brightside", "The Killers").searchTitle)
    }
}
