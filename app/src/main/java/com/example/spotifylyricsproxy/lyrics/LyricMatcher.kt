package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.ChineseConverter
import com.example.spotifylyricsproxy.core.model.LyricCandidate

object LyricMatcher {

    private const val AUTO_ACCEPT_THRESHOLD = 75
    private const val MANUAL_REVIEW_THRESHOLD = 60

    internal fun normalizeCN(s: String): String = ChineseConverter.toTraditional(s)

    fun score(
        candidate: LyricCandidate,
        expectedTitle: String,
        expectedArtist: String,
        expectedAlbum: String = "",
        expectedDurationMs: Long = 0
    ): LyricCandidate {
        var score = 0

        // Title match (max 30)
        val cleanedExpected = cleanTitle(normalizeCN(expectedTitle))
        val cleanedCandidate = cleanTitle(normalizeCN(candidate.trackName))
        val looseExpected = looseTitle(cleanedExpected)
        val looseCandidate = looseTitle(cleanedCandidate)

        if ((cleanedExpected.isNotEmpty() && cleanedExpected.equals(cleanedCandidate, ignoreCase = true)) ||
            (looseExpected.isNotEmpty() && looseExpected == looseCandidate)
        ) {
            score += 30
        } else if (cleanedExpected.isNotEmpty() && cleanedCandidate.isNotEmpty() &&
            (cleanedCandidate.contains(cleanedExpected, ignoreCase = true) ||
                cleanedExpected.contains(cleanedCandidate, ignoreCase = true))
        ) {
            score += 18
        }

        // Artist match (max 30, penalize only when both sides have usable artists)
        val expectedArtists = splitArtists(expectedArtist).map { normalizeCN(it) }.filter { it.isNotEmpty() }
        val candidateArtists = splitArtists(candidate.artistName).map { normalizeCN(it) }.filter { it.isNotEmpty() }
        val candidateAliases = candidate.artistAliases.map { normalizeCN(it.trim()) }.filter { it.isNotEmpty() }
        val candidateMatchNames = candidateArtists + candidateAliases
        when {
            expectedArtists.isEmpty() || candidateArtists.isEmpty() -> {
                // Missing artist metadata should not punish a good title/duration match.
            }
            expectedArtists.any { expected ->
                candidateMatchNames.any { candidateName ->
                    candidateName.contains(expected, ignoreCase = true) || expected.contains(candidateName, ignoreCase = true)
                }
            } -> score += 30
            expectedArtists.any { expected ->
                candidateArtists.any { candidateName ->
                    expected.take(2).let { it.length >= 2 && candidateName.contains(it, ignoreCase = true) }
                }
            } -> score += 10
            isCrossScript(expectedArtist, candidate.artistName) &&
                expectedDurationMs > 0 && candidate.durationMs > 0 &&
                kotlin.math.abs(expectedDurationMs - candidate.durationMs) <= 3_000L -> {
                // Cross-script artist (e.g., romanized vs CJK) with matching duration: neutral.
            }
            else -> score -= 18
        }

        // Duration match (max 15)
        if (expectedDurationMs > 0 && candidate.durationMs > 0) {
            val diff = kotlin.math.abs(expectedDurationMs - candidate.durationMs)
            when {
                diff < 2_000 -> score += 15
                diff < 5_000 -> score += 6
                diff > 10_000 -> score -= 25
            }
        }

        // Album match (max 5)
        if (expectedAlbum.isNotEmpty() &&
            normalizeCN(candidate.albumName).contains(normalizeCN(expectedAlbum), ignoreCase = true)) {
            score += 5
        }

        // Synced lyrics bonus (max 8)
        if (!candidate.syncedLyrics.isNullOrEmpty()) {
            score += 8
        } else if (!candidate.plainLyrics.isNullOrEmpty()) {
            score -= 20
        }

        return candidate.copy(score = score)
    }

    fun isAutoAccept(score: Int): Boolean = score >= AUTO_ACCEPT_THRESHOLD
    fun needsManualReview(score: Int): Boolean =
        score in MANUAL_REVIEW_THRESHOLD until AUTO_ACCEPT_THRESHOLD

    /**
     * Filter out candidates whose sourceLyricId appears in the rejection list.
     * Returns the filtered list preserving order.
     */
    fun filterRejected(
        candidates: List<LyricCandidate>,
        rejectedIds: Set<String>
    ): List<LyricCandidate> = candidates.filter { candidate ->
        candidate.id.toString() !in rejectedIds
    }

    private fun splitArtists(artists: String): List<String> =
        artists.split(Regex("""\s*(?:,|，|&|、|/|feat\.?|ft\.?)\s*""", RegexOption.IGNORE_CASE))
            .map(String::trim)
            .map { it.trimEnd('-', '—', '–', '.', '。', '、', ' ') }
            .filter { it.isNotEmpty() }

    internal fun cleanTitle(title: String): String {
        return title
            .replace(Regex("""[-–—]\s*(Remastered|Live|Acoustic|Explicit|Radio Edit|Instrumental|Deluxe Edition|Bonus Track|feat\..*|ft\..*|\(.*?\)|(?:(?!\s[-–—]\s).)*\bRemix\s*$)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\((Remastered|Live|Acoustic|Explicit|Radio Edit|Instrumental|feat\.[^)]*|ft\.[^)]*|with\s[^)]*|[^)]*Remix\s*)\)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
            .lowercase()
    }

    private fun looseTitle(cleaned: String): String =
        cleaned.lowercase().filter { Character.isLetterOrDigit(it) }

    private fun hasEastAsianScript(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val cp = Character.codePointAt(s, i)
            val script = Character.UnicodeScript.of(cp)
            if (script == Character.UnicodeScript.HAN ||
                script == Character.UnicodeScript.HIRAGANA ||
                script == Character.UnicodeScript.KATAKANA ||
                script == Character.UnicodeScript.HANGUL
            ) {
                return true
            }
            i += Character.charCount(cp)
        }
        return false
    }

    private fun isLatinOnly(s: String): Boolean {
        var hasLatin = false
        var i = 0
        while (i < s.length) {
            val cp = Character.codePointAt(s, i)
            if (Character.isLetter(cp)) {
                if (Character.UnicodeScript.of(cp) != Character.UnicodeScript.LATIN) {
                    return false
                }
                hasLatin = true
            }
            i += Character.charCount(cp)
        }
        return hasLatin
    }

    private fun isCrossScript(a: String, b: String): Boolean =
        (isLatinOnly(a) && hasEastAsianScript(b)) || (isLatinOnly(b) && hasEastAsianScript(a))

    /**
     * Returns true if the title looks like a cover/remix/fan version rather than the original.
     *
     * IMPORTANT: this check must be specific. Using broad markers like parentheses
     * would falsely flag legitimate releases such as "海阔天空 (Live)", "孤勇者（主题曲）",
     * or any song whose official title includes version info in brackets.
     */
    fun looksLikeCover(title: String): Boolean {
        val coverKeywords = listOf(
            "cover", "翻唱", "翻弹", "翻奏", "remix", "混音",
            "dj版", "dj version", "dj mix", "beat", "instrumental", "纯音乐",
            "钢琴版", "古筝版", "吉他版", "小提琴版", "改编"
        )
        val lower = title.lowercase()
        return coverKeywords.any { lower.contains(it) }
    }
}
