package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.AppSettings
import com.example.spotifylyricsproxy.core.ChineseConverter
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
        private const val MIN_ACCEPT_SCORE = LyricRanker.MIN_ACCEPT_SCORE
        /** Cache score of a candidate the user picked by hand; see [isUserPick]. */
        private const val USER_PICK_SCORE = 100
        private const val EARLY_GRACE_MS = 3_000L
        /** NetEase YRC word timing: `[lineStart,lineDur](wordStart,wordDur,0)`. */
        private val YRC_HINT = Regex("""^\[\d+,\d+]\(\d+,\d+,\d+\)""", RegexOption.MULTILINE)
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
        var deadline = SystemClock.uptimeMillis() + if (AppSettings.preferWordLyrics.value) KUGOU_TIMEOUT_MS else SOURCE_TIMEOUT_MS
        var kugouResponded = false
        repeat(sources.size) {
            val remaining = deadline - SystemClock.uptimeMillis()
            val batch = (if (remaining > 0) withTimeoutOrNull(remaining) { results.receive() } else null)
                ?: return@repeat
            val (source, candidates) = batch
            allCandidates.addAll(candidates)
            if (source == com.example.spotifylyricsproxy.lyrics.kugou.KugouLyricsSource.NAME) kugouResponded = true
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

    private val _activeLineIndices = MutableStateFlow<Set<Int>>(emptySet())
    val activeLineIndices: StateFlow<Set<Int>> = _activeLineIndices.asStateFlow()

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
        val cached = findCached(trackId, title, artist, durationMs)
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
        _activeLineIndices.value = emptySet()
        _lyricStatus.value = LyricStatus.Searching

        // Load what the user marked as wrong for this track
        val rejected = rejectedKeys(trackId)
        if (stale()) return

        // On unmetered (WiFi), skip cache and go directly to online sources.
        // Cache is only a fallback when every online source returns nothing.
        // On metered (mobile data), cache-first is still the default.
        var cached: LyricCacheEntity? = null
        // The cached row, whichever path read it: a source that fails this time round must
        // not throw away lyrics it supplied before.
        var priorCache: LyricCacheEntity? = null
        if (!forceOnline) {
            cached = findCached(trackId, title, artist, durationMs)
            priorCache = cached
        } else {
            // WiFi still searches online, but show any cached lyrics right away
            // instead of a blank "Searching…" while every source answers.
            val preview = findCached(trackId, title, artist, durationMs)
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
            var candidates = prefetchedHits
                ?: withContext(Dispatchers.IO) { aggregateSearch(request) }
            if (stale()) return

            if (candidates.isEmpty()) {
                Log.i(TAG, "fetchLyrics returned 0 results for '$title $artist', trying title-only")
                candidates = withContext(Dispatchers.IO) {
                    aggregateSearch(LyricsSearchRequest(trackName = title, artistName = "", durationMs = durationMs), waitAll = true)
                }
                if (stale()) return
            }

            if (candidates.isEmpty()) {
                Log.w(TAG, "No lyrics found for: $title - $artist")
                // Fall back to cache on forceOnline, so WiFi users still see cached lyrics when online fails
                if (tryFallbackToCache(trackId, title, artist, durationMs)) return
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
                    candidates.none { c -> c.source == it.source }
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
            val preferWords = AppSettings.preferWordLyrics.value
            scored = LyricRanker.adjustForQuality(scored, preferWords, expectedTitle = title)
            // DEBUG: dump every candidate's score breakdown
            scored.forEach { c ->
                Log.i(TAG, "Candidate: source=${c.source} title='${c.trackName}' artist='${c.artistName}' score=${c.score} synced=${!c.syncedLyrics.isNullOrEmpty()}")
            }
            // Sort so the best match is deterministic: score desc, ties to
            // the default source. filterRejected keeps order, so maxByOrNull
            // below picks the sorted head.
            scored = LyricRanker.sortCandidates(scored, preferWords)
            val filtered = LyricMatcher.filterRejected(scored, rejected)

            if (filtered.isEmpty()) {
                Log.w(TAG, "All candidates rejected for: $title - $artist")
                // Keep the scored list so the user can still manually choose if needed
                _candidates.value = LyricRanker.sortCandidates(scored, preferWords)
                _parsedLyrics.value = emptyList()
                _lyricStatus.value = LyricStatus.LowConfidence(0)
                return
            }

            val best = enrichWithSiblingTranslation(filtered.first(), scored)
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
        val candidate = enrichWithSiblingTranslation(list[index], list)
        Log.i(TAG, "Manual select: source=${candidate.source} title=${candidate.trackName} score=${candidate.score} hasSynced=${!candidate.syncedLyrics.isNullOrEmpty()}")

        _parsedLyrics.value = emptyList()
        _currentLine.value = null
        _activeLineIndices.value = emptySet()
        setSource(candidate.source)
        // Picking it by hand overrides an earlier "wrong" mark.
        forgetRejection(trackId, LyricRejection.keysOf(candidate) + candidate.id.toString())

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

    /**
     * Re-fetch and re-score from network, then update candidates. Lyrics marked as wrong are
     * listed but never applied automatically; picking one by hand brings it back.
     */
    suspend fun reSearch(
        title: String = "",
        artist: String = "",
        album: String = "",
        durationMs: Long = 0
    ) {
        val t = currentTrackId.ifBlank { return }
        val generation = fetchGeneration.incrementAndGet()
        fun stale() = generation != fetchGeneration.get()
        Log.i(TAG, "reSearch: trackId=$t lastTitle=$lastSearchTitle lastArtist=$lastSearchArtist")

        val rejected = rejectedKeys(t)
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
            val scored = LyricRanker.rank(
                results, searchTitle, searchArtist, searchAlbum, searchDuration,
                AppSettings.preferWordLyrics.value
            )
            val filtered = LyricMatcher.filterRejected(scored, rejected)

            _candidates.value = scored

            val best = filtered.firstOrNull()?.let { enrichWithSiblingTranslation(it, scored) }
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
                        _activeLineIndices.value = emptySet()
                        _lyricStatus.value = LyricStatus.Synced(best.score)
                    } else {
                        _parsedLyrics.value = emptyList()
                        _currentLine.value = null
                        _activeLineIndices.value = emptySet()
                        _lyricStatus.value = LyricStatus.ParseError
                    }
                } else {
                    _parsedLyrics.value = emptyList()
                    _currentLine.value = null
                    _activeLineIndices.value = emptySet()
                    _lyricStatus.value = LyricStatus.PlainOnly
                }
            } else if (scored.isNotEmpty()) {
                _parsedLyrics.value = emptyList()
                _currentLine.value = null
                _activeLineIndices.value = emptySet()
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
        _candidates.value = LyricRanker.rank(results, title, artist, album, durationMs, AppSettings.preferWordLyrics.value)
    }

    /**
     * Playlist precache for one track: reuses manual/user-picked rows or synced cache entries
     * matching the word/line preference, otherwise searches in two stages (preferred-format
     * sources first, stopping early on an AMLL hit), writes the best acceptable match (or keeps
     * any usable prior cache), and never touches what is on screen. Returns true when synced
     * lyrics are cached.
     */
    suspend fun precacheTrack(trackId: String, title: String, artist: String, durationMs: Long): Boolean {
        val preferWords = AppSettings.preferWordLyrics.value
        val rejected = rejectedKeys(trackId)
        val existing = withContext(Dispatchers.IO) { cacheDao.getByTrackId(trackId) }
            ?.takeUnless { LyricRejection.fingerprint(it.syncedLyrics) in rejected }
        if (existing != null && (
                existing.source == "manual" ||
                    isUserPick(existing) ||
                    (existing.fetchStatus == "success" &&
                        existing.confidenceScore >= MIN_ACCEPT_SCORE &&
                        cacheMatchesPreference(existing.syncedLyrics, preferWords))
            )
        ) {
            return true
        }
        val allowUnofficial = AppSettings.cacheUnofficial.value != false
        val request = LyricsSearchRequest(trackName = title, artistName = artist, durationMs = durationMs, trackId = trackId)
        fun pickBest(found: List<LyricCandidate>): LyricCandidate? {
            val keep = existing?.takeIf {
                it.fetchStatus == "success" && it.confidenceScore >= MIN_ACCEPT_SCORE &&
                    !it.syncedLyrics.isNullOrEmpty() &&
                    found.none { c -> c.source == it.source }
            }
            val withPrior = if (keep == null) found else found + LyricCandidate(
                trackName = keep.title, artistName = keep.artist, albumName = keep.album,
                durationMs = keep.durationMs, syncedLyrics = keep.syncedLyrics,
                plainLyrics = keep.plainLyrics, source = keep.source
            )
            val scored = LyricRanker.rank(withPrior, title, artist, "", durationMs, preferWords)
            return LyricMatcher.filterRejected(scored, rejected).firstOrNull()
                ?.takeIf { it.score >= MIN_ACCEPT_SCORE && (!it.syncedLyrics.isNullOrEmpty() || !it.plainLyrics.isNullOrEmpty()) }
                ?.let { enrichWithSiblingTranslation(it, scored) }
        }
        val stage1 = withContext(Dispatchers.IO) {
            aggregateSearch(request, waitAll = true, stopOnAmll = true) {
                (allowUnofficial || it !in memoryOnlySources) && isStage1PrecacheSource(it, preferWords)
            }
        }
        val stage1Best = pickBest(stage1)
        val best = if (stage1Best != null && cacheMatchesPreference(stage1Best.syncedLyrics, preferWords)) {
            stage1Best
        } else {
            val stage2 = withContext(Dispatchers.IO) {
                aggregateSearch(request, waitAll = true, stopOnAmll = true) {
                    (allowUnofficial || it !in memoryOnlySources) && !isStage1PrecacheSource(it, preferWords)
                }
            }
            if (stage2.isEmpty()) stage1Best else pickBest(stage1 + stage2)
        }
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
                syncedLyrics = best.syncedLyrics?.let { LrcParser.packWithTranslation(it, best.translation) },
                plainLyrics = best.plainLyrics,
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
        val rejected = rejectedKeys(t)
        val sorted = LyricRanker.sortCandidates(_candidates.value, AppSettings.preferWordLyrics.value)
        _candidates.value = sorted
        val best = LyricMatcher.filterRejected(sorted, rejected)
            .firstOrNull { it.score >= MIN_ACCEPT_SCORE && !it.syncedLyrics.isNullOrEmpty() } ?: return
        val lines = LrcParser.parse(best.syncedLyrics!!, best.translation)
        if (lines.isEmpty() || lines == _parsedLyrics.value) return
        Log.i(TAG, "Preference re-pick: source=${best.source} words=${LyricRanker.hasWordTiming(best)}")
        setSource(best.source)
        cacheResult(t, lastSearchTitle, lastSearchArtist, lastSearchAlbum, lastSearchDurationMs, best)
        if (t != currentTrackId) return
        _parsedLyrics.value = lines
        _lyricStatus.value = LyricStatus.Synced(best.score)
    }

    /**
     * Mark the lyrics on screen as wrong for this track, drop their cached copy and show the
     * next best match. Works from what is displayed, so it needs no candidate list.
     */
    suspend fun rejectCurrentMatch(reason: String = "") {
        val trackId = currentTrackId.ifBlank { return }
        val shown = LyricRejection.fingerprint(_parsedLyrics.value) ?: return
        val source = _lyricSource.value
        val idKeys = _candidates.value
            .filter { LyricRejection.fingerprint(it.syncedLyrics) == shown }
            .mapNotNull { LyricRejection.idKey(it.source, it.id) }
        withContext(Dispatchers.IO) {
            (idKeys + shown).distinct().forEach { key ->
                rejectedDao.insert(
                    RejectedLyricMatchEntity(
                        spotifyTrackId = trackId,
                        source = source,
                        sourceLyricId = key,
                        reason = reason.ifBlank { "User marked wrong" }
                    )
                )
            }
            val cached = cacheDao.getByTrackId(trackId)
            if (cached != null && LyricRejection.fingerprint(cached.syncedLyrics) == shown) {
                cacheDao.delete(trackId)
            }
        }
        Log.i(TAG, "Rejected lyrics from source=$source")

        // Clear current lyrics so user sees empty state
        _parsedLyrics.value = emptyList()
        _currentLine.value = null
        _activeLineIndices.value = emptySet()
        _lyricStatus.value = LyricStatus.NotFound

        reSearch()
    }

    private suspend fun rejectedKeys(trackId: String): Set<String> = withContext(Dispatchers.IO) {
        LyricRejection.keys(rejectedDao.getByTrackId(trackId))
    }

    private suspend fun forgetRejection(trackId: String, keys: List<String>) = withContext(Dispatchers.IO) {
        keys.forEach { rejectedDao.remove(trackId, it) }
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
        val active = LyricSyncEngine.findActiveIndices(lines, adjustedPosition)
        if (active != _activeLineIndices.value) {
            _activeLineIndices.value = active
        }
        val line = LyricSyncEngine.findPrimaryActiveLine(lines, active, adjustedPosition)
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
            syncedLyrics = best.syncedLyrics?.let { LrcParser.packWithTranslation(it, best.translation) },
            plainLyrics = best.plainLyrics,
            fetchStatus = fetchStatus,
            confidenceScore = best.score,
            source = best.source,
            offsetMs = _offsetMs
        )
        withContext(Dispatchers.IO) { cacheDao.upsert(entity) }
        Log.i(TAG, "Cached: $title source=${best.source} score=${best.score} status=$fetchStatus")
    }

    /**
     * When [best] has no shipped translation, borrow one from a high-confidence sibling
     * candidate (e.g. AMLL/LRCLIB/Kugou lyrics + NetEase/QQ translation) if at least 50%
     * of lines align by timestamp.
     */
    private fun enrichWithSiblingTranslation(
        best: LyricCandidate,
        allScored: List<LyricCandidate>
    ): LyricCandidate {
        if (!best.translation.isNullOrBlank() || best.syncedLyrics.isNullOrBlank()) return best
        val parsed = LrcParser.parse(best.syncedLyrics)
        if (parsed.isEmpty() || parsed.any { it.translation != null }) return best
        val siblings = allScored
            .filter { it.score >= 65 && !it.translation.isNullOrBlank() }
            .sortedByDescending { it.score }
        for (sibling in siblings) {
            val trans = sibling.translation ?: continue
            val merged = LrcParser.mergeTranslation(parsed, trans, minCoverage = 0.5f)
            if (merged.any { it.translation != null }) {
                return best.copy(translation = trans)
            }
        }
        return best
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
        forgetRejection(trackId, listOfNotNull(LyricRejection.fingerprint(lines)))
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
            _activeLineIndices.value = emptySet()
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
        _activeLineIndices.value = emptySet()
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
        _activeLineIndices.value = emptySet()
        _candidates.value = emptyList()
        _lyricStatus.value = LyricStatus.MobileDataRestricted
    }

    /** A cached row with its lyrics parsed at most once. */
    private class CachedRow(val entity: LyricCacheEntity) {
        private val lines: List<LrcLine> by lazy { entity.syncedLyrics?.let { LrcParser.parse(it) }.orEmpty() }
        fun matchesPreference(preferWords: Boolean): Boolean =
            lines.isNotEmpty() && lines.any { it.words.isNotEmpty() } == preferWords
        fun isRejected(rejected: Set<String>): Boolean =
            rejected.isNotEmpty() && LyricRejection.fingerprint(lines)?.let { it in rejected } == true
    }

    private suspend fun findCached(
        trackId: String,
        title: String,
        artist: String,
        durationMs: Long
    ): LyricCacheEntity? = withContext(Dispatchers.IO) {
        val preferWords = AppSettings.preferWordLyrics.value
        val rejected = rejectedKeys(trackId)
        val byId = cacheDao.getByTrackId(trackId)?.let { CachedRow(it) }?.takeUnless { it.isRejected(rejected) }
        if (byId != null && (
                byId.entity.source == "manual" ||
                    isUserPick(byId.entity) ||
                    (isReusableNonLrcCache(byId.entity) && byId.matchesPreference(preferWords))
            )
        ) {
            return@withContext byId.entity
        }

        val trimmedTitle = title.trim()
        val titleCandidates = if (trimmedTitle.isEmpty()) {
            emptyList()
        } else {
            listOf(
                trimmedTitle,
                ChineseConverter.toSimplified(trimmedTitle),
                ChineseConverter.toTraditional(trimmedTitle)
            ).filter { it.isNotBlank() }
                .distinct()
                .flatMap { cacheDao.getByTitle(it) }
                .filter {
                    it.spotifyTrackId == trackId ||
                        cacheMatchesTrack(it.title, it.artist, it.durationMs, title, artist, durationMs)
                }
                .map { CachedRow(it) }
                .filterNot { it.isRejected(rejected) }
        }

        val hit = (listOfNotNull(byId) + titleCandidates)
            .distinctBy { it.entity.spotifyTrackId }
            .sortedWith(
                compareByDescending<CachedRow> { it.entity.fetchStatus == "success" && !it.entity.syncedLyrics.isNullOrEmpty() }
                    .thenByDescending { it.entity.source == "manual" || isUserPick(it.entity) }
                    .thenByDescending { it.matchesPreference(preferWords) }
                    .thenByDescending { isReusableNonLrcCache(it.entity) }
                    .thenByDescending { it.entity.confidenceScore }
            )
            .firstOrNull()?.entity
            ?: return@withContext null

        if (hit.spotifyTrackId != trackId) {
            Log.i(TAG, "Cache title fallback hit: ${hit.spotifyTrackId} -> $trackId (source=${hit.source})")
            if (isSpotifyTrackId(trackId) && hit.fetchStatus == "success") {
                val copy = hit.copy(spotifyTrackId = trackId)
                cacheDao.upsert(copy)
                return@withContext copy
            }
        }
        hit
    }

    /**
     * Try to load cached lyrics for [trackId]. Returns true if cache was found and applied.
     * Used as fallback when [forceOnline] search returns nothing.
     */
    private suspend fun tryFallbackToCache(
        trackId: String,
        title: String,
        artist: String,
        durationMs: Long
    ): Boolean {
        val cached = findCached(trackId, title, artist, durationMs)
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

internal fun cacheMatchesPreference(synced: String?, preferWords: Boolean): Boolean {
    if (synced.isNullOrEmpty()) return false
    val lines = LrcParser.parse(synced)
    if (lines.isEmpty()) return false
    return lines.any { it.words.isNotEmpty() } == preferWords
}

internal fun isStage1PrecacheSource(source: String, preferWords: Boolean): Boolean =
    if (preferWords) source != "lrclib" else source == "lrclib" || source == "netease"
