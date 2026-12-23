package com.example.spotifylyricsproxy.lyrics

import android.util.Log
import com.example.spotifylyricsproxy.core.ChineseConverter
import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.database.AppDatabase
import com.example.spotifylyricsproxy.database.dao.LyricCacheDao
import com.example.spotifylyricsproxy.database.dao.RejectedLyricMatchDao
import com.example.spotifylyricsproxy.database.dao.TrackPlayHistoryDao
import com.example.spotifylyricsproxy.database.entity.LyricCacheEntity
import com.example.spotifylyricsproxy.database.entity.RejectedLyricMatchEntity
import com.example.spotifylyricsproxy.database.entity.TrackPlayHistoryEntity
import com.example.spotifylyricsproxy.lyrics.amll.AmllTtmlLyricsSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Cache score of a candidate the user picked by hand; see [isUserPick]. */
internal const val USER_PICK_SCORE = 100
private const val RETRY_DELAY_MS = 60 * 60 * 1000L
private const val TAG = "LyricsCache"
/**
 * Preferred source when scores are tied. LRCLIB returns the cleanest LRC (pure lyrics,
 * no credit lines).
 */
private const val DEFAULT_SOURCE = "lrclib"

/**
 * A candidate the user chose in the correction screen, cached at [USER_PICK_SCORE];
 * automatic scores stay below that (base <= 88, +5 word bonus), except AMLL, which is an
 * exact match and never re-searched anyway.
 */
internal fun isUserPick(e: LyricCacheEntity): Boolean =
    e.fetchStatus == "success" && e.confidenceScore >= USER_PICK_SCORE &&
        e.source != AmllTtmlLyricsSource.SOURCE && !e.syncedLyrics.isNullOrEmpty()

/**
 * Cached lyrics from any source other than LRCLIB (NetEase, QQ Music, Kugou, AMLL,
 * manual), or a candidate the user picked by hand, are final: reuse them without
 * repeating an online search.
 */
internal fun isReusableNonLrcCache(e: LyricCacheEntity): Boolean =
    e.fetchStatus == "success" && e.confidenceScore >= LyricRanker.MIN_ACCEPT_SCORE &&
        !e.syncedLyrics.isNullOrEmpty() &&
        (e.source != DEFAULT_SOURCE || isUserPick(e))

/** Everything the lyric pipeline reads from and writes to the database. */
class LyricsCacheStore(
    private val cacheDao: LyricCacheDao,
    private val historyDao: TrackPlayHistoryDao,
    private val rejectedDao: RejectedLyricMatchDao,
    private val prefs: LyricPrefs = AppLyricPrefs,
    private val io: CoroutineDispatcher = Dispatchers.IO
) {
    constructor(database: AppDatabase) : this(
        database.lyricCacheDao(), database.trackPlayHistoryDao(), database.rejectedLyricMatchDao()
    )

    /** What the user marked as wrong for this track ([LyricRejection.keys]). */
    suspend fun rejected(trackId: String): Set<String> = withContext(io) {
        LyricRejection.keys(rejectedDao.getByTrackId(trackId))
    }

    /** The row stored under exactly this track id. */
    suspend fun byTrackId(trackId: String): LyricCacheEntity? = withContext(io) { cacheDao.getByTrackId(trackId) }

    /** A cached row with its lyrics parsed at most once. */
    private class CachedRow(val entity: LyricCacheEntity) {
        private val lines: List<LrcLine> by lazy { entity.syncedLyrics?.let { LrcParser.parse(it) }.orEmpty() }
        fun matchesPreference(preferWords: Boolean): Boolean =
            lines.isNotEmpty() && lines.any { it.words.isNotEmpty() } == preferWords
        fun isRejected(rejected: Set<String>): Boolean =
            rejected.isNotEmpty() && LyricRejection.fingerprint(lines)?.let { it in rejected } == true
    }

    /**
     * The best cached row for a track: by id, else by title, artist and length (the same
     * song on another album). Rows the user marked as wrong are skipped.
     */
    suspend fun find(
        trackId: String,
        title: String,
        artist: String,
        durationMs: Long
    ): LyricCacheEntity? = withContext(io) {
        val preferWords = prefs.preferWords
        val rejected = rejected(trackId)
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

    /** Caches [candidate] for the track, unless the user declined caching its source. */
    suspend fun save(
        trackId: String, title: String, artist: String, album: String, durationMs: Long,
        candidate: LyricCandidate, offsetMs: Long, unofficial: Boolean
    ) {
        if (unofficial && prefs.cacheUnofficial == false) {
            Log.i(TAG, "Skipping cache for memory-only source=${candidate.source}")
            return
        }
        val entity = entityFor(trackId, title, artist, album, durationMs, candidate).copy(offsetMs = offsetMs)
        withContext(io) { cacheDao.upsert(entity) }
        Log.i(TAG, "Cached: $title source=${candidate.source} score=${candidate.score} status=${entity.fetchStatus}")
    }

    /** The row [candidate] would be stored as. */
    fun entityFor(
        trackId: String, title: String, artist: String, album: String, durationMs: Long,
        candidate: LyricCandidate
    ) = LyricCacheEntity(
        spotifyTrackId = trackId,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        syncedLyrics = candidate.syncedLyrics?.let { LrcParser.packWithTranslation(it, candidate.translation) },
        plainLyrics = candidate.plainLyrics,
        fetchStatus = when {
            !candidate.syncedLyrics.isNullOrEmpty() -> "success"
            !candidate.plainLyrics.isNullOrEmpty() -> "plain_only"
            else -> "not_found"
        },
        confidenceScore = candidate.score,
        source = candidate.source
    )

    suspend fun put(entity: LyricCacheEntity) = withContext(io) { cacheDao.upsert(entity) }

    suspend fun saveNotFound(trackId: String, title: String, artist: String, album: String, durationMs: Long) {
        put(
            LyricCacheEntity(
                spotifyTrackId = trackId,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                fetchStatus = "not_found",
                nextRetryAt = System.currentTimeMillis() + RETRY_DELAY_MS
            )
        )
    }

    suspend fun updateOffset(trackId: String, source: String, offsetMs: Long) = withContext(io) {
        val entity = cacheDao.getByTrackId(trackId)
        if (entity != null && entity.source == source) cacheDao.upsert(entity.copy(offsetMs = offsetMs))
    }

    /** Remember [keys] as wrong for the track and drop its cached copy of those lyrics. */
    suspend fun reject(trackId: String, source: String, fingerprint: String, keys: List<String>, reason: String) =
        withContext(io) {
            (keys + fingerprint).distinct().forEach { key ->
                rejectedDao.insert(
                    RejectedLyricMatchEntity(
                        spotifyTrackId = trackId,
                        source = source,
                        sourceLyricId = key,
                        reason = reason
                    )
                )
            }
            val cached = cacheDao.getByTrackId(trackId)
            if (cached != null && LyricRejection.fingerprint(cached.syncedLyrics) == fingerprint) {
                cacheDao.delete(trackId)
            }
        }

    suspend fun forgetRejection(trackId: String, keys: List<String>) = withContext(io) {
        keys.forEach { rejectedDao.remove(trackId, it) }
    }

    suspend fun deleteSources(sources: Set<String>) = withContext(io) {
        sources.forEach { cacheDao.deleteBySource(it) }
    }

    suspend fun recordPlay(cached: LyricCacheEntity) {
        val now = System.currentTimeMillis()
        withContext(io) {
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
}
