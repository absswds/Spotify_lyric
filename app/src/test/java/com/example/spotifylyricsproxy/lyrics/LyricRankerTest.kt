package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.lyrics.amll.AmllTtmlLyricsSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricRankerTest {

    private val lineSynced = "[00:10.00]Line one\n[00:14.00]Line two"
    private val wordSynced = "[10000,3000](10000,1500,0)Line (11500,1500,0)one\n" +
        "[14000,3000](14000,1500,0)Line (15500,1500,0)two"

    @Test
    fun `amll candidate is forced to score 100`() {
        val amll = LyricCandidate(
            id = 1L,
            trackName = "Completely Different Cover",
            artistName = "Other Artist",
            durationMs = 999_000L,
            syncedLyrics = lineSynced,
            source = AmllTtmlLyricsSource.SOURCE
        )
        val lrclib = LyricCandidate(
            id = 2L,
            trackName = "Exact Title",
            artistName = "Exact Artist",
            albumName = "Exact Album",
            durationMs = 200_000L,
            syncedLyrics = lineSynced,
            source = "lrclib"
        )

        val ranked = LyricRanker.rank(
            candidates = listOf(lrclib, amll),
            title = "Exact Title",
            artist = "Exact Artist",
            album = "Exact Album",
            durationMs = 200_000L,
            preferWords = false
        )

        assertEquals(AmllTtmlLyricsSource.SOURCE, ranked.first().source)
        assertEquals(100, ranked.first().score)
    }

    @Test
    fun `cover title receives 30 point penalty`() {
        val original = LyricCandidate(
            id = 1L,
            trackName = "Song Title",
            artistName = "Artist",
            syncedLyrics = lineSynced,
            source = "lrclib",
            score = 80
        )
        val cover = LyricCandidate(
            id = 2L,
            trackName = "Song Title (Cover)",
            artistName = "Artist",
            syncedLyrics = lineSynced,
            source = "netease",
            score = 80
        )

        val adjusted = LyricRanker.adjustForQuality(listOf(original, cover), preferWords = false)
        assertEquals(80, adjusted[0].score)
        assertEquals(50, adjusted[1].score)
    }

    @Test
    fun `remix candidate is not penalized when expectedTitle contains Remix`() {
        val remix = LyricCandidate(
            id = 1L,
            trackName = "We Don't Talk Anymore (feat. Selena Gomez) - Mr. Collipark Remix",
            artistName = "Charlie Puth",
            syncedLyrics = lineSynced,
            source = "lrclib",
            score = 80
        )

        val adjusted = LyricRanker.adjustForQuality(
            listOf(remix),
            preferWords = false,
            expectedTitle = "We Don't Talk Anymore (feat. Selena Gomez) - Mr. Collipark Remix"
        )
        assertEquals(80, adjusted[0].score)
    }

    @Test
    fun `remix candidate is penalized when expectedTitle is plain title`() {
        val remix = LyricCandidate(
            id = 1L,
            trackName = "We Don't Talk Anymore (feat. Selena Gomez) - Mr. Collipark Remix",
            artistName = "Charlie Puth",
            syncedLyrics = lineSynced,
            source = "lrclib",
            score = 80
        )

        val adjusted = LyricRanker.adjustForQuality(
            listOf(remix),
            preferWords = false,
            expectedTitle = "We Don't Talk Anymore"
        )
        assertEquals(50, adjusted[0].score)
    }

    @Test
    fun `word timed candidate beats higher scored line candidate when preferWords is true`() {
        val lineCandidate = LyricCandidate(
            id = 1L,
            trackName = "Song Title",
            artistName = "Artist",
            albumName = "Album",
            durationMs = 200_000L,
            syncedLyrics = lineSynced,
            source = "lrclib"
        )
        val wordCandidate = LyricCandidate(
            id = 2L,
            trackName = "Song Title",
            artistName = "Artist",
            durationMs = 200_000L,
            syncedLyrics = wordSynced,
            source = "netease"
        )

        val preferWordRank = LyricRanker.rank(
            candidates = listOf(lineCandidate, wordCandidate),
            title = "Song Title",
            artist = "Artist",
            album = "Album",
            durationMs = 200_000L,
            preferWords = true
        )
        assertEquals("netease", preferWordRank.first().source)
        assertTrue(LyricRanker.hasWordTiming(preferWordRank.first()))
        assertEquals(88, preferWordRank.first().score) // 30+30+15+8+5

        val preferLineRank = LyricRanker.rank(
            candidates = listOf(lineCandidate, wordCandidate),
            title = "Song Title",
            artist = "Artist",
            album = "Album",
            durationMs = 200_000L,
            preferWords = false
        )
        assertEquals("lrclib", preferLineRank.first().source)
    }

    @Test
    fun `unacceptable word timed candidate does not beat acceptable line candidate`() {
        val acceptableLine = LyricCandidate(
            id = 1L,
            trackName = "Song Title",
            artistName = "Artist",
            durationMs = 200_000L,
            syncedLyrics = lineSynced,
            source = "lrclib"
        )
        val weakWord = LyricCandidate(
            id = 2L,
            trackName = "Song Title",
            artistName = "Wrong Singer",
            durationMs = 200_000L,
            syncedLyrics = wordSynced,
            source = "netease"
        )

        val ranked = LyricRanker.rank(
            candidates = listOf(weakWord, acceptableLine),
            title = "Song Title",
            artist = "Artist",
            album = "",
            durationMs = 200_000L,
            preferWords = true
        )
        assertEquals("lrclib", ranked.first().source)
        assertTrue(ranked.last().score < LyricRanker.MIN_ACCEPT_SCORE)
    }
}
