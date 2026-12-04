package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.core.model.LyricWord
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs

/**
 * Parses stored lyric text into lines. The format is detected from the content, so
 * word-level lyrics travel through the same `syncedLyrics` string (and cache column)
 * as plain LRC:
 * - TTML (AMLL TTML DB / Apple Music style): word timing + duet agents
 * - NetEase YRC: `[lineStart,lineDur](wordStart,wordDur,0)word…`
 * - LRC: `[mm:ss.xx]text`
 */
object LrcParser {

    // Matches leading timestamp tags [mm:ss.xx] or [mm:ss.xxx]
    private val TIMESTAMP_REGEX = Regex("""\[(\d{2,}):(\d{2})\.(\d{2,3})]""")
    private val LINE_REGEX = Regex("""((?:\[\d{2,}:\d{2}\.\d{2,3}])+)(.*)""")
    private val YRC_LINE = Regex("""^\[(\d+),(\d+)](.*)$""")
    // Word text runs to the next timing tag, so a literal "(" in a word survives.
    private val YRC_WORD = Regex("""\((\d+),(\d+),\d+\)(.*?)(?=\(\d+,\d+,\d+\)|$)""")
    private val WHITESPACE = Regex("\\s+")
    const val TRANSLATION_SEPARATOR = "\n---SL-TLYRIC---\n"

    /**
     * Pack [syncedLyrics] and optional [translationLrc] into a single string for Room storage
     * without changing the database schema.
     */
    fun packWithTranslation(syncedLyrics: String, translationLrc: String?): String {
        if (translationLrc.isNullOrBlank() || syncedLyrics.contains(TRANSLATION_SEPARATOR)) {
            return syncedLyrics
        }
        return "$syncedLyrics$TRANSLATION_SEPARATOR$translationLrc"
    }

    /**
     * @param translationLrc a separate LRC-timed translation (NetEase `tlyric` / QQ `trans`); each line
     *   gets the translation whose timestamp is closest to its own (within 1 s).
     */
    fun parse(lrcText: String, translationLrc: String? = null): List<LrcLine> {
        val cleanedFull = lrcText.removePrefix("\uFEFF")
        val sepIdx = cleanedFull.indexOf(TRANSLATION_SEPARATOR)
        val mainPart = if (sepIdx >= 0) cleanedFull.substring(0, sepIdx) else cleanedFull
        val embeddedTrans = if (sepIdx >= 0) cleanedFull.substring(sepIdx + TRANSLATION_SEPARATOR.length) else null
        val trimmed = mainPart.trimStart()
        val lines = stripLeadingCredits(when {
            trimmed.startsWith("<tt") || trimmed.startsWith("<?xml") -> parseTtml(trimmed)
            mainPart.lineSequence().any { YRC_LINE.matches(it.trim()) } -> assignSpeakers(parseYrc(mainPart))
            else -> assignSpeakers(parseLrc(mainPart))
        })
        val effectiveTrans = translationLrc?.takeIf { it.isNotBlank() } ?: embeddedTrans
        if (effectiveTrans.isNullOrBlank()) return lines
        return mergeTranslation(lines, effectiveTrans, minCoverage = 0f)
    }

    /**
     * Merge an LRC-timed [translationLrc] into [lines] by nearest timestamp (within 1 s).
     * When [minCoverage] > 0f, returns [lines] unchanged if fewer than [minCoverage]
     * fraction of non-blank lines received a translation.
     */
    fun mergeTranslation(
        lines: List<LrcLine>,
        translationLrc: String,
        minCoverage: Float = 0f
    ): List<LrcLine> {
        val translated = parseLrc(translationLrc.removePrefix("\uFEFF")).filter {
            val t = it.text.trim()
            t.isNotEmpty() && t != "//" && t != "-"
        }
        if (translated.isEmpty()) return lines
        var nonBlank = 0
        var matched = 0
        val merged = lines.map { line ->
            val isNonBlank = line.text.isNotBlank()
            if (isNonBlank) nonBlank++
            if (line.translation != null) {
                if (isNonBlank) matched++
                return@map line
            }
            val match = translated.minByOrNull { abs(it.startMs - line.startMs) }
            if (match != null && abs(match.startMs - line.startMs) <= 1_000) {
                if (isNonBlank) matched++
                line.copy(translation = match.text)
            } else {
                line
            }
        }
        if (minCoverage > 0f && (nonBlank == 0 || matched.toFloat() / nonBlank < minCoverage)) {
            return lines
        }
        return merged
    }

    private val CREDIT_LINE = Regex(
        """^\s*[^:：]{0,8}?(作?[词詞曲]|[编編]曲|[编編]写|[编編]寫|制作|製作|监制|監製|混音|[录錄]音|母[带帶]|[和合][声聲音唱]|伴唱|吉他|[贝貝]斯|鼓|[键鍵]盘|[键鍵]盤|弦乐|弦樂|钢琴|鋼琴|合成器|配唱|人声|人聲|[统統]筹|[企策]划|[企策]劃|[发發]行|出品|版权|版權|OP|SP|ISRC|Lyrics?|Lyricist|Music|Composer|Arrang|Producer|Produced|Written|Words|Vocal|Guitar|Bass|Drums?|Keyboards?|Piano|Strings?|Mix|Master|Record|Engineer)[^:：]{0,8}\s*[:：]""",
        RegexOption.IGNORE_CASE
    )
    private val TITLE_LINE = Regex("""^.{1,40}\s[-–—]\s.{1,40}$""")

    internal fun stripLeadingCredits(lines: List<LrcLine>): List<LrcLine> {
        var i = 0
        val limit = minOf(lines.size, 30)
        var seenCredit = false
        while (i < limit) {
            val t = lines[i].text.trim()
            when {
                CREDIT_LINE.containsMatchIn(t) -> seenCredit = true
                i == 0 && TITLE_LINE.matches(t) -> {}
                else -> break
            }
            i++
        }
        return if (i > 0 && (seenCredit || i > 1)) lines.drop(i) else lines
    }

    private val SPEAKER_LABEL = Regex("""^\s*([^:：\s][^:：]{0,15}?)\s*[:：]\s*$""")
    private val GROUP_LABELS = setOf("合", "合唱", "齐", "齊", "all", "both", "together", "男女", "全", "chorus")

    internal fun assignSpeakers(lines: List<LrcLine>): List<LrcLine> {
        val inlineLabels = inlineSpeakers(lines)
        if (inlineLabels.isEmpty() && lines.none { SPEAKER_LABEL.matches(it.text) }) return lines
        var main: String? = null
        var current: String? = null
        var isGroup = false
        val out = ArrayList<LrcLine>(lines.size)
        for (line in lines) {
            val label = SPEAKER_LABEL.matchEntire(line.text)?.groupValues?.get(1)?.trim()
            if (label != null) {
                val key = label.lowercase()
                isGroup = key in GROUP_LABELS
                current = if (isGroup) null else key
                if (main == null && current != null) main = current
                continue
            }
            var l = line
            val inline = INLINE_LABEL.find(line.text)
            val inlineKey = inline?.groupValues?.get(1)?.trim()?.lowercase()
            if (inline != null && inlineKey in inlineLabels) {
                isGroup = inlineKey in GROUP_LABELS
                current = if (isGroup) null else inlineKey
                if (main == null && current != null) main = current
                l = stripPrefix(line, inline.value.length)
            }
            out.add(l.copy(isSecondaryVoice = current != null && current != main, isGroupVocal = isGroup))
        }
        return out
    }

    private val INLINE_LABEL = Regex("""^\s*([^:：\s][^:：]{0,9}?)\s*[:：]\s*(?=\S)""")
    private val CREDIT_WORDS = listOf("词", "詞", "曲", "编", "編", "制作", "製作", "混音", "录音", "錄音", "监制", "監製",
        "lyrics", "music", "composer", "arrange", "produc", "作")

    private fun inlineSpeakers(lines: List<LrcLine>): Set<String> {
        val labels = lines.mapNotNull { l ->
            if (SPEAKER_LABEL.matches(l.text)) null
            else INLINE_LABEL.find(l.text)?.groupValues?.get(1)?.trim()?.lowercase()
        }.filter { key -> CREDIT_WORDS.none { key.contains(it) } }
        val counts = labels.groupingBy { it }.eachCount()
        val named = counts.filter { (k, n) -> n >= 2 && k !in GROUP_LABELS }.keys
        if (named.size < 2) return emptySet()
        return named + counts.keys.filter { it in GROUP_LABELS }
    }

    /** Drop the first [n] characters of the text, and the words that covered them. */
    private fun stripPrefix(line: LrcLine, n: Int): LrcLine {
        if (line.words.isEmpty()) return line.copy(text = line.text.substring(n))
        var remaining = n
        val outWords = ArrayList<LyricWord>(line.words.size)
        for (w in line.words) {
            if (remaining <= 0) {
                outWords.add(w)
            } else if (w.text.length <= remaining) {
                remaining -= w.text.length
            } else {
                val trimmed = w.text.substring(remaining)
                remaining = 0
                if (trimmed.isNotEmpty()) outWords.add(w.copy(text = trimmed))
            }
        }
        return line.copy(text = outWords.joinToString("") { it.text }, words = outWords)
    }

    fun hasSyncedLyrics(lrcText: String): Boolean {
        return TIMESTAMP_REGEX.containsMatchIn(lrcText) || parse(lrcText).isNotEmpty()
    }

    private fun parseLrc(lrcText: String): List<LrcLine> {
        val result = ArrayList<LrcLine>()
        for (rawLine in lrcText.lines()) {
            val match = LINE_REGEX.matchEntire(rawLine.trim()) ?: continue
            val tagsPart = match.groupValues[1]
            val text = match.groupValues[2].trim()
            for (tag in TIMESTAMP_REGEX.findAll(tagsPart)) {
                val minutes = tag.groupValues[1].toLong()
                val seconds = tag.groupValues[2].toLong()
                val rawMillis = tag.groupValues[3]
                var millis = rawMillis.toLong()
                // Normalize 2-digit centiseconds (e.g. "20" -> 200ms); keep 3-digit millis as-is ("050" -> 50ms).
                if (rawMillis.length == 2) millis *= 10
                val startMs = minutes * 60_000 + seconds * 1_000 + millis
                result.add(LrcLine(startMs, text))
            }
        }
        return result.sortedBy { it.startMs }
    }

    /** NetEase YRC. Metadata lines are JSON (`{"t":…}`) and are skipped. */
    private fun parseYrc(text: String): List<LrcLine> {
        return text.lineSequence()
            .mapNotNull { raw ->
                val m = YRC_LINE.matchEntire(raw.trim()) ?: return@mapNotNull null
                val start = m.groupValues[1].toLong()
                val dur = m.groupValues[2].toLong()
                val words = YRC_WORD.findAll(m.groupValues[3]).map { w ->
                    val ws = w.groupValues[1].toLong()
                    LyricWord(ws, ws + w.groupValues[2].toLong(), w.groupValues[3])
                }.filter { it.text.isNotEmpty() }.toList()
                val lineText = words.joinToString("") { it.text }.trim()
                if (lineText.isEmpty()) null
                else LrcLine(start, lineText, words, start + dur)
            }
            .sortedBy { it.startMs }
            .toList()
    }

    private fun parseTtml(text: String): List<LrcLine> {
        val doc = try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { isExpandEntityReferences = false }
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(text)))
        } catch (_: Exception) {
            return emptyList()
        }
        val blockTranslations = HashMap<String, String>()
        val texts = doc.getElementsByTagName("text")
        for (i in 0 until texts.length) {
            val t = texts.item(i) as? Element ?: continue
            val key = t.getAttribute("for")
            val parent = t.parentNode as? Element
            if (key.isNotEmpty() && parent?.tagName == "translation" && key !in blockTranslations) {
                t.textContent?.trim()?.takeIf { it.isNotEmpty() }?.let { blockTranslations[key] = it }
            }
        }
        val paragraphs = doc.getElementsByTagName("p")
        val lines = mutableListOf<LrcLine>()
        var mainAgent: String? = null
        for (i in 0 until paragraphs.length) {
            val p = paragraphs.item(i) as? Element ?: continue
            val begin = parseTime(p.getAttribute("begin")) ?: continue
            val end = parseTime(p.getAttribute("end"))
            val agent = p.getAttribute("ttm:agent").ifEmpty { null }
            val isGroup = agent == "v1000"
            if (mainAgent == null && agent != null && !isGroup) mainAgent = agent

            val words = mutableListOf<LyricWord>()
            val plainSegments = StringBuilder()
            var translation: String? = blockTranslations[p.getAttribute("itunes:key")]
            val secondary = agent != null && !isGroup && agent != mainAgent
            val bgLines = mutableListOf<LrcLine>()
            val children = p.childNodes
            for (c in 0 until children.length) {
                val node = children.item(c)
                when {
                    node is Element && node.tagName == "span" -> {
                        if (node.hasAttribute("ttm:role")) {
                            when (node.getAttribute("ttm:role")) {
                                "x-translation" -> if (translation == null) {
                                    translation = node.textContent?.trim()?.takeIf { it.isNotEmpty() }
                                }
                                "x-bg" -> {
                                    val bgWords = mutableListOf<LyricWord>()
                                    val bgPlain = StringBuilder()
                                    var bgTranslation: String? = null
                                    val bgChildren = node.childNodes
                                    for (bc in 0 until bgChildren.length) {
                                        val bNode = bgChildren.item(bc)
                                        when {
                                            bNode is Element && bNode.tagName == "span" -> {
                                                if (bNode.hasAttribute("ttm:role")) {
                                                    if (bNode.getAttribute("ttm:role") == "x-translation" && bgTranslation == null) {
                                                        bgTranslation = bNode.textContent?.trim()?.takeIf { it.isNotEmpty() }
                                                    }
                                                    continue
                                                }
                                                val ws = parseTime(bNode.getAttribute("begin"))
                                                val t = bNode.textContent.orEmpty()
                                                if (ws != null) {
                                                    val we = parseTime(bNode.getAttribute("end")) ?: ws
                                                    if (t.isNotEmpty()) bgWords.add(LyricWord(ws, we.coerceAtLeast(ws), t))
                                                } else if (t.isNotEmpty()) {
                                                    bgPlain.append(t)
                                                }
                                            }
                                            bNode.nodeType == Node.TEXT_NODE -> {
                                                val t = bNode.nodeValue.orEmpty()
                                                if (bgWords.isNotEmpty()) {
                                                    if (t.isNotEmpty()) {
                                                        val norm = t.replace(WHITESPACE, " ")
                                                        val last = bgWords.last()
                                                        if (!(last.text.endsWith(" ") && norm == " ")) {
                                                            bgWords[bgWords.lastIndex] = last.copy(text = last.text + norm)
                                                        }
                                                    }
                                                } else if (t.isNotEmpty()) {
                                                    bgPlain.append(t)
                                                }
                                            }
                                        }
                                    }
                                    val bgText = bgWords.joinToString("") { it.text }.trim()
                                        .ifEmpty { bgPlain.toString().replace(WHITESPACE, " ").trim() }
                                    if (bgText.isNotEmpty()) {
                                        val bgBegin = parseTime(node.getAttribute("begin"))
                                            ?: bgWords.firstOrNull()?.startMs
                                            ?: begin
                                        val bgEnd = parseTime(node.getAttribute("end"))
                                            ?: bgWords.lastOrNull()?.endMs
                                            ?: end
                                        val bgAgent = node.getAttribute("ttm:agent").ifEmpty { agent }
                                        val bgGroup = bgAgent == "v1000"
                                        val bgSecondary = bgAgent != null && !bgGroup && bgAgent != mainAgent
                                        bgLines.add(
                                            LrcLine(
                                                startMs = bgBegin,
                                                text = bgText,
                                                words = bgWords.toList(),
                                                endMs = bgEnd,
                                                isSecondaryVoice = bgSecondary,
                                                translation = bgTranslation,
                                                isBackgroundVocal = true,
                                                isGroupVocal = bgGroup
                                            )
                                        )
                                    }
                                }
                            }
                            continue
                        }
                        val ws = parseTime(node.getAttribute("begin"))
                        val t = node.textContent.orEmpty()
                        if (ws != null) {
                            val we = parseTime(node.getAttribute("end")) ?: ws
                            if (t.isNotEmpty()) words.add(LyricWord(ws, we.coerceAtLeast(ws), t))
                        } else if (t.isNotEmpty()) {
                            plainSegments.append(t)
                        }
                    }
                    node.nodeType == Node.TEXT_NODE -> {
                        val t = node.nodeValue.orEmpty()
                        if (words.isNotEmpty()) {
                            if (t.isNotEmpty()) {
                                val last = words.removeAt(words.lastIndex)
                                words.add(last.copy(text = last.text + t.replace(WHITESPACE, " ")))
                            }
                        } else if (t.isNotEmpty()) {
                            plainSegments.append(t)
                        }
                    }
                }
            }
            val lineText = words.joinToString("") { it.text }.trim()
                .ifEmpty { plainSegments.toString().replace(WHITESPACE, " ").trim() }
            if (lineText.isEmpty()) continue
            lines.add(LrcLine(begin, lineText, words.toList(), end, secondary, translation, isGroupVocal = isGroup))
            lines.addAll(bgLines)
        }
        return lines.sortedWith(compareBy<LrcLine> { it.startMs }.thenBy { it.isBackgroundVocal })
    }

    internal fun parseTime(value: String?): Long? {
        val v = value?.trim()?.removeSuffix("s") ?: return null
        if (v.isEmpty()) return null
        val parts = v.split(':')
        return try {
            var seconds = 0.0
            for (part in parts) seconds = seconds * 60 + part.toDouble()
            (seconds * 1000).toLong()
        } catch (_: NumberFormatException) {
            null
        }
    }
}
