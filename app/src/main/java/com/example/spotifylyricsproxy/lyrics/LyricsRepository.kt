package com.example.spotifylyricsproxy.lyrics

import android.util.Log
import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.database.AppDatabase
import com.example.spotifylyricsproxy.database.entity.LyricCacheEntity
import com.example.spotifylyricsproxy.lyrics.amll.AmllTtmlLyricsSource
import com.example.spotifylyricsproxy.lyrics.lrclib.LyricsSearchRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * The lyrics of the song that is playing: decides between cache and online search, ranks
 * what comes back and publishes the lines to show. Providers are queried by
 * [LyricsSearcher]; everything stored goes through [LyricsCacheStore].
 */
class LyricsRepository(
    private val cache: LyricsCacheStore,
    private val searcher: LyricsSearcher,
    private val prefs: LyricPrefs = AppLyricPrefs,
    private val io: CoroutineDispatcher = Dispatchers.IO
) {

    companion object {
        private const val TAG = "LyricsRepo"
        /**
         * Below this the best candidate matched the title but not the artist (e.g. another
         * singer's song of the same name): don't show it or cache it; offer a manual search.
         */
        private const val MIN_ACCEPT_SCORE = LyricRanker.MIN_ACCEPT_SCORE

        @Volatile
        private var instance: LyricsRepository? = null

        /** Get or create the shared singleton, bound to the database. */
        fun getInstance(database: AppDatabase): LyricsRepository {
            return instance ?: synchronized(this) {
                instance ?: LyricsRepository(LyricsCacheStore(database), LyricsSearcher()).also { instance = it }
            }
        }
    }

    init {
        // Only wipe leftovers when the user explicitly declined caching them. This used to
        // run unconditionally, so every app start deleted the NetEase/QQ lyrics the user
        // had agreed to cache. (null = never asked, nothing gets written then anyway.)
        if (prefs.cacheUnofficial == false) {
            CoroutineScope(io).launch { cache.deleteSources(searcher.unofficialNames) }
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
    /** Track and source the current [_offsetMs] belongs to. */
    private var offsetKey = ""

    // Expose offset so UI can display it
    private val _currentOffsetMs = MutableStateFlow(0L)
    val currentOffsetMs: StateFlow<Long> = _currentOffsetMs.asStateFlow()

    /** Bumped on every fetch; a fetch whose generation is no longer current must not publish. */
    private val fetchGeneration = AtomicLong(0L)

    /** Search results fetched ahead for the queued next track: trackId to candidates. */
    @Volatile private var prefetched: Pair<String, List<LyricCandidate>>? = null

    fun getCurrentTrackId(): String = currentTrackId
    fun getOffsetMs(): Long = _offsetMs

    // ---- Automatic lookup ----

    /** Searches the next track's lyrics in advance so they show the moment it starts. */
    suspend fun prefetch(trackId: String, title: String, artist: String, album: String, durationMs: Long) {
        if (title.isEmpty() || artist.isEmpty() || trackId == currentTrackId || prefetched?.first == trackId) return
        val cached = cache.find(trackId, title, artist, durationMs)
        // These never search online anyway.
        if (cached != null && isFinal(cached)) return
        val request = LyricsSearchRequest(trackName = title, artistName = artist, albumName = album, durationMs = durationMs, trackId = trackId)
        val list = runCatching { search(request) }.getOrElse {
            if (it is CancellationException) throw it
            emptyList()
        }
        if (list.isNotEmpty()) {
            prefetched = trackId to list
            Log.i(TAG, "Prefetched ${list.size} candidates for next track: $title")
        }
    }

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
        clearLines()
        _lyricStatus.value = LyricStatus.Searching

        // What the user marked as wrong for this track
        val rejected = cache.rejected(trackId)
        if (stale()) return

        // On unmetered (WiFi), skip cache and go directly to online sources.
        // Cache is only a fallback when every online source returns nothing.
        // On metered (mobile data), cache-first is still the default.
        var cached: LyricCacheEntity? = null
        // The cached row, whichever path read it: a source that fails this time round must
        // not throw away lyrics it supplied before.
        val priorCache = cache.find(trackId, title, artist, durationMs)
        if (stale()) return
        if (!forceOnline) {
            cached = priorCache
        } else if (priorCache != null && isFinal(priorCache)) {
            // The user's own pick and cached non-LRC lyrics are final: don't search.
            cached = priorCache
        } else if (priorCache?.fetchStatus == "success" && priorCache.confidenceScore >= MIN_ACCEPT_SCORE) {
            // WiFi still searches online, but show any cached lyrics right away
            // instead of a blank "Searching…" while every source answers.
            useOffsetOf(priorCache)
            showCached(priorCache, score = 100)
        }

        // Cached line-only lyrics are shown right away, but we still search online:
        // NetEase word timing is never cached, so it can only be found live.
        var upgrading = false
        if (cached != null) {
            useOffsetOf(cached)
            Log.i(TAG, "Cache hit: $title (status=${cached.fetchStatus}, source=${cached.source}, offset=${_offsetMs}ms)")
            cache.recordPlay(cached)

            // Manual lyrics, candidates the user picked, and cached non-LRC lyrics always override: never re-search.
            // (A fresh search used to replace a picked Kugou version whenever Kugou was slow
            // or its title didn't match Spotify's, e.g. a Korean title for an English one.)
            if (isFinal(cached) && showCached(cached, cached.confidenceScore.coerceAtLeast(MIN_ACCEPT_SCORE))) return

            when (cached.fetchStatus) {
                "success" -> if (cached.confidenceScore < MIN_ACCEPT_SCORE) {
                    Log.i(TAG, "Ignoring low-confidence cache (${cached.confidenceScore}) for $title")
                } else if (showCached(cached, cached.confidenceScore)) {
                    // Cached lyrics in the preferred format are final; otherwise keep
                    // showing them and look for the other kind.
                    if (_parsedLyrics.value.any { it.words.isNotEmpty() } == prefs.preferWords) return
                    upgrading = true
                }
                // Always re-search when playing a song, don't wait for a retry timer.
                "not_found", "failed" -> Log.d(TAG, "not_found/failed cache — re-searching for $title")
                "plain_only" -> if (showCached(cached, cached.confidenceScore)) return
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
            var candidates = prefetchedHits ?: search(request)
            if (stale()) return

            if (candidates.isEmpty()) {
                Log.i(TAG, "fetchLyrics returned 0 results for '$title $artist', trying title-only")
                candidates = search(LyricsSearchRequest(trackName = title, artistName = "", durationMs = durationMs), waitAll = true)
                if (stale()) return
            }

            if (candidates.isEmpty()) {
                Log.w(TAG, "No lyrics found for: $title - $artist")
                // Fall back to cache on forceOnline, so WiFi users still see cached lyrics when online fails
                if (tryFallbackToCache(trackId, title, artist, durationMs)) return
                if (_parsedLyrics.value.isNotEmpty()) return // cached preview already showing
                cache.saveNotFound(trackId, title, artist, album, durationMs)
                _lyricStatus.value = LyricStatus.NotFound
                return
            }

            // A slow or failed source (Kugou, QQ...) must not demote what it gave us before.
            val ranking = rank(withPrior(candidates, priorCache), title, artist, album, durationMs, rejected)
            ranking.all.forEach { c ->
                Log.i(TAG, "Candidate: source=${c.source} title='${c.trackName}' artist='${c.artistName}' score=${c.score} synced=${!c.syncedLyrics.isNullOrEmpty()}")
            }
            // Keep the scored list so the user can still choose by hand.
            _candidates.value = ranking.all

            val best = ranking.best
            if (best == null) {
                Log.w(TAG, "All candidates rejected for: $title - $artist")
                clearLines()
                _lyricStatus.value = LyricStatus.LowConfidence(0)
                return
            }
            Log.i(TAG, "Best match: ${best.trackName} (score: ${best.score})")
            if (best.score < MIN_ACCEPT_SCORE) {
                // Probably a different song with the same title: wrong lyrics are worse
                // than none. Keep the candidates for the manual picker; cache nothing.
                Log.w(TAG, "Best match too weak (${best.score}) for $title - $artist")
                clearLines()
                _lyricStatus.value = LyricStatus.LowConfidence(best.score)
                return
            }

            // Load source-specific offset before caching so the previous track's offset isn't persisted.
            setSource(best.source)
            save(trackId, title, artist, album, durationMs, best)
            if (stale()) return

            // Show lyrics regardless of score. Score is only for candidate ranking,
            // never for hiding content.
            showCandidate(best)

        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (stale()) return
            Log.e(TAG, "Failed to fetch lyrics", e)
            _lyricStatus.value = LyricStatus.Error(e.message ?: "未知错误")
        }
    }

    // ---- Manual choice ----

    /** Manually select a candidate by index from [candidates]. */
    suspend fun selectCandidate(index: Int) {
        val list = _candidates.value
        if (index < 0 || index >= list.size) return
        val generation = fetchGeneration.incrementAndGet()
        val trackId = currentTrackId.ifBlank { return }
        val candidate = enrichWithSiblingTranslation(list[index], list)
        Log.i(TAG, "Manual select: source=${candidate.source} title=${candidate.trackName} score=${candidate.score} hasSynced=${!candidate.syncedLyrics.isNullOrEmpty()}")

        clearLines()
        setSource(candidate.source)
        // Picking it by hand overrides an earlier "wrong" mark.
        cache.forgetRejection(trackId, LyricRejection.keysOf(candidate) + candidate.id.toString())

        save(
            trackId = trackId,
            title = lastSearchTitle.ifBlank { candidate.trackName },
            artist = lastSearchArtist.ifBlank { candidate.artistName },
            album = lastSearchAlbum.ifBlank { candidate.albumName },
            durationMs = lastSearchDurationMs.takeIf { it > 0 } ?: candidate.durationMs,
            candidate = candidate.copy(score = USER_PICK_SCORE)
        )
        if (generation != fetchGeneration.get()) return
        showCandidate(candidate)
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

        val rejected = cache.rejected(t)
        if (stale()) return

        _lyricStatus.value = LyricStatus.Searching
        try {
            val cached = cache.byTrackId(t)
            if (stale()) return
            val searchTitle = title.ifBlank {
                cached?.title?.takeIf { it.isNotBlank() } ?: lastSearchTitle.ifBlank { return }
            }
            val searchArtist = artist.ifBlank {
                cached?.artist?.takeIf { it.isNotBlank() } ?: lastSearchArtist.ifBlank { return }
            }
            val searchAlbum = album.ifBlank { cached?.album?.takeIf { it.isNotBlank() } ?: lastSearchAlbum }
            val searchDuration = if (durationMs > 0) durationMs else (cached?.durationMs ?: lastSearchDurationMs)

            var results = search(LyricsSearchRequest(searchTitle, searchArtist, searchAlbum, searchDuration, t), waitAll = true)
            if (stale()) return
            if (results.isEmpty()) {
                Log.i(TAG, "reSearch returned 0 results for '$searchTitle $searchArtist', trying title-only")
                results = search(LyricsSearchRequest(trackName = searchTitle, artistName = ""), waitAll = true)
                if (stale()) return
                if (results.isEmpty()) {
                    _lyricStatus.value = LyricStatus.NotFound
                    _candidates.value = emptyList()
                    return
                }
            }
            val ranking = rank(results, searchTitle, searchArtist, searchAlbum, searchDuration, rejected)
            _candidates.value = ranking.all

            val best = ranking.best
            if (best != null && best.score >= MIN_ACCEPT_SCORE) {
                setSource(best.source)
                save(t, searchTitle, searchArtist, searchAlbum, searchDuration, best)
                if (stale()) return
                showCandidate(best)
            } else {
                clearLines()
                _lyricStatus.value = LyricStatus.LowConfidence(ranking.all.first().score)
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
        val results = search(LyricsSearchRequest(title, artist, album, durationMs, t), waitAll = true)
        if (t != currentTrackId) return
        _candidates.value = LyricRanker.rank(results, title, artist, album, durationMs, prefs.preferWords)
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
        val rejected = cache.rejected(t)
        val sorted = LyricRanker.sortCandidates(_candidates.value, prefs.preferWords)
        _candidates.value = sorted
        val best = LyricMatcher.filterRejected(sorted, rejected)
            .firstOrNull { it.score >= MIN_ACCEPT_SCORE && !it.syncedLyrics.isNullOrEmpty() } ?: return
        val lines = LrcParser.parse(best.syncedLyrics!!, best.translation)
        if (lines.isEmpty() || lines == _parsedLyrics.value) return
        Log.i(TAG, "Preference re-pick: source=${best.source} words=${LyricRanker.hasWordTiming(best)}")
        setSource(best.source)
        save(t, lastSearchTitle, lastSearchArtist, lastSearchAlbum, lastSearchDurationMs, best)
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
        cache.reject(trackId, source, shown, idKeys, reason.ifBlank { "User marked wrong" })
        Log.i(TAG, "Rejected lyrics from source=$source")

        // Clear current lyrics so user sees empty state
        clearLines()
        _lyricStatus.value = LyricStatus.NotFound

        reSearch()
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
        cache.forgetRejection(trackId, listOfNotNull(LyricRejection.fingerprint(lines)))
        cache.put(
            LyricCacheEntity(
                spotifyTrackId = trackId,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                source = "manual",
                syncedLyrics = lrcText,
                fetchStatus = "success",
                confidenceScore = USER_PICK_SCORE
            )
        )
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
            _lyricStatus.value = LyricStatus.Synced(USER_PICK_SCORE)
        }
        Log.i(TAG, "Manual lyrics saved: $title (${lines.size} lines)")
    }

    // ---- Playlist precache ----

    /**
     * Playlist precache for one track: reuses manual/user-picked rows or synced cache entries
     * matching the word/line preference, otherwise searches in two stages (preferred-format
     * sources first, stopping early on an AMLL hit), writes the best acceptable match (or keeps
     * any usable prior cache), and never touches what is on screen. Returns true when synced
     * lyrics are cached.
     */
    suspend fun precacheTrack(trackId: String, title: String, artist: String, durationMs: Long): Boolean {
        val preferWords = prefs.preferWords
        val rejected = cache.rejected(trackId)
        val existing = cache.byTrackId(trackId)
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
        val allowUnofficial = prefs.cacheUnofficial != false
        val request = LyricsSearchRequest(trackName = title, artistName = artist, durationMs = durationMs, trackId = trackId)
        fun pickBest(found: List<LyricCandidate>): LyricCandidate? =
            rank(withPrior(found, existing), title, artist, "", durationMs, rejected).best
                ?.takeIf { it.score >= MIN_ACCEPT_SCORE && (!it.syncedLyrics.isNullOrEmpty() || !it.plainLyrics.isNullOrEmpty()) }

        suspend fun stage(first: Boolean) = search(request, waitAll = true, stopOnAmll = true) {
            (allowUnofficial || it !in searcher.unofficialNames) && isStage1PrecacheSource(it, preferWords) == first
        }
        val stage1 = stage(first = true)
        val stage1Best = pickBest(stage1)
        val best = if (stage1Best != null && cacheMatchesPreference(stage1Best.syncedLyrics, preferWords)) {
            stage1Best
        } else {
            val stage2 = stage(first = false)
            if (stage2.isEmpty()) stage1Best else pickBest(stage1 + stage2)
        }
        if (best == null && existing?.fetchStatus == "success" && !existing.syncedLyrics.isNullOrEmpty()) {
            return true
        }
        if (best == null) {
            cache.saveNotFound(trackId, title, artist, "", durationMs)
            Log.i(TAG, "Precached: $title not found")
            return false
        }
        val entity = cache.entityFor(trackId, title, artist, "", durationMs, best)
        cache.put(entity)
        Log.i(TAG, "Precached: $title source=${best.source} score=${best.score} status=${entity.fetchStatus}")
        return entity.fetchStatus == "success"
    }

    // ---- Playback position and offsets ----

    /** Set per-track offset for the current source and save it. */
    suspend fun setOffsetMs(offsetMs: Long) {
        _offsetMs = offsetMs
        _currentOffsetMs.value = offsetMs
        if (currentTrackId.isNotBlank() && _lyricSource.value.isNotBlank()) {
            prefs.setSourceOffsetMs(currentTrackId, _lyricSource.value, offsetMs)
        }
        if (currentTrackId.isNotBlank()) {
            cache.updateOffset(currentTrackId, _lyricSource.value, offsetMs)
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
        val adjustedPosition = (positionMs - _offsetMs - prefs.globalOffsetMs).coerceAtLeast(0)
        val active = LyricSyncEngine.findActiveIndices(lines, adjustedPosition)
        if (active != _activeLineIndices.value) {
            _activeLineIndices.value = active
        }
        val line = LyricSyncEngine.findPrimaryActiveLine(lines, active, adjustedPosition)
        if (line != _currentLine.value) {
            _currentLine.value = line
        }
    }

    fun reset() {
        fetchGeneration.incrementAndGet()
        prefetched = null
        clearLines()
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
        clearLines()
        _candidates.value = emptyList()
        _lyricStatus.value = LyricStatus.MobileDataRestricted
    }

    // ---- Shared steps ----

    private class Ranking(
        /** Every candidate, scored, best first. */
        val all: List<LyricCandidate>,
        /** The best one the user has not marked as wrong. */
        val best: LyricCandidate?
    )

    private fun rank(
        candidates: List<LyricCandidate>,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        rejected: Set<String>
    ): Ranking {
        val all = LyricRanker.rank(candidates, title, artist, album, durationMs, prefs.preferWords)
        val best = LyricMatcher.filterRejected(all, rejected).firstOrNull()
        return Ranking(all, best?.let { enrichWithSiblingTranslation(it, all) })
    }

    /** Lets the cached lyrics compete when their source did not answer this time. */
    private fun withPrior(found: List<LyricCandidate>, prior: LyricCacheEntity?): List<LyricCandidate> {
        val keep = prior?.takeIf {
            it.fetchStatus == "success" && it.confidenceScore >= MIN_ACCEPT_SCORE &&
                it.source != "manual" && !it.syncedLyrics.isNullOrEmpty() &&
                found.none { c -> c.source == it.source }
        } ?: return found
        return found + LyricCandidate(
            trackName = keep.title, artistName = keep.artist, albumName = keep.album,
            durationMs = keep.durationMs, syncedLyrics = keep.syncedLyrics,
            plainLyrics = keep.plainLyrics, source = keep.source
        )
    }

    private suspend fun search(
        request: LyricsSearchRequest,
        waitAll: Boolean = false,
        stopOnAmll: Boolean = false,
        include: (String) -> Boolean = { true }
    ): List<LyricCandidate> = withContext(io) { searcher.search(request, waitAll, stopOnAmll, include) }

    private suspend fun save(
        trackId: String, title: String, artist: String,
        album: String, durationMs: Long, candidate: LyricCandidate
    ) = cache.save(
        trackId, title, artist, album, durationMs, candidate, _offsetMs,
        unofficial = candidate.source in searcher.unofficialNames
    )

    /** Manual lyrics, hand-picked candidates and cached non-LRC lyrics are never searched again. */
    private fun isFinal(e: LyricCacheEntity): Boolean = e.source == "manual" || isReusableNonLrcCache(e)

    private fun clearLines() {
        _parsedLyrics.value = emptyList()
        _currentLine.value = null
        _activeLineIndices.value = emptySet()
    }

    private fun showCandidate(candidate: LyricCandidate) {
        val synced = candidate.syncedLyrics
        if (synced.isNullOrEmpty()) {
            clearLines()
            _lyricStatus.value = LyricStatus.PlainOnly
            return
        }
        val lines = LrcParser.parse(synced, candidate.translation)
        if (lines.isEmpty()) {
            clearLines()
            _lyricStatus.value = LyricStatus.ParseError
            return
        }
        _currentLine.value = null
        _activeLineIndices.value = emptySet()
        _parsedLyrics.value = lines
        _lyricStatus.value = LyricStatus.Synced(candidate.score)
    }

    /** Shows the row's lyrics; false when it has none that parse. */
    private fun showCached(cached: LyricCacheEntity, score: Int): Boolean {
        val lines = cached.syncedLyrics?.let { LrcParser.parse(it) }.orEmpty()
        if (lines.isEmpty()) return false
        _parsedLyrics.value = lines
        _lyricStatus.value = LyricStatus.Synced(score)
        setSource(cached.source)
        return true
    }

    private fun useOffsetOf(cached: LyricCacheEntity) {
        _offsetMs = cached.offsetMs
        offsetKey = "$currentTrackId|${cached.source}"
        _currentOffsetMs.value = _offsetMs
    }

    /**
     * Switch the lyric source. Offsets are kept per source (their timing differs), so
     * load this source's saved one; the offset from the cache row applies only to the
     * source it was saved with.
     */
    private fun setSource(source: String) {
        _lyricSource.value = source
        val key = "$currentTrackId|$source"
        val saved = prefs.sourceOffsetMs(currentTrackId, source)
        if (saved != null) _offsetMs = saved else if (key != offsetKey) _offsetMs = 0L
        offsetKey = key
        _currentOffsetMs.value = _offsetMs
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

    /**
     * Try to load cached lyrics for [trackId]. Returns true if cache was found and applied.
     * Used as fallback when an online search returns nothing.
     */
    private suspend fun tryFallbackToCache(
        trackId: String,
        title: String,
        artist: String,
        durationMs: Long
    ): Boolean {
        val cached = cache.find(trackId, title, artist, durationMs) ?: return false
        if (cached.fetchStatus != "success" && cached.fetchStatus != "plain_only") return false
        useOffsetOf(cached)
        val shown = showCached(cached, cached.confidenceScore)
        if (shown) Log.d(TAG, "Fallback to cache for $trackId (source=${cached.source})")
        return shown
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
