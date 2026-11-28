package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.AppSettings
import android.os.SystemClock
import android.util.Log
import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.database.AppDatabase
import com.example.spotifylyricsproxy.database.entity.LyricCacheEntity
import com.example.spotifylyricsproxy.database.entity.RejectedLyricMatchEntity
import com.example.spotifylyricsproxy.database.entity.TrackPlayHistoryEntity
import com.example.spotifylyricsproxy.lyrics.LyricsSource
import com.example.spotifylyricsproxy.lyrics.lrclib.LrclibLyricsSource
import com.example.spotifylyricsproxy.lyrics.lrclib.LyricsSearchRequest
import com.example.spotifylyricsproxy.lyrics.amll.AmllTtmlLyricsSource
import com.example.spotifylyricsproxy.lyrics.netease.NeteaseLyricsSource
import com.example.spotifylyricsproxy.lyrics.qqmusic.QQMusicLyricsSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

class LyricsRepository private constructor(private val database: AppDatabase) {

    companion object {
        private const val TAG = "LyricsRepo"
        private const val RETRY_DELAY_MS = 60 * 60 * 1000L // 1 hour
        /**
         * Below this the best candidate matched the title but not the artist (e.g. another
         * singer's song of the same name): don't show it or cache it; offer a manual search.
         */
        private const val MIN_ACCEPT_SCORE = 50
        /** Cache score of a candidate the user picked by hand; see [isUserPick]. */
        private const val USER_PICK_SCORE = 100
        private const val EARLY_GRACE_MS = 3_000L
        /** NetEase YRC word timing: `[lineStart,lineDur](wordStart,wordDur,0)`. */
        private val YRC_HINT = Regex("""^\[\d+,\d+]\(\d+,\d+,\d+\)""", RegexOption.MULTILINE)
        private const val CONSENSUS_OK = 0.6
        private const val CONSENSUS_BAD = 0.3
        /** Per-provider cap so the fastest good answer is not held back by a slow one. */
        private const val SOURCE_TIMEOUT_MS = 8_000L
        /** Kugou checks several endpoints sequentially for word-timed lyrics. */
        private const val KUGOU_TIMEOUT_MS = 10_000L
        private const val NETEASE_SOURCE = "netease"
        private const val QQ_MUSIC_SOURCE = "qqmusic"

        /**
         * Preferred source when scores are tied. LRCLIB returns the cleanest
         * LRC (pure lyrics, no "作曲/作词" info lines) and is the only source
         * whose lyrics are allowed into the offline cache.
         */
        private const val DEFAULT_SOURCE = "lrclib"

        @Volatile
        private var instance: LyricsRepository? = null

        /** Get or create the shared singleton, bound to the database. */
        fun getInstance(database: AppDatabase): LyricsRepository {
            return instance ?: synchronized(this) {
                instance ?: LyricsRepository(database).also { instance = it }
            }
        }
    }

    private val officialSources: List<LyricsSource> = listOf(AmllTtmlLyricsSource(), LrclibLyricsSource())

    /** Third-party services without a public lyric API (on by default; Settings can turn them off). */
    private val unofficialSources: List<LyricsSource> = listOf(
        NeteaseLyricsSource(),
        QQMusicLyricsSource(),
        com.example.spotifylyricsproxy.lyrics.kugou.KugouLyricsSource()
    )

    private val sources: List<LyricsSource>
        get() = if (AppSettings.useUnofficialSources.value) officialSources + unofficialSources else officialSources

    /**
     * Providers whose lyrics may be displayed during the current process but
     * never written to Room — offline cache therefore only ever contains
     * LRCLIB (and manually imported) lyrics.
     */
    private val memoryOnlySources = setOf(NETEASE_SOURCE, QQ_MUSIC_SOURCE, com.example.spotifylyricsproxy.lyrics.kugou.KugouLyricsSource.NAME)


    /** Query every source IN PARALLEL, collect all candidates, return all for scoring. */
    /** [waitAll]: the correction screen wants every version, so no early finish. */
    private suspend fun aggregateSearch(
        request: LyricsSearchRequest,
        waitAll: Boolean = false,
        include: (String) -> Boolean = { true }
    ): List<LyricCandidate> = coroutineScope {
        val sources = sources.filter { include(it.name) }
        val allCandidates = mutableListOf<LyricCandidate>()
        val results = kotlinx.coroutines.channels.Channel<Pair<String, List<LyricCandidate>>>(sources.size)
        val jobs = sources.map { source ->
            launch { results.send(source.name to searchOne(source, request)) }
        }
        // Don't wait for the slowest source once the answer is settled: an exact AMLL
        // hit, or word-timed lyrics plus another source to cross-check their timing
        // (then only a short grace for stragglers).
        var deadline = SystemClock.uptimeMillis() + if (AppSettings.preferWordLyrics.value) KUGOU_TIMEOUT_MS else SOURCE_TIMEOUT_MS
        var kugouResponded = false
        repeat(sources.size) {
            val remaining = deadline - SystemClock.uptimeMillis()
            val batch = (if (remaining > 0) withTimeoutOrNull(remaining) { results.receive() } else null)
                ?: return@repeat
            val (source, candidates) = batch
            allCandidates.addAll(candidates)
            if (source == com.example.spotifylyricsproxy.lyrics.kugou.KugouLyricsSource.NAME) kugouResponded = true
            if (waitAll) {
                // keep the full timeout
            } else if (allCandidates.any { it.source == AmllTtmlLyricsSource.SOURCE && !it.syncedLyrics.isNullOrEmpty() }) {
                deadline = 0L
            } else if (allCandidates.map { it.source }.distinct().size >= 2) {
                // Two providers answered: give the rest a few seconds, not a split second
                // (a 600 ms grace cut QQ/Kugou off whenever NetEase and LRCLIB were fast).
                // Word-timing preference is common for Kugou: don't cancel it just because
                // another provider returned first. It still has its own bounded timeout.
                if (!AppSettings.preferWordLyrics.value || kugouResponded) {
                    deadline = minOf(deadline, SystemClock.uptimeMillis() + EARLY_GRACE_MS)
                }
            }
        }
        jobs.forEach { it.cancel() }
        allCandidates
    }

    private suspend fun searchOne(source: LyricsSource, request: LyricsSearchRequest): List<LyricCandidate> =
        try {
            // One slow provider must not hold every other result hostage.
            val timeout = if (source.name == com.example.spotifylyricsproxy.lyrics.kugou.KugouLyricsSource.NAME) KUGOU_TIMEOUT_MS else SOURCE_TIMEOUT_MS
            val result = withTimeoutOrNull(timeout) { source.search(request) }.orEmpty()
            if (result.isNotEmpty()) Log.i(TAG, "Source '${source.name}' returned ${result.size} candidates for ${request.trackName}")
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Source '${source.name}' failed: ${e.message}")
            emptyList()
        }

    private val cacheDao = database.lyricCacheDao()
    private val historyDao = database.trackPlayHistoryDao()
    private val rejectedDao = database.rejectedLyricMatchDao()

    /**
     * Penalize cover/remix/fan versions so original recordings rank higher, and prefer
     * word-timed lyrics: an AMLL hit is keyed by the exact Spotify id, so it scores a full 100;
     * other word-level results get a small nudge over line-only ones of similar score.
     */
    private fun adjustForQuality(list: List<LyricCandidate>): List<LyricCandidate> {
        val parsed = list.map { c -> c.source to (c.syncedLyrics?.let { LrcParser.parse(it) } ?: emptyList()) }
        val agreement = LyricConsensus.bestAgreement(parsed)
        // Other sources agree with each other: a candidate that disagrees with all of
        // them is likely the wrong song or badly timed.
        val othersAgree = agreement.any { it != null && it >= CONSENSUS_OK }
        val preferWords = AppSettings.preferWordLyrics.value
        return list.mapIndexed { i, c ->
            var score = c.score
            if (LyricMatcher.looksLikeCover(c.trackName)) score -= 30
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
            Log.i(TAG, "Quality: source=${c.source} base=${c.score} final=$score agree=$agree words=${parsed[i].second.any { it.words.isNotEmpty() }} lines=${parsed[i].second.size}")
            c.copy(score = score)
        }
    }

    /**
     * A candidate the user chose in the correction screen. [selectCandidate] caches it at
     * [USER_PICK_SCORE]; automatic scores stay below that (base ≤ 88, +5 word bonus), except
     * AMLL, which is an exact match and never re-searched anyway.
     */
    private fun isUserPick(e: LyricCacheEntity): Boolean =
        e.fetchStatus == "success" && e.confidenceScore >= USER_PICK_SCORE &&
            e.source != AmllTtmlLyricsSource.SOURCE && !e.syncedLyrics.isNullOrEmpty()

    /**
     * Cached lyrics from any source other than LRCLIB (NetEase, QQ Music, Kugou, AMLL,
     * manual) — or a candidate the user picked by hand — are final: reuse the cached
     * lyrics directly without repeating an online search.
     */
    private fun isReusableNonLrcCache(e: LyricCacheEntity): Boolean =
        e.fetchStatus == "success" && e.confidenceScore >= MIN_ACCEPT_SCORE &&
            !e.syncedLyrics.isNullOrEmpty() &&
            (e.source != DEFAULT_SOURCE || isUserPick(e))

    private fun hasWordTiming(c: LyricCandidate): Boolean =
        c.syncedLyrics?.let { LrcParser.parse(it).any { l -> l.words.isNotEmpty() } } == true

    /**
     * Best first: an acceptable candidate with the preferred timing (word or line) beats a
     * higher-scored candidate in the other format; then score; close-scoring word-timed Kugou
     * results get the tie-break when word timing is preferred, otherwise the default source.
     */
    private fun sortCandidates(list: List<LyricCandidate>): List<LyricCandidate> {
        val preferWords = AppSettings.preferWordLyrics.value
        val words = list.associateWith { hasWordTiming(it) }
        return list.sortedWith(
            compareByDescending<LyricCandidate> { it.score >= MIN_ACCEPT_SCORE && words[it] == preferWords }
                .thenByDescending { it.score }
                .thenByDescending { c -> preferWords && words[c] == true && c.score >= 60 && c.source == com.example.spotifylyricsproxy.lyrics.kugou.KugouLyricsSource.NAME }
                .thenByDescending { it.source == DEFAULT_SOURCE }
        )
    }

    init {
        // Only wipe leftovers when the user explicitly declined caching them. This used to
        // run unconditionally, so every app start deleted the NetEase/QQ lyrics the user
        // had agreed to cache. (null = never asked, nothing gets written then anyway.)
        if (AppSettings.cacheUnofficial.value == false) {
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                memoryOnlySources.forEach { cacheDao.deleteBySource(it) }
            }
        }
    }

    private val _parsedLyrics = MutableStateFlow<List<LrcLine>>(emptyList())
    val parsedLyrics: StateFlow<List<LrcLine>> = _parsedLyrics.asStateFlow()

    private val _currentLine = MutableStateFlow<LrcLine?>(null)
    val currentLine: StateFlow<LrcLine?> = _currentLine.asStateFlow()

    private val _lyricStatus = MutableStateFlow<LyricStatus>(LyricStatus.Idle)
    val lyricStatus: StateFlow<LyricStatus> = _lyricStatus.asStateFlow()

    /** Cached candidates for manual selection. */
    private val _candidates = MutableStateFlow<List<LyricCandidate>>(emptyList())
    val candidates: StateFlow<List<LyricCandidate>> = _candidates.asStateFlow()

    /** Source of the currently displayed lyrics: "cache", "lrclib", "netease", "manual", or empty. */
    private val _lyricSource = MutableStateFlow("")
    val lyricSource: StateFlow<String> = _lyricSource.asStateFlow()

    private var currentTrackId: String = ""
    private var lastSearchTitle: String = ""
    private var lastSearchArtist: String = ""
    private var lastSearchAlbum: String = ""
    private var lastSearchDurationMs: Long = 0L
    private var _offsetMs: Long = 0L

    // Expose offset so UI can display it
    private val _currentOffsetMs = MutableStateFlow(0L)
    val currentOffsetMs: StateFlow<Long> = _currentOffsetMs.asStateFlow()

    /** Bumped on every fetch; a fetch whose generation is no longer current must not publish. */
    private val fetchGeneration = AtomicLong(0L)

    /** Search results fetched ahead for the queued next track: trackId to candidates. */
    @Volatile private var prefetched: Pair<String, List<LyricCandidate>>? = null

    /** Searches the next track's lyrics in advance so they show the moment it starts. */
    suspend fun prefetch(trackId: String, title: String, artist: String, album: String, durationMs: Long) {
        if (title.isEmpty() || artist.isEmpty() || trackId == currentTrackId || prefetched?.first == trackId) return
        val cached = withContext(Dispatchers.IO) { cacheDao.getByTrackId(trackId) }
        // These never search online anyway.
        if (cached != null && (cached.source == "manual" || isReusableNonLrcCache(cached))) return
        val request = LyricsSearchRequest(trackName = title, artistName = artist, albumName = album, durationMs = durationMs, trackId = trackId)
        val list = runCatching { withContext(Dispatchers.IO) { aggregateSearch(request) } }.getOrElse {
            if (it is CancellationException) throw it
            emptyList()
        }
        if (list.isNotEmpty()) {
            prefetched = trackId to list
            Log.i(TAG, "Prefetched ${list.size} candidates for next track: $title")
        }
    }

    fun getCurrentTrackId(): String = currentTrackId
    fun getOffsetMs(): Long = _offsetMs

    suspend fun fetchLyrics(
        trackId: String,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 0,
        forceOnline: Boolean = false,
        /** False: answer from the cache only (offline, or mobile data not allowed). */
        allowOnline: Boolean = true
    ) {
        if (title.isEmpty() || artist.isEmpty()) return
        val generation = fetchGeneration.incrementAndGet()
        // A previous track's search may finish after this one started; drop its result.
        fun stale() = generation != fetchGeneration.get()
        currentTrackId = trackId
        lastSearchTitle = title
        lastSearchArtist = artist
        lastSearchAlbum = album
        lastSearchDurationMs = durationMs
        _offsetMs = 0L
        offsetKey = ""
        _currentOffsetMs.value = 0L
        _candidates.value = emptyList()
        // Clear previous song's lyrics immediately; show "Searching…" while
        // we check cache and query online sources.
        _parsedLyrics.value = emptyList()
        _currentLine.value = null
        _lyricStatus.value = LyricStatus.Searching

        // Load rejected lyric IDs for blacklist filtering
        val rejectedIds = withContext(Dispatchers.IO) {
            rejectedDao.getRejectedSourceLyricIds(trackId).toSet()
        }
        if (stale()) return

        // On unmetered (WiFi), skip cache and go directly to online sources.
        // Cache is only a fallback when every online source returns nothing.
        // On metered (mobile data), cache-first is still the default.
        var cached: LyricCacheEntity? = null
        // The cached row, whichever path read it: a source that fails this time round must
        // not throw away lyrics it supplied before.
        var priorCache: LyricCacheEntity? = null
        if (!forceOnline) {
            cached = withContext(Dispatchers.IO) { cacheDao.getByTrackId(trackId) }
            priorCache = cached
        } else {
            // WiFi still searches online, but show any cached lyrics right away
            // instead of a blank "Searching…" while every source answers.
            val preview = withContext(Dispatchers.IO) { cacheDao.getByTrackId(trackId) }
            priorCache = preview
            if (stale()) return
            // The user's own pick and cached non-LRC lyrics are final: take the cache path below and don't search.
            if (preview != null && (preview.source == "manual" || isReusableNonLrcCache(preview))) cached = preview
            else if (preview?.fetchStatus == "success" && preview.confidenceScore >= MIN_ACCEPT_SCORE) {
                val lines = preview.syncedLyrics?.let { LrcParser.parse(it) }.orEmpty()
                if (lines.isNotEmpty()) {
                    _offsetMs = preview.offsetMs
                    offsetKey = "$currentTrackId|${preview.source}"
                    _currentOffsetMs.value = _offsetMs
                    _parsedLyrics.value = lines
                    _lyricStatus.value = LyricStatus.Synced(100)
                    setSource(preview.source)
                }
            }
        }
        if (stale()) return
        // Cached line-only lyrics are shown right away, but we still search online:
        // NetEase word timing is never cached, so it can only be found live.
        var upgrading = false
        if (cached != null) {
            _offsetMs = cached.offsetMs
            offsetKey = "$currentTrackId|${cached.source}"
            _currentOffsetMs.value = _offsetMs
            Log.i(TAG, "Cache hit: $title (status=${cached.fetchStatus}, source=${cached.source}, offset=${_offsetMs}ms)")
            updatePlayHistory(cached)

            // Manual lyrics, candidates the user picked, and cached non-LRC lyrics always override: never re-search.
            // (A fresh search used to replace a picked Kugou version whenever Kugou was slow
            // or its title didn't match Spotify's, e.g. a Korean title for an English one.)
            if (cached.source == "manual" || isReusableNonLrcCache(cached)) {
                cached.syncedLyrics?.let { synced ->
                    val lines = LrcParser.parse(synced)
                    if (lines.isNotEmpty()) {
                        _parsedLyrics.value = lines
                        _lyricStatus.value = LyricStatus.Synced(cached.confidenceScore.coerceAtLeast(MIN_ACCEPT_SCORE))
                        setSource(cached.source)
                        return
                    }
                }
            }

            when (cached.fetchStatus) {
                "success" -> if (cached.confidenceScore >= MIN_ACCEPT_SCORE) {
                    cached.syncedLyrics?.let { synced ->
                        val lines = LrcParser.parse(synced)
                        if (lines.isNotEmpty()) {
                            _parsedLyrics.value = lines
                            _lyricStatus.value = LyricStatus.Synced(cached.confidenceScore)
                            setSource(cached.source)
                            // Cached lyrics in the preferred format are final; otherwise show
                            // them and look for the other kind (NetEase word timing is never
                            // cached, so it can only be found live).
                            if (lines.any { it.words.isNotEmpty() } == AppSettings.preferWordLyrics.value) return
                            upgrading = true
                        }
                    }
                } else {
                    Log.i(TAG, "Ignoring low-confidence cache (${cached.confidenceScore}) for $title")
                }
                "not_found", "failed" -> {
                    // Always re-search when playing a song, don't wait for retry timer
                    Log.d(TAG, "not_found/failed cache — re-searching for $title")
                }
                "plain_only" -> {
                    cached.syncedLyrics?.let { synced ->
                        val lines = LrcParser.parse(synced)
                        if (lines.isNotEmpty()) {
                            _parsedLyrics.value = lines
                            _lyricStatus.value = LyricStatus.Synced(cached.confidenceScore)
                            setSource(cached.source)
                            return
                        }
                    }
                }
            }
        }

        if (!allowOnline) {
            if (_parsedLyrics.value.isEmpty()) _lyricStatus.value = LyricStatus.MobileDataRestricted
            return
        }

        // Not cached or needs refresh — keep old lyrics visible when forceOnline
        if (!forceOnline && !upgrading) {
            _lyricStatus.value = LyricStatus.Searching
        }

        try {
            val request = LyricsSearchRequest(
                trackName = title,
                artistName = artist,
                albumName = album,
                durationMs = durationMs,
                trackId = trackId
            )

            val prefetchedHits = prefetched?.takeIf { it.first == trackId }?.second?.also {
                prefetched = null
            }
            val candidates = prefetchedHits
                ?: withContext(Dispatchers.IO) { aggregateSearch(request) }
            if (stale()) return

            if (candidates.isEmpty()) {
                Log.w(TAG, "No lyrics found for: $title - $artist")
                // Fall back to cache on forceOnline, so WiFi users still see cached lyrics when online fails
                if (tryFallbackToCache(trackId)) return
                if (_parsedLyrics.value.isNotEmpty()) return // cached preview already showing
                cacheNotfound(trackId, title, artist, album, durationMs)
                _parsedLyrics.value = emptyList()
                _lyricStatus.value = LyricStatus.NotFound
                return
            }

            // Score, filter rejected, sort
            // A slow or failed source (Kugou, QQ...) must not demote what it gave us before:
            // when the cached lyrics' source did not answer this time, let them compete.
            val keep = priorCache?.takeIf {
                it.fetchStatus == "success" && it.confidenceScore >= MIN_ACCEPT_SCORE &&
                    it.source != "manual" && !it.syncedLyrics.isNullOrEmpty() &&
                    rejectedIds.isEmpty() && candidates.none { c -> c.source == it.source }
            }
            val withPrior = if (keep == null) candidates else candidates + LyricCandidate(
                trackName = keep.title, artistName = keep.artist, albumName = keep.album,
                durationMs = keep.durationMs, syncedLyrics = keep.syncedLyrics,
                plainLyrics = keep.plainLyrics, source = keep.source
            )
            var scored = withPrior.map {
                LyricMatcher.score(it, title, artist, album, durationMs)
            }
            // Penalize cover/remix/fan versions so original recordings rank higher.
            // The NetEase cloudsearch/pc endpoint frequently returns covers as top results,
            // and artist matching via contains() can let wrong matches through (e.g., "周杰伦-" vs "周杰伦").
            scored = adjustForQuality(scored)
            // DEBUG: dump every candidate's score breakdown
            scored.forEach { c ->
                Log.i(TAG, "Candidate: source=${c.source} title='${c.trackName}' artist='${c.artistName}' score=${c.score} synced=${!c.syncedLyrics.isNullOrEmpty()}")
            }
            // Sort so the best match is deterministic: score desc, ties to
            // the default source. filterRejected keeps order, so maxByOrNull
            // below picks the sorted head.
            scored = sortCandidates(scored)
            val filtered = LyricMatcher.filterRejected(scored, rejectedIds)

            if (filtered.isEmpty()) {
                Log.w(TAG, "All candidates rejected for: $title - $artist")
                // Keep the scored list so the user can still manually choose if needed
                _candidates.value = sortCandidates(scored)
                _parsedLyrics.value = emptyList()
                _lyricStatus.value = LyricStatus.LowConfidence(0)
                return
            }

            val best = filtered.first()
            _candidates.value = scored
            Log.i(TAG, "Best match: ${best.trackName} (score: ${best.score})")
            if (best.score < MIN_ACCEPT_SCORE) {
                // Probably a different song with the same title: wrong lyrics are worse
                // than none. Keep the candidates for the manual picker; cache nothing.
                Log.w(TAG, "Best match too weak (${best.score}) for $title - $artist")
                _parsedLyrics.value = emptyList()
                _lyricStatus.value = LyricStatus.LowConfidence(best.score)
                return
            }

            // Load source-specific offset before caching so the previous track's offset isn't persisted.
            setSource(best.source)
            cacheResult(trackId, title, artist, album, durationMs, best)
            if (stale()) return

            // Show lyrics regardless of score. Score is only for candidate ranking,
            // never for hiding content.
            val syncedLyrics = best.syncedLyrics
            if (syncedLyrics.isNullOrEmpty()) {
                _parsedLyrics.value = emptyList()
                _lyricStatus.value = LyricStatus.PlainOnly
                return
            }

            val lines = LrcParser.parse(syncedLyrics, best.translation)
            if (lines.isEmpty()) {
                _parsedLyrics.value = emptyList()
                _lyricStatus.value = LyricStatus.ParseError
                return
            }

            _parsedLyrics.value = lines
            _lyricStatus.value = LyricStatus.Synced(best.score)

        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (stale()) return
            Log.e(TAG, "Failed to fetch lyrics", e)
            _lyricStatus.value = LyricStatus.Error(e.message ?: "未知错误")
        }
    }

    /** Manually select a candidate by index from [candidates]. */
    suspend fun selectCandidate(index: Int) {
        val list = _candidates.value
        if (index < 0 || index >= list.size) return
        val generation = fetchGeneration.incrementAndGet()
        val trackId = currentTrackId.ifBlank { return }
        val candidate = list[index]
        Log.i(TAG, "Manual select: source=${candidate.source} title=${candidate.trackName} score=${candidate.score} hasSynced=${!candidate.syncedLyrics.isNullOrEmpty()}")

        _parsedLyrics.value = emptyList()
        _currentLine.value = null
        setSource(candidate.source)

        cacheResult(
            trackId = trackId,
            title = lastSearchTitle.ifBlank { candidate.trackName },
            artist = lastSearchArtist.ifBlank { candidate.artistName },
            album = lastSearchAlbum.ifBlank { candidate.albumName },
            durationMs = lastSearchDurationMs.takeIf { it > 0 } ?: candidate.durationMs,
            best = candidate.copy(score = USER_PICK_SCORE)
        )
        if (generation != fetchGeneration.get()) return

        val synced = candidate.syncedLyrics
        if (synced.isNullOrEmpty()) {
            Log.w(TAG, "Manual select has no synced lyrics: source=${candidate.source}")
            _lyricStatus.value = LyricStatus.PlainOnly
            return
        }

        val lines = LrcParser.parse(synced, candidate.translation)
        Log.i(TAG, "Manual select: source=${candidate.source} syncedLen=${synced.length} parsedLines=${lines.size}")
        if (lines.isEmpty()) {
            Log.w(TAG, "Manual select LRC parsed 0 lines: source=${candidate.source}")
            _lyricStatus.value = LyricStatus.ParseError
            return
        }

        _parsedLyrics.value = lines
        _lyricStatus.value = LyricStatus.Synced(candidate.score)
        Log.i(TAG, "Manual select applied ${lines.size} synced lines: source=${candidate.source}")
    }

    /** Re-fetch and re-score from network, then update candidates. */
    suspend fun reSearch(
        title: String = "",
        artist: String = "",
        album: String = "",
        durationMs: Long = 0,
        clearRejections: Boolean = true
    ) {
        val t = currentTrackId.ifBlank { return }
        val generation = fetchGeneration.incrementAndGet()
        fun stale() = generation != fetchGeneration.get()
        android.util.Log.i(TAG, "reSearch: trackId=$t clearRejections=$clearRejections lastTitle=$lastSearchTitle lastArtist=$lastSearchArtist")

        val rejectedIds = if (clearRejections) {
            withContext(Dispatchers.IO) { rejectedDao.clearForTrack(t) }
            emptySet()
        } else {
            withContext(Dispatchers.IO) { rejectedDao.getRejectedSourceLyricIds(t).toSet() }
        }
        if (stale()) return

        _lyricStatus.value = LyricStatus.Searching
        try {
            val cached = withContext(Dispatchers.IO) { cacheDao.getByTrackId(t) }
            if (stale()) return
            val searchTitle = title.ifBlank {
                cached?.title?.takeIf { it.isNotBlank() } ?: lastSearchTitle.ifBlank { return }
            }
            val searchArtist = artist.ifBlank {
                cached?.artist?.takeIf { it.isNotBlank() } ?: lastSearchArtist.ifBlank { return }
            }
            val searchAlbum = album.ifBlank { cached?.album?.takeIf { it.isNotBlank() } ?: lastSearchAlbum }
            val searchDuration = if (durationMs > 0) durationMs else (cached?.durationMs ?: lastSearchDurationMs)

            var results = withContext(Dispatchers.IO) {
                aggregateSearch(LyricsSearchRequest(
                    trackName = searchTitle,
                    artistName = searchArtist,
                    albumName = searchAlbum,
                    durationMs = searchDuration,
                    trackId = t
                ), waitAll = true)
            }
            if (stale()) return
            if (results.isEmpty()) {
                Log.i(TAG, "reSearch returned 0 results for '$searchTitle $searchArtist', trying title-only")
                val titleOnlyResults = withContext(Dispatchers.IO) {
                    aggregateSearch(LyricsSearchRequest(
                        trackName = searchTitle,
                        artistName = ""
                    ), waitAll = true)
                }
                if (stale()) return
                if (titleOnlyResults.isEmpty()) {
                    _lyricStatus.value = LyricStatus.NotFound
                    _candidates.value = emptyList()
                    return
                }
                results = titleOnlyResults
            }
            var scored = results.map {
                LyricMatcher.score(it, searchTitle, searchArtist, searchAlbum, searchDuration)
            }
            scored = adjustForQuality(scored)
            scored = sortCandidates(scored)
            val filtered = LyricMatcher.filterRejected(scored, rejectedIds)

            _candidates.value = scored

            val best = filtered.firstOrNull()
            if (best != null && (LyricMatcher.isAutoAccept(best.score) || best.score >= MIN_ACCEPT_SCORE)) {
                setSource(best.source)
                cacheResult(t, searchTitle, searchArtist, searchAlbum, searchDuration, best)
                if (stale()) return
                val synced = best.syncedLyrics
                if (!synced.isNullOrEmpty()) {
                    val lines = LrcParser.parse(synced, best.translation)
                    if (lines.isNotEmpty()) {
                        _parsedLyrics.value = lines
                        _currentLine.value = null
                        _lyricStatus.value = LyricStatus.Synced(best.score)
                    } else {
                        _parsedLyrics.value = emptyList()
                        _currentLine.value = null
                        _lyricStatus.value = LyricStatus.ParseError
                    }
                } else {
                    _parsedLyrics.value = emptyList()
                    _currentLine.value = null
                    _lyricStatus.value = LyricStatus.PlainOnly
                }
            } else if (scored.isNotEmpty()) {
                _parsedLyrics.value = emptyList()
                _currentLine.value = null
                _lyricStatus.value = LyricStatus.LowConfidence(scored.first().score)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (stale()) return
            Log.e(TAG, "Re-search failed", e)
            _lyricStatus.value = LyricStatus.Error(e.message ?: "Re-search failed")
        }
    }

    /**
     * Fill the candidate list for the manual picker without touching the lyrics on screen
     * (a cached or hand-picked version stays in place).
     */
    suspend fun loadCandidates(title: String, artist: String, album: String, durationMs: Long) {
        val t = currentTrackId.ifBlank { return }
        if (title.isBlank() || artist.isBlank()) return
        val results = withContext(Dispatchers.IO) {
            aggregateSearch(LyricsSearchRequest(title, artist, album, durationMs, t), waitAll = true)
        }
        if (t != currentTrackId) return
        _candidates.value = sortCandidates(adjustForQuality(results.map { LyricMatcher.score(it, title, artist, album, durationMs) }))
    }

    /**
     * Playlist precache for one track: the same providers and scoring as playback, minus the
     * unofficial ones only when the user explicitly disabled caching them. Reuses already
     * cached non-LRC lyrics without re-searching, writes the best acceptable match (or keeps
     * any usable prior cache), and never touches what is on screen. Returns true when synced
     * lyrics are cached.
     */
    suspend fun precacheTrack(trackId: String, title: String, artist: String, durationMs: Long): Boolean {
        val existing = withContext(Dispatchers.IO) { cacheDao.getByTrackId(trackId) }
        if (existing != null && (existing.source == "manual" || isReusableNonLrcCache(existing))) {
            return true
        }
        val allowUnofficial = AppSettings.cacheUnofficial.value != false
        val request = LyricsSearchRequest(trackName = title, artistName = artist, durationMs = durationMs, trackId = trackId)
        val found = withContext(Dispatchers.IO) {
            aggregateSearch(request, waitAll = true) { allowUnofficial || it !in memoryOnlySources }
        }
        val rejectedIds = withContext(Dispatchers.IO) { rejectedDao.getRejectedSourceLyricIds(trackId).toSet() }
        val keep = existing?.takeIf {
            it.fetchStatus == "success" && it.confidenceScore >= MIN_ACCEPT_SCORE &&
                !it.syncedLyrics.isNullOrEmpty() && rejectedIds.isEmpty() &&
                found.none { c -> c.source == it.source }
        }
        val withPrior = if (keep == null) found else found + LyricCandidate(
            trackName = keep.title, artistName = keep.artist, albumName = keep.album,
            durationMs = keep.durationMs, syncedLyrics = keep.syncedLyrics,
            plainLyrics = keep.plainLyrics, source = keep.source
        )
        val scored = sortCandidates(adjustForQuality(withPrior.map { LyricMatcher.score(it, title, artist, "", durationMs) }))
        val best = LyricMatcher.filterRejected(scored, rejectedIds).firstOrNull()
            ?.takeIf { it.score >= MIN_ACCEPT_SCORE && (!it.syncedLyrics.isNullOrEmpty() || !it.plainLyrics.isNullOrEmpty()) }
        if (best == null && existing?.fetchStatus == "success" && !existing.syncedLyrics.isNullOrEmpty()) {
            return true
        }
        val entity = if (best == null) {
            LyricCacheEntity(
                spotifyTrackId = trackId, title = title, artist = artist, durationMs = durationMs,
                fetchStatus = "not_found", nextRetryAt = System.currentTimeMillis() + RETRY_DELAY_MS
            )
        } else {
            LyricCacheEntity(
                spotifyTrackId = trackId, title = title, artist = artist, durationMs = durationMs,
                syncedLyrics = best.syncedLyrics, plainLyrics = best.plainLyrics,
                fetchStatus = if (!best.syncedLyrics.isNullOrEmpty()) "success" else "plain_only",
                confidenceScore = best.score, source = best.source
            )
        }
        withContext(Dispatchers.IO) { cacheDao.upsert(entity) }
        Log.i(TAG, "Precached: $title source=${best?.source} score=${best?.score} status=${entity.fetchStatus}")
        return entity.fetchStatus == "success"
    }

    /**
     * The word/line preference changed: pick again for the song that is playing, from the
     * candidates already found (searching once if there are none). Hand-imported lyrics stay.
     */
    suspend fun repickForPreference(allowOnline: Boolean) {
        val t = currentTrackId.ifBlank { return }
        if (_lyricSource.value == "manual") return
        if (_candidates.value.isEmpty()) {
            if (!allowOnline) return
            loadCandidates(lastSearchTitle, lastSearchArtist, lastSearchAlbum, lastSearchDurationMs)
        }
        if (t != currentTrackId) return
        val sorted = sortCandidates(_candidates.value)
        _candidates.value = sorted
        val best = sorted.firstOrNull { it.score >= MIN_ACCEPT_SCORE && !it.syncedLyrics.isNullOrEmpty() } ?: return
        val lines = LrcParser.parse(best.syncedLyrics!!, best.translation)
        if (lines.isEmpty() || lines == _parsedLyrics.value) return
        Log.i(TAG, "Preference re-pick: source=${best.source} words=${hasWordTiming(best)}")
        setSource(best.source)
        cacheResult(t, lastSearchTitle, lastSearchArtist, lastSearchAlbum, lastSearchDurationMs, best)
        if (t != currentTrackId) return
        _parsedLyrics.value = lines
        _lyricStatus.value = LyricStatus.Synced(best.score)
    }

    /** Mark the current best match as wrong and blacklist it. */
    suspend fun rejectCurrentMatch(reason: String = "") {
        val trackId = currentTrackId.ifBlank { return }
        val candidates = _candidates.value
        if (candidates.isEmpty()) return
        val activeSource = _lyricSource.value
        val rejected = candidates.firstOrNull { it.source == activeSource } ?: candidates.first()
        val entity = RejectedLyricMatchEntity(
            spotifyTrackId = trackId,
            source = rejected.source,
            sourceLyricId = rejected.id.toString(),
            reason = reason.ifBlank { "User marked wrong" }
        )
        withContext(Dispatchers.IO) {
            rejectedDao.insert(entity)
        }
        Log.i(TAG, "Rejected match: ${rejected.trackName} (source=${rejected.source}, reason=$reason)")

        // Clear current lyrics so user sees empty state
        _parsedLyrics.value = emptyList()
        _currentLine.value = null
        _lyricStatus.value = LyricStatus.NotFound

        // Re-run search while keeping the rejection we just recorded!
        reSearch(clearRejections = false)
    }

    /** Track and source the current [_offsetMs] belongs to. */
    private var offsetKey = ""

    /**
     * Switch the lyric source. Offsets are kept per source (their timing differs), so
     * load this source's saved one; the offset from the cache row applies only to the
     * source it was saved with.
     */
    private fun setSource(source: String) {
        _lyricSource.value = source
        val key = "$currentTrackId|$source"
        val saved = AppSettings.sourceOffsetMs(currentTrackId, source)
        if (saved != null) _offsetMs = saved else if (key != offsetKey) _offsetMs = 0L
        offsetKey = key
        _currentOffsetMs.value = _offsetMs
    }

    /** Set per-track offset for the current source and save it. */
    suspend fun setOffsetMs(offsetMs: Long) {
        _offsetMs = offsetMs
        _currentOffsetMs.value = offsetMs
        if (currentTrackId.isNotBlank() && _lyricSource.value.isNotBlank()) {
            AppSettings.setSourceOffsetMs(currentTrackId, _lyricSource.value, offsetMs)
        }
        if (currentTrackId.isNotBlank()) {
            withContext(Dispatchers.IO) {
                val entity = cacheDao.getByTrackId(currentTrackId)
                if (entity != null && entity.source == _lyricSource.value) {
                    cacheDao.upsert(entity.copy(offsetMs = offsetMs))
                }
            }
        }
    }

    /** Adjust offset by [deltaMs] (positive = later, negative = earlier). */
    suspend fun adjustOffset(deltaMs: Long) {
        setOffsetMs(_offsetMs + deltaMs)
    }

    fun updatePosition(positionMs: Long) {
        val lines = _parsedLyrics.value
        if (lines.isEmpty()) return
        // Apply offset: adjust the playback position by the offset
        // Positive offset = lyrics appear later, so we look at an earlier position.
        // The per-song offset stacks on top of the global one from Settings.
        val adjustedPosition = (positionMs - _offsetMs - AppSettings.globalOffsetMs.value).coerceAtLeast(0)
        val line = LyricSyncEngine.findCurrentLine(lines, adjustedPosition)
        if (line != _currentLine.value) {
            _currentLine.value = line
        }
    }

    private suspend fun cacheResult(
        trackId: String, title: String, artist: String,
        album: String, durationMs: Long, best: LyricCandidate
    ) {
        // Unofficial sources are cached unless the user explicitly declined caching them.
        if (best.source in memoryOnlySources) {
            if (AppSettings.cacheUnofficial.value == false) {
                Log.i(TAG, "Skipping Room cache for memory-only source=${best.source}")
                return
            }
        }

        val fetchStatus = when {
            !best.syncedLyrics.isNullOrEmpty() -> "success"
            !best.plainLyrics.isNullOrEmpty() -> "plain_only"
            else -> "not_found"
        }
        val entity = LyricCacheEntity(
            spotifyTrackId = trackId,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            syncedLyrics = best.syncedLyrics,
            plainLyrics = best.plainLyrics,
            fetchStatus = fetchStatus,
            confidenceScore = best.score,
            source = best.source,
            offsetMs = _offsetMs
        )
        withContext(Dispatchers.IO) { cacheDao.upsert(entity) }
        Log.i(TAG, "Cached: $title source=${best.source} score=${best.score} status=$fetchStatus")
    }

    private suspend fun cacheNotfound(
        trackId: String, title: String, artist: String,
        album: String, durationMs: Long
    ) {
        val entity = LyricCacheEntity(
            spotifyTrackId = trackId,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            fetchStatus = "not_found",
            nextRetryAt = System.currentTimeMillis() + RETRY_DELAY_MS
        )
        withContext(Dispatchers.IO) { cacheDao.upsert(entity) }
    }

    private suspend fun updatePlayHistory(cached: LyricCacheEntity) {
        val now = System.currentTimeMillis()
        withContext(Dispatchers.IO) {
            cacheDao.upsert(cached.copy(lastPlayedAt = now))
            val existing = historyDao.getByTrackId(cached.spotifyTrackId)
            if (existing != null) {
                historyDao.incrementPlayCount(cached.spotifyTrackId, now)
            } else {
                historyDao.upsert(
                    TrackPlayHistoryEntity(
                        spotifyTrackId = cached.spotifyTrackId,
                        title = cached.title,
                        artist = cached.artist,
                        album = cached.album,
                        durationMs = cached.durationMs,
                        firstSeenAt = now,
                        lastPlayedAt = now
                    )
                )
            }
        }
    }

    /**
     * Save manually imported lyrics for a track.
     * Once saved, fetchLyrics will always return these lyrics and never re-search online sources.
     */
    suspend fun saveManualLyrics(
        trackId: String,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 0,
        lrcText: String
    ) {
        if (trackId.isBlank()) return
        val lines = LrcParser.parse(lrcText)
        if (lines.isEmpty()) {
            Log.w(TAG, "saveManualLyrics: LRC text produced 0 lines")
            return
        }
        val generation = fetchGeneration.incrementAndGet()
        val entity = LyricCacheEntity(
            spotifyTrackId = trackId,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            source = "manual",
            syncedLyrics = lrcText,
            plainLyrics = null,
            fetchStatus = "success",
            confidenceScore = 100,
            nextRetryAt = null,
            offsetMs = 0L
        )
        withContext(Dispatchers.IO) { cacheDao.upsert(entity) }
        if (generation != fetchGeneration.get()) return
        if (currentTrackId.isBlank() || currentTrackId == trackId) {
            currentTrackId = trackId
            _offsetMs = 0L
            offsetKey = "$trackId|manual"
            _currentOffsetMs.value = 0L
            _lyricSource.value = "manual"
            _currentLine.value = null
            _parsedLyrics.value = lines
            _lyricStatus.value = LyricStatus.Synced(100)
        }
        Log.i(TAG, "Manual lyrics saved: $title (${lines.size} lines)")
    }

    fun reset() {
        fetchGeneration.incrementAndGet()
        prefetched = null
        _parsedLyrics.value = emptyList()
        _currentLine.value = null
        _lyricStatus.value = LyricStatus.Idle
        _candidates.value = emptyList()
        _lyricSource.value = ""
        _offsetMs = 0L
        _currentOffsetMs.value = 0L
        currentTrackId = ""
        offsetKey = ""
    }

    /** Set status to indicate online search was skipped because of metered connection. */
    fun setMobileDataRestricted(trackId: String = "") {
        fetchGeneration.incrementAndGet()
        if (trackId.isNotBlank()) currentTrackId = trackId
        _parsedLyrics.value = emptyList()
        _currentLine.value = null
        _candidates.value = emptyList()
        _lyricStatus.value = LyricStatus.MobileDataRestricted
    }

    /**
     * Try to load cached lyrics for [trackId]. Returns true if cache was found and applied.
     * Used as fallback when [forceOnline] search returns nothing.
     */
    private suspend fun tryFallbackToCache(trackId: String): Boolean {
        val cached = withContext(Dispatchers.IO) { cacheDao.getByTrackId(trackId) }
        if (cached == null) {
            Log.d(TAG, "tryFallbackToCache: no cache entry for $trackId")
            return false
        }
        if (cached.fetchStatus != "success" && cached.fetchStatus != "plain_only") {
            Log.d(TAG, "tryFallbackToCache: cache entry status=${cached.fetchStatus}, no usable lyrics")
            return false
        }
        val synced = cached.syncedLyrics
        if (synced == null) {
            Log.d(TAG, "tryFallbackToCache: cache has status=${cached.fetchStatus} but no syncedLyrics")
            return false
        }
        val lines = LrcParser.parse(synced)
        if (lines.isEmpty()) return false
        _offsetMs = cached.offsetMs
            offsetKey = "$currentTrackId|${cached.source}"
        _currentOffsetMs.value = _offsetMs
        _parsedLyrics.value = lines
        _lyricStatus.value = LyricStatus.Synced(cached.confidenceScore)
        setSource(cached.source)
        Log.d(TAG, "Fallback to cache for $trackId (source=${cached.source})")
        return true
    }
}

sealed class LyricStatus {
    data object Idle : LyricStatus()
    data object Searching : LyricStatus()
    data class Synced(val score: Int) : LyricStatus()
    data object PlainOnly : LyricStatus()
    data object NotFound : LyricStatus()
    data object ParseError : LyricStatus()
    data class LowConfidence(val score: Int) : LyricStatus()
    data class Error(val message: String) : LyricStatus()
    data object MobileDataRestricted : LyricStatus()
}
