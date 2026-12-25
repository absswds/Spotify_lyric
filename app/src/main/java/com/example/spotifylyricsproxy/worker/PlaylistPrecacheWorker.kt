package com.example.spotifylyricsproxy.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.database.AppDatabase
import com.example.spotifylyricsproxy.database.entity.LyricCacheEntity
import com.example.spotifylyricsproxy.database.entity.PlaylistCacheJobEntity
import com.example.spotifylyricsproxy.lyrics.LyricsRepository
import com.example.spotifylyricsproxy.spotify.auth.NotSignedInException
import com.example.spotifylyricsproxy.spotify.auth.SpotifyAuth
import com.example.spotifylyricsproxy.spotify.auth.authorizedBody
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyTrack
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyWebApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import retrofit2.HttpException
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

private const val RETRY_AFTER_MS = 7 * 24 * 60 * 60 * 1000L

internal fun failedCacheEntry(
    trackId: String,
    title: String,
    artist: String,
    durationMs: Long,
    now: Long = System.currentTimeMillis()
): LyricCacheEntity = LyricCacheEntity(
    spotifyTrackId = trackId,
    title = title,
    artist = artist,
    durationMs = durationMs,
    fetchStatus = "failed",
    nextRetryAt = now + RETRY_AFTER_MS,
    lastTriedAt = now,
    updatedAt = now
)

/**
 * Caches the lyrics of one playlist. Runs in WorkManager, with a notification, so leaving
 * the screen or the app does not stop it. Already cached tracks are skipped, so a run that
 * the system interrupts picks up where it left off.
 */
class PlaylistPrecacheWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "PrecacheWorker"
        private const val CHANNEL_ID = "playlist_precache"
        private const val PAGE_SIZE = 100
        private const val PARALLEL_TRACKS = 3
        private const val MAX_ATTEMPTS = 3

        /** Tag on every precache job. */
        const val WORK_TAG = "playlist_precache"
        private const val PLAYLIST_TAG_PREFIX = "playlist:"

        private const val KEY_PLAYLIST_ID = "playlist_id"
        private const val KEY_PLAYLIST_NAME = "playlist_name"
        const val KEY_TOTAL = "total"
        const val KEY_DONE = "done"
        const val KEY_CACHED = "cached"
        const val KEY_FAILED = "failed"
        const val KEY_NOT_FOUND = "not_found"
        const val KEY_ERROR = "error"

        fun playlistIdOf(tags: Set<String>): String? =
            tags.firstOrNull { it.startsWith(PLAYLIST_TAG_PREFIX) }?.removePrefix(PLAYLIST_TAG_PREFIX)

        /** Does nothing if this playlist is already queued or running. */
        fun enqueue(context: Context, playlistId: String, playlistName: String) {
            val request = OneTimeWorkRequestBuilder<PlaylistPrecacheWorker>()
                .setInputData(workDataOf(KEY_PLAYLIST_ID to playlistId, KEY_PLAYLIST_NAME to playlistName))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(WORK_TAG)
                .addTag(PLAYLIST_TAG_PREFIX + playlistId)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(PLAYLIST_TAG_PREFIX + playlistId, ExistingWorkPolicy.KEEP, request)
        }
    }

    private val playlistName: String get() = inputData.getString(KEY_PLAYLIST_NAME).orEmpty()

    override suspend fun doWork(): Result {
        val playlistId = inputData.getString(KEY_PLAYLIST_ID) ?: return Result.failure()
        showProgress(0, 0)

        val tracks = try {
            fetchTracks(playlistId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NotSignedInException) {
            return failure(applicationContext.getString(R.string.error_not_logged_in))
        } catch (e: HttpException) {
            Log.w(TAG, "Playlist items: HTTP ${e.code()}")
            return when (e.code()) {
                401 -> failure(applicationContext.getString(R.string.error_auth_required))
                403 -> failure(applicationContext.getString(R.string.error_fetch_playlist))
                429, in 500..599 -> retryOrFail("HTTP ${e.code()}")
                else -> failure("HTTP ${e.code()}")
            }
        } catch (e: IOException) {
            return retryOrFail(e.message)
        }

        val db = AppDatabase.getInstance(applicationContext)
        val lyricsRepo = LyricsRepository.getInstance(db)
        val total = tracks.size
        val cached = AtomicInteger()
        val failed = AtomicInteger()
        val notFound = AtomicInteger()
        val done = AtomicInteger()
        val progressMutex = Mutex()
        var shownPercent = -1
        val slots = Semaphore(PARALLEL_TRACKS)

        coroutineScope {
            for (track in tracks) {
                launch {
                    slots.withPermit {
                        val artist = track.artists.joinToString(", ") { it.name }
                        try {
                            // Same providers and scoring as playback.
                            if (lyricsRepo.precacheTrack(track.id, track.name, artist, track.durationMs)) {
                                cached.incrementAndGet()
                            } else {
                                notFound.incrementAndGet()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to cache a track", e)
                            val dao = db.lyricCacheDao()
                            // Never overwrite lyrics that are already there with "failed".
                            if (dao.getByTrackId(track.id) == null) {
                                dao.upsert(failedCacheEntry(track.id, track.name, artist, track.durationMs))
                            }
                            failed.incrementAndGet()
                        }
                        progressMutex.withLock {
                            val finished = done.incrementAndGet()
                            val percent = finished * 100 / total
                            setProgress(counts(total, finished, cached.get(), failed.get(), notFound.get()))
                            if (percent != shownPercent) {
                                shownPercent = percent
                                showProgress(finished, total)
                            }
                        }
                    }
                }
            }
        }

        db.playlistCacheJobDao().upsert(
            PlaylistCacheJobEntity(
                playlistId = playlistId,
                playlistName = playlistName,
                totalTracks = total,
                cachedTracks = cached.get(),
                failedTracks = failed.get(),
                notFoundTracks = notFound.get(),
                lastScanAt = System.currentTimeMillis()
            )
        )
        Log.i(TAG, "Precache complete: ${cached.get()}/$total cached, ${notFound.get()} not found, ${failed.get()} failed")
        return Result.success(counts(total, total, cached.get(), failed.get(), notFound.get()))
    }

    private suspend fun fetchTracks(playlistId: String): List<SpotifyTrack> {
        val tracks = mutableListOf<SpotifyTrack>()
        var offset = 0
        do {
            val page = SpotifyAuth.session.authorizedBody { auth ->
                SpotifyWebApiClient.api.getPlaylistTracks(auth, playlistId, PAGE_SIZE, offset)
            }
            tracks += page.items.mapNotNull { it.track }.filter { it.id.isNotBlank() }
            offset += PAGE_SIZE
        } while (page.items.size == PAGE_SIZE && offset < page.total)
        return tracks
    }

    private fun counts(total: Int, done: Int, cached: Int, failed: Int, notFound: Int): Data = workDataOf(
        KEY_TOTAL to total, KEY_DONE to done, KEY_CACHED to cached,
        KEY_FAILED to failed, KEY_NOT_FOUND to notFound
    )

    private fun failure(message: String?): Result = Result.failure(workDataOf(KEY_ERROR to message.orEmpty()))

    private fun retryOrFail(message: String?): Result =
        if (runAttemptCount + 1 < MAX_ATTEMPTS) Result.retry() else failure(message)

    /**
     * Keeps the job alive past WorkManager's ten-minute limit. Android may refuse when the app
     * is in the background (a retry); the job then runs without it and is resumed if stopped.
     */
    private suspend fun showProgress(done: Int, total: Int) {
        try {
            setForeground(foregroundInfo(done, total))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Running without a foreground notification: ${e.javaClass.simpleName}")
        }
    }

    private fun foregroundInfo(done: Int, total: Int): ForegroundInfo {
        val context = applicationContext
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.precache_screen_title), NotificationManager.IMPORTANCE_LOW)
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_lyrics)
            .setContentTitle(playlistName.ifBlank { context.getString(R.string.precache_screen_title) })
            .setContentText(
                if (total > 0) context.getString(R.string.precache_progress_format, done, total)
                else context.getString(R.string.playlist_loading_tracks)
            )
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, context.getString(R.string.precache_cd_stop), WorkManager.getInstance(context).createCancelPendingIntent(id))
            .build()
        // One notification per playlist.
        val notificationId = id.hashCode()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }
}
