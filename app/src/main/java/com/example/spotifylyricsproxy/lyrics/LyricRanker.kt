package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.lyrics.amll.AmllTtmlLyricsSource
import com.example.spotifylyricsproxy.lyrics.kugou.KugouLyricsSource

/**
 * Pure-Kotlin candidate quality adjustment and sorting, shared between [LyricsRepository]
 * and JVM evaluation tests.
 */
object LyricRanker {

    /**
     * Below this the best candidate matched the title but not the artist (e.g. another
     * singer's song of the same name): don't show it or cache it; offer a manual search.
     */
    const val MIN_ACCEPT_SCORE = 50
    private const val CONSENSUS_OK = 0.6
    private const val CONSENSUS_BAD = 0.3
    private const val DEFAULT_SOURCE = "lrclib"

    /**
     * Penalize cover/remix/fan versions so original recordings rank higher, and prefer
     * word-timed lyrics: an AMLL hit is keyed by the exact Spotify id, so it scores a full 100;
     * other word-level results get a small nudge over line-only ones of similar score.
     */
    fun adjustForQuality(
        list: List<LyricCandidate>,
        preferWords: Boolean,
        expectedTitle: String = ""
    ): List<LyricCandidate> {
        val parsed = list.map { c -> c.source to (c.syncedLyrics?.let { LrcParser.parse(it) } ?: emptyList()) }
        val agreement = LyricConsensus.bestAgreement(parsed)
        // Other sources agree with each other: a candidate that disagrees with all of
        // them is likely the wrong song or badly timed.
        val othersAgree = agreement.any { it != null && it >= CONSENSUS_OK }
        return list.mapIndexed { i, c ->
            var score = c.score
            if (LyricMatcher.looksLikeCover(c.trackName) && !LyricMatcher.looksLikeCover(expectedTitle)) score -= 30
            val agree = agreement[i]
            if (c.source == AmllTtmlLyricsSource.SOURCE) {
                score = 100 // exact Spotify-id match
            } else {
                // Word timing is only worth preferring when its timing is confirmed
                // (or there is nothing to compare against).
                val hasWords = parsed[i].second.any { it.words.isNotEmpty() }
                if (preferWords && hasWords && (agree == null || agree >= CONSENSUS_OK)) {
                    score = (score + 5).coerceAtMost(100)
                }
                if (othersAgree && agree != null && agree < CONSENSUS_BAD) score -= 25
                // Unconfirmed word timing must not win a tie against line-only lyrics.
                else if (agree != null && agree < CONSENSUS_OK && parsed[i].second.any { it.words.isNotEmpty() }) score -= 1
            }
            c.copy(score = score)
        }
    }

    fun hasWordTiming(c: LyricCandidate): Boolean =
        c.syncedLyrics?.let { LrcParser.parse(it).any { l -> l.words.isNotEmpty() } } == true

    /**
     * Best first: an acceptable candidate with the preferred timing (word or line) beats a
     * higher-scored candidate in the other format; then score; close-scoring word-timed Kugou
     * results get the tie-break when word timing is preferred, otherwise the default source.
     */
    fun sortCandidates(list: List<LyricCandidate>, preferWords: Boolean): List<LyricCandidate> {
        val words = list.associateWith { hasWordTiming(it) }
        return list.sortedWith(
            compareByDescending<LyricCandidate> { it.score >= MIN_ACCEPT_SCORE && words[it] == preferWords }
                .thenByDescending { it.score }
                .thenByDescending { c -> preferWords && words[c] == true && c.score >= 60 && c.source == KugouLyricsSource.NAME }
                .thenByDescending { it.source == DEFAULT_SOURCE }
        )
    }

    /** score with LyricMatcher, then adjustForQuality, then sortCandidates */
    fun rank(
        candidates: List<LyricCandidate>,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        preferWords: Boolean
    ): List<LyricCandidate> {
        val scored = candidates.map { LyricMatcher.score(it, title, artist, album, durationMs) }
        return sortCandidates(adjustForQuality(scored, preferWords, expectedTitle = title), preferWords)
    }
}
