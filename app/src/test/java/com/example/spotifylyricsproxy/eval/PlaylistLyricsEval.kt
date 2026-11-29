package com.example.spotifylyricsproxy.eval

import com.example.spotifylyricsproxy.core.ChineseConverter
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.lyrics.LyricsSource
import com.example.spotifylyricsproxy.lyrics.LyricMatcher
import com.example.spotifylyricsproxy.lyrics.LyricRanker
import com.example.spotifylyricsproxy.lyrics.amll.AmllTtmlLyricsSource
import com.example.spotifylyricsproxy.lyrics.kugou.KugouLyricsSource
import com.example.spotifylyricsproxy.lyrics.lrclib.LrclibLyricsSource
import com.example.spotifylyricsproxy.lyrics.lrclib.LyricsSearchRequest
import com.example.spotifylyricsproxy.lyrics.netease.NeteaseLyricsSource
import com.example.spotifylyricsproxy.lyrics.qqmusic.QQMusicLyricsSource
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.ibm.icu.text.Transliterator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.abs

class PlaylistLyricsEval {

    private val icuLock = Any()
    private val toTraditional by lazy { Transliterator.getInstance("Simplified-Traditional") }
    private val toSimplified by lazy { Transliterator.getInstance("Traditional-Simplified") }

    private val gson: Gson = GsonBuilder().setPrettyPrinting().serializeNulls().create()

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
    fun run() {
        val inputProp = System.getProperty("lyricsEval.input")
        Assume.assumeTrue(inputProp != null)

        val outPath = System.getProperty("lyricsEval.out")?.takeIf { it.isNotBlank() } ?: "build/lyrics-eval"
        val mode = System.getProperty("lyricsEval.mode")?.takeIf { it.isNotBlank() } ?: "fetch"
        val limit = System.getProperty("lyricsEval.limit")?.toIntOrNull()?.takeIf { it > 0 }

        val outDir = File(outPath).apply { mkdirs() }
        val dumpFile = File(outDir, "dump.json")

        when (mode) {
            "fetch" -> {
                val inputFile = resolveInputFile(inputProp!!)
                val input = gson.fromJson(inputFile.readText(StandardCharsets.UTF_8), EvalInput::class.java)
                val tracks = input.tracks.orEmpty().let { if (limit != null) it.take(limit) else it }
                fetchAll(tracks, dumpFile)
                scoreDump(dumpFile, outDir, limit = null)
            }
            "score" -> {
                require(dumpFile.exists()) { "dump.json not found for score mode: ${dumpFile.absolutePath}" }
                scoreDump(dumpFile, outDir, limit = limit)
            }
            else -> error("Unsupported lyricsEval.mode: $mode (expected 'fetch' or 'score')")
        }
    }

    private fun resolveInputFile(path: String): File {
        val direct = File(path)
        if (direct.isAbsolute || direct.exists()) {
            require(direct.exists()) { "Input file does not exist: ${direct.absolutePath}" }
            return direct
        }
        val parentRelative = File("..", path)
        if (parentRelative.exists()) return parentRelative
        error("Input file does not exist: ${direct.absolutePath} (or ${parentRelative.absolutePath})")
    }

    private fun fetchAll(tracks: List<EvalTrack>, dumpFile: File) = runBlocking {
        val sources: List<LyricsSource> = listOf(
            AmllTtmlLyricsSource(),
            LrclibLyricsSource(),
            NeteaseLyricsSource(),
            QQMusicLyricsSource(),
            KugouLyricsSource()
        )
        val semaphore = Semaphore(MAX_CONCURRENT_TRACKS)
        val writeMutex = Mutex()
        val resultsByIndex = arrayOfNulls<DumpTrack>(tracks.size)

        coroutineScope {
            tracks.mapIndexed { idx, track ->
                if (idx > 0) delay(TRACK_DISPATCH_DELAY_MS)
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val variants = buildVariants(track).map { (variantName, vTitle, vArtist) ->
                            val req = LyricsSearchRequest(
                                trackName = vTitle,
                                artistName = vArtist,
                                albumName = track.album,
                                durationMs = track.durationMs,
                                trackId = track.id
                            )
                            val sourceResults = coroutineScope {
                                sources.map { source ->
                                    async { fetchSource(source, req) }
                                }.awaitAll()
                            }
                            DumpVariant(
                                variant = variantName,
                                title = vTitle,
                                artist = vArtist,
                                sources = sourceResults
                            )
                        }
                        val dumpTrack = DumpTrack(
                            id = track.id,
                            title = track.title,
                            artists = track.artists.orEmpty(),
                            album = track.album,
                            durationMs = track.durationMs,
                            titleEn = track.titleEn,
                            artistsEn = track.artistsEn.orEmpty(),
                            variants = variants
                        )
                        writeMutex.withLock {
                            resultsByIndex[idx] = dumpTrack
                            writeDumpAtomically(dumpFile, DumpFile(resultsByIndex.filterNotNull()))
                        }
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun fetchSource(source: LyricsSource, request: LyricsSearchRequest): DumpSourceResult {
        val startNanos = System.nanoTime()
        return try {
            val candidates = withTimeout(SOURCE_TIMEOUT_MS) {
                source.search(request)
            }
            DumpSourceResult(
                source = source.name,
                candidates = candidates,
                error = null,
                timedOut = false,
                elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
            )
        } catch (_: TimeoutCancellationException) {
            DumpSourceResult(
                source = source.name,
                candidates = emptyList(),
                error = "timeout",
                timedOut = true,
                elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DumpSourceResult(
                source = source.name,
                candidates = emptyList(),
                error = e.message ?: e::class.java.simpleName,
                timedOut = false,
                elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
            )
        }
    }

    private fun writeDumpAtomically(dumpFile: File, dump: DumpFile) {
        val tmp = File(dumpFile.parentFile, "${dumpFile.name}.tmp")
        tmp.writeText(gson.toJson(dump), StandardCharsets.UTF_8)
        Files.move(tmp.toPath(), dumpFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun buildVariants(track: EvalTrack): List<Triple<String, String, String>> = listOf(
        Triple("phone", track.titleEn, track.artistsEn.orEmpty().firstOrNull().orEmpty()),
        Triple("zh", track.title, track.artists.orEmpty().firstOrNull().orEmpty())
    )

    private fun scoreDump(dumpFile: File, outDir: File, limit: Int?) {
        val dump = gson.fromJson(dumpFile.readText(StandardCharsets.UTF_8), DumpFile::class.java)
        val tracks = dump.tracks.orEmpty().let { if (limit != null) it.take(limit) else it }

        val csvRows = mutableListOf<List<String>>()
        val stats = linkedMapOf<Pair<String, Boolean>, VariantStats>()

        for (track in tracks) {
            for (variant in track.variants.orEmpty()) {
                val sources = variant.sources.orEmpty()
                val rawCandidates = sources.flatMap { it.candidates.orEmpty() }
                    .map { c ->
                        @Suppress("USELESS_ELVIS")
                        if (c.artistAliases == null) c.copy(artistAliases = emptyList()) else c
                    }
                val errorSummary = sources
                    .filter { !it.error.isNullOrBlank() || it.timedOut }
                    .joinToString("|") { s -> "${s.source}:${s.error ?: "timeout"}" }

                for (preferWords in listOf(true, false)) {
                    val ranked = LyricRanker.rank(
                        candidates = rawCandidates,
                        title = variant.title,
                        artist = variant.artist,
                        album = track.album,
                        durationMs = track.durationMs,
                        preferWords = preferWords
                    )
                    val best = ranked.firstOrNull()
                    val accepted = best != null && best.score >= LyricRanker.MIN_ACCEPT_SCORE
                    val bestHasWords = best != null && LyricRanker.hasWordTiming(best)

                    val topBySource = ranked.groupBy { it.source }.mapValues { (_, list) -> list.first() }
                    val bestScoreBySource = SOURCE_NAMES.associateWith { name ->
                        ranked.filter { it.source == name }.maxOfOrNull { it.score }?.toString().orEmpty()
                    }

                    csvRows.add(
                        listOf(
                            track.id,
                            variant.title,
                            variant.artist,
                            variant.variant,
                            preferWords.toString(),
                            best?.source.orEmpty(),
                            best?.score?.toString().orEmpty(),
                            accepted.toString(),
                            bestHasWords.toString(),
                            best?.trackName.orEmpty(),
                            best?.artistName.orEmpty(),
                            best?.durationMs?.toString().orEmpty(),
                            bestScoreBySource.getValue("amll"),
                            bestScoreBySource.getValue("lrclib"),
                            bestScoreBySource.getValue("netease"),
                            bestScoreBySource.getValue("qqmusic"),
                            bestScoreBySource.getValue("kugou"),
                            topBySource["netease"]?.artistName.orEmpty(),
                            topBySource["qqmusic"]?.artistName.orEmpty(),
                            topBySource["kugou"]?.artistName.orEmpty(),
                            errorSummary
                        )
                    )

                    val key = variant.variant to preferWords
                    val bucket = stats.getOrPut(key) { VariantStats() }
                    bucket.total++
                    val winningSource = if (accepted) best!!.source else "none"
                    bucket.bestSourceCounts[winningSource] = (bucket.bestSourceCounts[winningSource] ?: 0) + 1
                    if (accepted) {
                        bucket.accepted++
                        if (bestHasWords) bucket.wordTimed++
                    }
                    if (lostOnlyToArtist(variant.title, track.durationMs, topBySource.values)) {
                        bucket.artistOnlyLoss++
                    }
                }
            }
        }

        val header = listOf(
            "id", "title", "artist", "variant", "preferWords",
            "bestSource", "bestScore", "accepted", "bestHasWords",
            "bestTrackName", "bestArtistName", "bestDurationMs",
            "amll", "lrclib", "netease", "qqmusic", "kugou",
            "neteaseArtist", "qqmusicArtist", "kugouArtist", "errors"
        )
        val csvText = buildString {
            append('\uFEFF')
            appendLine(csvRow(header))
            for (row in csvRows) {
                appendLine(csvRow(row))
            }
        }
        File(outDir, "report.csv").writeText(csvText, StandardCharsets.UTF_8)
        File(outDir, "summary.txt").writeText(formatSummary(stats), StandardCharsets.UTF_8)
    }

    private fun lostOnlyToArtist(
        expectedTitle: String,
        expectedDurationMs: Long,
        topCandidates: Collection<LyricCandidate>
    ): Boolean {
        val cleanedExpected = LyricMatcher.cleanTitle(LyricMatcher.normalizeCN(expectedTitle))
        if (cleanedExpected.isEmpty() || expectedDurationMs <= 0L) return false
        return topCandidates.any { c ->
            val cleanedCandidate = LyricMatcher.cleanTitle(LyricMatcher.normalizeCN(c.trackName))
            val titleMatches = cleanedCandidate.isNotEmpty() && cleanedExpected.equals(cleanedCandidate, ignoreCase = true)
            val durationMatches = c.durationMs > 0L && abs(expectedDurationMs - c.durationMs) < 2_000L
            titleMatches && durationMatches && c.score < LyricRanker.MIN_ACCEPT_SCORE
        }
    }

    private fun formatSummary(stats: Map<Pair<String, Boolean>, VariantStats>): String = buildString {
        for ((key, st) in stats) {
            val (variant, preferWords) = key
            appendLine("=== variant=$variant preferWords=$preferWords (tracks=${st.total}) ===")
            appendLine("accepted: ${st.accepted}/${st.total}")
            appendLine("wordTimed (accepted): ${st.wordTimed}/${st.total}")
            appendLine("lostOnlyToArtist (any source top candidate): ${st.artistOnlyLoss}/${st.total}")
            appendLine("bestSource counts:")
            val allKeys = (SOURCE_NAMES + "none")
            for (src in allKeys) {
                appendLine("  $src: ${st.bestSourceCounts[src] ?: 0}")
            }
            for ((src, count) in st.bestSourceCounts) {
                if (src !in allKeys) appendLine("  $src: $count")
            }
            appendLine()
        }
    }

    private fun csvRow(fields: List<String>): String =
        fields.joinToString(",") { value ->
            if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
                "\"${value.replace("\"", "\"\"")}\""
            } else {
                value
            }
        }

    private class VariantStats {
        var total: Int = 0
        var accepted: Int = 0
        var wordTimed: Int = 0
        var artistOnlyLoss: Int = 0
        val bestSourceCounts = linkedMapOf<String, Int>()
    }

    data class EvalInput(val tracks: List<EvalTrack>? = null)

    data class EvalTrack(
        val id: String = "",
        val title: String = "",
        val artists: List<String>? = null,
        val album: String = "",
        val durationMs: Long = 0L,
        val titleEn: String = "",
        val artistsEn: List<String>? = null
    )

    data class DumpFile(val tracks: List<DumpTrack>? = null)

    data class DumpTrack(
        val id: String = "",
        val title: String = "",
        val artists: List<String>? = null,
        val album: String = "",
        val durationMs: Long = 0L,
        val titleEn: String = "",
        val artistsEn: List<String>? = null,
        val variants: List<DumpVariant>? = null
    )

    data class DumpVariant(
        val variant: String = "",
        val title: String = "",
        val artist: String = "",
        val sources: List<DumpSourceResult>? = null
    )

    data class DumpSourceResult(
        val source: String = "",
        val candidates: List<LyricCandidate>? = null,
        val error: String? = null,
        val timedOut: Boolean = false,
        val elapsedMs: Long = 0L
    )

    companion object {
        private const val SOURCE_TIMEOUT_MS = 15_000L
        private const val MAX_CONCURRENT_TRACKS = 2
        private const val TRACK_DISPATCH_DELAY_MS = 200L
        private val SOURCE_NAMES = listOf("amll", "lrclib", "netease", "qqmusic", "kugou")
    }
}
