package com.example.spotifylyricsproxy.lyrics

import org.json.JSONArray
import java.util.Locale

/**
 * Pure-Kotlin helpers for lyric translation preprocessing, script-aware language
 * resolution, batch splitting/alignment, and post-processing.
 * Keeps zero Android framework dependencies so it can be unit-tested on the JVM.
 */
object LyricsTranslationHelper {

    private val NON_WORD_CHARS = Regex("""[\s\p{P}\p{S}\d]+""")
    private val PUNCT_OR_SPACE = Regex("""[\s\p{P}\p{S}]+""")
    private val MULTI_SPACE = Regex("""\s+""")
    private val MUSIC_SYMBOLS = Regex("""[♪♫♬♩]""")
    private val CREDIT_LINE = Regex(
        """^\s*(?:OP|SP|ISRC|作?[词詞曲]|[编編]曲|[编編]写|[编編]寫|制作人?|製作人?|监制|監製|混音|母[带帶]|[录錄]音|发行|發行|出品|版权|版權|Produced by|Written by|Lyrics by|Music by|Mixed by|Mastered by|Arranged by)\s*[:：]""",
        RegexOption.IGNORE_CASE
    )

    private val VOCALIZATION_TOKENS = setOf(
        "oh", "ooh", "oooh", "ooooh",
        "ah", "ahh", "aah", "aaah",
        "uh", "uhh", "uhhh",
        "mm", "mmm", "mmmm", "hmm", "hm", "hmmm",
        "la", "na", "da", "ba", "ha", "hah", "haha", "hahaha",
        "hey", "ho", "eh", "ay", "ayy", "aye", "yo",
        "yeah", "yea", "ye", "ya", "yay",
        "woah", "whoa", "woo", "wooo", "woooo",
        "shh", "shhh", "aw", "aww", "ow", "nah", "huh",
        "uh-huh", "oh-oh", "la-la", "na-na", "da-da", "ba-ba",
        "ああ", "おお", "ラララ", "ららら",
        "啦啦啦", "啦啦", "啊啊", "哦哦", "呜呜", "嘿", "哈"
    )

    private val LATIN_SCRIPT_LANGS = setOf(
        "en", "es", "fr", "de", "it", "pt", "nl", "sv", "no", "da", "fi",
        "pl", "cs", "ro", "tr", "vi", "id", "ms", "tl", "ca", "hr", "sk",
        "sl", "hu", "sq", "et", "lv", "lt"
    )

    private val SLANG_RULES: List<Pair<Regex, String>> = listOf(
        Regex("""\bimma\b""", RegexOption.IGNORE_CASE) to "I'm going to",
        Regex("""\btryna\b""", RegexOption.IGNORE_CASE) to "trying to",
        Regex("""\bwanna\b""", RegexOption.IGNORE_CASE) to "want to",
        Regex("""\bgonna\b""", RegexOption.IGNORE_CASE) to "going to",
        Regex("""\bgotta\b""", RegexOption.IGNORE_CASE) to "got to",
        Regex("""\bdunno\b""", RegexOption.IGNORE_CASE) to "don't know",
        Regex("""\blemme\b""", RegexOption.IGNORE_CASE) to "let me",
        Regex("""\bgimme\b""", RegexOption.IGNORE_CASE) to "give me",
        Regex("""\boutta\b""", RegexOption.IGNORE_CASE) to "out of",
        Regex("""\bkinda\b""", RegexOption.IGNORE_CASE) to "kind of",
        Regex("""\bsorta\b""", RegexOption.IGNORE_CASE) to "sort of",
        Regex("""(?<!\w)'?cause\b""", RegexOption.IGNORE_CASE) to "because",
        Regex("""\bcuz\b""", RegexOption.IGNORE_CASE) to "because",
        Regex("""\by'all\b""", RegexOption.IGNORE_CASE) to "you all"
    )

    private val GERUND_DROPPED_G = Regex(
        """\b(nothin|somethin|anythin|everythin|lovin|feelin|runnin|goin|comin|doin|sayin|thinkin|talkin|walkin|lookin|waitin|fallin|cryin|tryin|livin|givin|makin|takin|holdin|dreamin|breathin|leavin|playin|stayin|missin|kissin|singin|dancin)'(?!\w)""",
        RegexOption.IGNORE_CASE
    )

    private val STANDALONE_I = Regex("""\bi\b""")
    private val STANDALONE_I_CONTRACTION = Regex("""\bi('(m|ve|ll|d))\b""")

    private val CJK_SPACE_BETWEEN = Regex("""(?<=[\p{IsHan}\p{IsHiragana}\p{IsKatakana}])\s+(?=[\p{IsHan}\p{IsHiragana}\p{IsKatakana}])""")
    private val CJK_SPACE_BEFORE_PUNCT = Regex("""\s+([，。！？；：、）])""")
    private val CJK_SPACE_AFTER_PUNCT = Regex("""([，。！？；：、（])\s+""")

    /**
     * Returns true if [text] is blank, symbol/number-only, or consists solely of
     * non-lexical vocalizations (e.g. "Ooh, yeah", "La la la", "♪").
     */
    fun isNonTranslatable(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        if (CREDIT_LINE.containsMatchIn(trimmed)) return true
        val stripped = NON_WORD_CHARS.replace(trimmed, "")
        if (stripped.isEmpty()) return true
        val tokens = trimmed
            .split(Regex("""[\s,!?.;:"()\[\]{}~/|♪♫♬♩—–…]+"""))
            .map { it.trim('\'', '’', '‘', '-').lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        return tokens.all { token ->
            token in VOCALIZATION_TOKENS || isRepeatedSyllable(token)
        }
    }

    private fun isRepeatedSyllable(token: String): Boolean {
        if (token.length < 3) return false
        return token.all { it == 'o' || it == 'h' } ||
            token.all { it == 'a' || it == 'h' } ||
            token.all { it == 'm' } ||
            token.all { it == '啦' } ||
            token.all { it == '啊' } ||
            token.all { it == '哦' } ||
            token.all { it == '呜' }
    }

    /**
     * Normalize a BCP-47 language code returned by ML Kit Language ID.
     * Drops romanized variants (`*-Latn`) and `"und"`, and maps `zh*` -> `"zh"`.
     */
    fun normalizeDetectedLang(code: String?): String? {
        if (code.isNullOrBlank()) return null
        val trimmed = code.trim()
        if (trimmed.equals("und", ignoreCase = true)) return null
        if (trimmed.endsWith("-latn", ignoreCase = true)) return null
        val lower = trimmed.lowercase(Locale.US)
        return if (lower.startsWith("zh")) "zh" else lower.substringBefore('-')
    }

    fun isLatinScriptLang(lang: String?): Boolean =
        lang != null && lang.lowercase(Locale.US) in LATIN_SCRIPT_LANGS

    /**
     * Song-level script check across a multi-line sample: requires >= 4 characters of a script
     * and avoids letting a single stray kana (`の`) flip an entire Chinese song to Japanese.
     */
    fun detectSongDominantScript(text: String): String? {
        var kana = 0
        var hangul = 0
        var hanzi = 0
        var latin = 0
        for (ch in text) {
            val code = ch.code
            when {
                code in 0x3040..0x30FF -> kana++
                code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F -> hangul++
                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> hanzi++
                ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
            }
        }
        return when {
            kana >= 4 && kana * 4 >= hanzi -> "ja"
            hangul >= 4 && hangul >= hanzi -> "ko"
            hanzi >= 4 && hanzi >= latin -> "zh"
            else -> null
        }
    }

    /**
     * Fast script-based language detection for a single lyric line.
     * Returns `"ja"`, `"ko"`, or `"zh"` when CJK/Kana/Hangul script clearly dominates,
     * or `null` for Latin/other scripts so the caller can use [songDominantLang] or LanguageID.
     */
    fun detectScriptLang(text: String, songDominantLang: String?): String? {
        var kana = 0
        var hangul = 0
        var hanzi = 0
        var latin = 0
        for (ch in text) {
            val code = ch.code
            when {
                code in 0x3040..0x30FF -> kana++
                code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F -> hangul++
                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> hanzi++
                ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
            }
        }
        return when {
            kana > 0 && (songDominantLang == "ja" || hanzi == 0 || kana >= 2) -> "ja"
            hangul > 0 -> "ko"
            hanzi > 0 && (latin == 0 || hanzi >= latin) -> if (songDominantLang == "ja") "ja" else "zh"
            else -> null
        }
    }

    /**
     * Normalize typography and expand unambiguous English contractions/slang before translation
     * so machine translators do not produce literal gibberish on ALL-CAPS or `"tryna"`/`"imma"` lines.
     */
    fun preprocessForTranslation(text: String, sourceLang: String): String {
        var s = text
            .replace('’', '\'')
            .replace('‘', '\'')
        s = MUSIC_SYMBOLS.replace(s, "")
        s = MULTI_SPACE.replace(s, " ").trim()
        if (s.isEmpty()) return s

        if (sourceLang.equals("en", ignoreCase = true)) {
            val asciiLetters = s.count { it in 'A'..'Z' || it in 'a'..'z' }
            val hasLower = s.any { it in 'a'..'z' }
            if (asciiLetters >= 4 && !hasLower) {
                s = s.lowercase(Locale.US)
                s = STANDALONE_I_CONTRACTION.replace(s) { m -> "I${m.groupValues[1]}" }
                s = STANDALONE_I.replace(s, "I")
                s = s.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            }
            for ((regex, replacement) in SLANG_RULES) {
                s = regex.replace(s, replacement)
            }
            s = GERUND_DROPPED_G.replace(s) { m -> "${m.groupValues[1]}g" }
        }
        return s
    }

    /**
     * Clean up translator artifacts (e.g. stray spaces in CJK) and suppress translations
     * that are identical to the original line (ignoring punctuation/case).
     */
    fun postprocessTranslation(original: String, translated: String?, targetLang: String): String? {
        var result = translated?.trim() ?: return null
        if (result.isEmpty()) return null

        if (targetLang == "zh" || targetLang == "zh-TW" || targetLang == "ja") {
            result = CJK_SPACE_BETWEEN.replace(result, "")
            result = CJK_SPACE_BEFORE_PUNCT.replace(result, "$1")
            result = CJK_SPACE_AFTER_PUNCT.replace(result, "$1")
            result = result.trim()
        }
        if (result.isEmpty()) return null

        val normOrig = PUNCT_OR_SPACE.replace(original, "").lowercase(Locale.US)
        val normTrans = PUNCT_OR_SPACE.replace(result, "").lowercase(Locale.US)
        if (normOrig.isNotEmpty() && normOrig == normTrans) return null

        return result
    }

    /**
     * Split `(index, text)` items into batches bounded by both [maxItems] and [maxChars].
     */
    fun splitIntoBatches(
        items: List<Pair<Int, String>>,
        maxItems: Int = 15,
        maxChars: Int = 1400
    ): List<List<Pair<Int, String>>> {
        if (items.isEmpty()) return emptyList()
        val batches = mutableListOf<List<Pair<Int, String>>>()
        var current = mutableListOf<Pair<Int, String>>()
        var currentChars = 0
        for (item in items) {
            val len = item.second.length + 1
            if (current.isNotEmpty() && (current.size >= maxItems || currentChars + len > maxChars)) {
                batches.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(item)
            currentChars += len
        }
        if (current.isNotEmpty()) batches.add(current)
        return batches
    }

    /**
     * Parse the JSON array returned by `translate.googleapis.com/translate_a/single`.
     */
    fun parseGoogleTranslateResponse(jsonBody: String): String? {
        return try {
            val root = JSONArray(jsonBody)
            val segments = root.optJSONArray(0) ?: return null
            val sb = StringBuilder()
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONArray(i) ?: continue
                val piece = seg.optString(0, "")
                if (piece.isNotEmpty()) sb.append(piece)
            }
            sb.toString().takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Split a translated batch block by newline and return it only if the line count
     * matches [expectedCount] exactly.
     */
    fun alignBatchLines(expectedCount: Int, translatedBlock: String): List<String>? {
        if (expectedCount <= 0) return emptyList()
        val lines = translatedBlock.split(Regex("""\r?\n"""))
        return if (lines.size == expectedCount) lines else null
    }
}
