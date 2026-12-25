package com.example.spotifylyricsproxy.lyrics

import android.os.SystemClock
import android.util.Log
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.lyrics.amll.AmllTtmlLyricsSource
import com.example.spotifylyricsproxy.lyrics.kugou.KugouLyricsSource
import com.example.spotifylyricsproxy.lyrics.lrclib.LrclibLyricsSource
import com.example.spotifylyricsproxy.lyrics.lrclib.LyricsSearchRequest
import com.example.spotifylyricsproxy.lyrics.netease.NeteaseLyricsSource
import com.example.spotifylyricsproxy.lyrics.qqmusic.QQMusicLyricsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Asks the lyric providers in parallel and collects their candidates. */
class LyricsSearcher(
    private val prefs: LyricPrefs = AppLyricPrefs,
    private val officialSources: List<LyricsSource> = listOf(AmllTtmlLyricsSource(), LrclibLyricsSource()),
    /** Third-party services without a public lyric API (Settings can turn them off). */
    private val unofficialSources: List<LyricsSource> = listOf(
        NeteaseLyricsSource(),
        QQMusicLyricsSource(),
        KugouLyricsSource()
    ),
    private val uptimeMs: () -> Long = SystemClock::uptimeMillis
) {
    private companion object {
        const val TAG = "LyricsSearch"
        const val EARLY_GRACE_MS = 3_000L
        /** Per-provider cap so the fastest good answer is not held back by a slow one. */
        const val SOURCE_TIMEOUT_MS = 8_000L
        /** Kugou checks several endpoints sequentially for word-timed lyrics. */
        const val KUGOU_TIMEOUT_MS = 10_000L
    }

    /** Names of the providers [LyricPrefs.cacheUnofficial] applies to. */
    val unofficialNames: Set<String> = unofficialSources.mapTo(HashSet()) { it.name }

    private val sources: List<LyricsSource>
        get() = if (prefs.useUnofficialSources) officialSources + unofficialSources else officialSources

    /** Query every source IN PARALLEL, collect all candidates, return all for scoring. */
    /** [waitAll]: the correction screen wants every version, so no early finish. */
    suspend fun search(
        request: LyricsSearchRequest,
        waitAll: Boolean = false,
        stopOnAmll: Boolean = false,
        include: (String) -> Boolean = { true }
    ): List<LyricCandidate> = coroutineScope {
        val sources = sources.filter { include(it.name) }
        if (sources.isEmpty()) return@coroutineScope emptyList()
        val allCandidates = mutableListOf<LyricCandidate>()
        val results = kotlinx.coroutines.channels.Channel<Pair<String, List<LyricCandidate>>>(sources.size)
        val jobs = sources.map { source ->
            launch { results.send(source.name to searchOne(source, request)) }
        }
        // Don't wait for the slowest source once the answer is settled: an exact AMLL
        // hit, or word-timed lyrics plus another source to cross-check their timing
        // (then only a short grace for stragglers).
        var deadline = uptimeMs() + if (prefs.preferWords) KUGOU_TIMEOUT_MS else SOURCE_TIMEOUT_MS
        var kugouResponded = false
        repeat(sources.size) {
            val remaining = deadline - uptimeMs()
            val batch = (if (remaining > 0) withTimeoutOrNull(remaining) { results.receive() } else null)
                ?: return@repeat
            val (source, candidates) = batch
            allCandidates.addAll(candidates)
            if (source == KugouLyricsSource.NAME) kugouResponded = true
            val hasAmllHit = allCandidates.any { it.source == AmllTtmlLyricsSource.SOURCE && !it.syncedLyrics.isNullOrEmpty() }
            if (waitAll) {
                if (stopOnAmll && hasAmllHit) deadline = 0L
            } else if (hasAmllHit) {
                deadline = 0L
            } else if (allCandidates.map { it.source }.distinct().size >= 2) {
                // Two providers answered: give the rest a few seconds, not a split second
                // (a 600 ms grace cut QQ/Kugou off whenever NetEase and LRCLIB were fast).
                // Word-timing preference is common for Kugou: don't cancel it just because
                // another provider returned first. It still has its own bounded timeout.
                if (!prefs.preferWords || kugouResponded) {
                    deadline = minOf(deadline, uptimeMs() + EARLY_GRACE_MS)
                }
            }
        }
        jobs.forEach { it.cancel() }
        allCandidates
    }

    private suspend fun searchOne(source: LyricsSource, request: LyricsSearchRequest): List<LyricCandidate> =
        try {
            // One slow provider must not hold every other result hostage.
            val timeout = if (source.name == KugouLyricsSource.NAME) KUGOU_TIMEOUT_MS else SOURCE_TIMEOUT_MS
            val result = withTimeoutOrNull(timeout) { source.search(request) }.orEmpty()
            if (result.isNotEmpty()) Log.i(TAG, "Source '${source.name}' returned ${result.size} candidates for ${request.trackName}")
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Source '${source.name}' failed: ${e.message}")
            emptyList()
        }
}
