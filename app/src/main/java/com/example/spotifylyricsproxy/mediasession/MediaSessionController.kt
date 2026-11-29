package com.example.spotifylyricsproxy.mediasession

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.example.spotifylyricsproxy.MainActivity
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.spotify.remote.SpotifyRemoteRepository
import com.example.spotifylyricsproxy.spotify.remote.SpotifyTrackInfo
import kotlin.math.abs

/**
 * MediaSessionCompat controller that proxies to Spotify App Remote.
 * Shows lyrics as the track title in the system media card.
 */
class MediaSessionController(
    private val spotifyRepository: SpotifyRemoteRepository
) {
    private var appContext: Context? = null
    private var mediaSession: MediaSessionCompat? = null
    private var callback: ProxyCallback? = null

    private var currentTrack: SpotifyTrackInfo = SpotifyTrackInfo()

    private var reclaiming = false

    // Downscaled copy for Binder IPC (MediaMetadata + QueueItem) to avoid TransactionTooLargeException
    private var lastSourceArtId: Int = 0
    private var lastScaledArt: Bitmap? = null
    private var lastQueueTrackId: String = ""
    private var lastQueueTitle: String = ""
    private var lastQueueArtId: Int = 0
    private var lastPublishedState: Int = PlaybackStateCompat.STATE_NONE
    private var lastPublishedTrackId: String = ""
    private var lastPublishedPositionMs: Long = 0L
    private var lastPublishedAtElapsed: Long = 0L

    fun create(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val cb = ProxyCallback()
        callback = cb

        val mediaButtonReceiverComponent = ComponentName(ctx, MediaButtonReceiver::class.java)
        mediaSession = MediaSessionCompat(ctx, TAG, mediaButtonReceiverComponent, null).apply {
            setCallback(cb)
            @Suppress("DEPRECATION")
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            // Tell the system that tapping the media card opens our app
            setSessionActivity(
                PendingIntent.getActivity(
                    ctx,
                    0,
                    Intent(ctx, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            setQueueTitle(ctx.getString(R.string.mediasession_queue_title))
            isActive = true
        }
    }

    fun getSessionToken(): MediaSessionCompat.Token? = mediaSession?.sessionToken

    fun release() {
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        callback = null
        lastScaledArt = null
        lastSourceArtId = 0
    }

    fun updateForTrack(
        track: SpotifyTrackInfo,
        currentLine: LrcLine?,
        albumArt: Bitmap?,
        playbackPositionMs: Long = track.playbackPositionMs
    ) {
        val trackChanged = track.trackId != currentTrack.trackId
        currentTrack = track
        val isPlaying = track.trackId.isNotBlank() && !track.isPaused

        val waitingLabel = appContext?.getString(R.string.playback_title_waiting) ?: "Spotify"
        val title = currentLine?.text?.takeIf { it.isNotBlank() }
            ?: track.title.ifBlank { waitingLabel }
        val subtitle = if (track.title.isNotBlank() && track.artist.isNotBlank()) {
            "${track.title} - ${track.artist}"
        } else {
            track.title.ifBlank { track.artist }
        }

        val sessionArt = downscaleForSession(albumArt)

        // Update metadata
        val metadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, track.durationMs)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, track.album)
            .apply {
                sessionArt?.let { bitmap ->
                    putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, bitmap)
                }
            }
            .build()
        mediaSession?.setMetadata(metadata)

        // Only update the queue when track or artwork changes (not on every lyric line),
        // keeping Binder IPC lightweight.
        val artId = albumArt?.let(System::identityHashCode) ?: 0
        if (track.trackId != lastQueueTrackId || artId != lastQueueArtId || (lastQueueTitle.isEmpty() && title.isNotEmpty())) {
            lastQueueTrackId = track.trackId
            lastQueueTitle = track.title.ifBlank { waitingLabel }
            lastQueueArtId = artId
            val description = MediaDescriptionCompat.Builder()
                .setMediaId(track.trackId)
                .setTitle(lastQueueTitle)
                .setSubtitle(subtitle)
                .apply {
                    sessionArt?.let { bitmap ->
                        setIconBitmap(bitmap)
                    }
                }
                .build()
            @Suppress("DEPRECATION")
            val queue = MediaSessionCompat.QueueItem(
                description, track.trackId.hashCode().toLong()
            )
            mediaSession?.setQueue(listOf(queue))
        }

        updatePlaybackState(isPlaying, playbackPositionMs, force = trackChanged)
    }

    private fun downscaleForSession(source: Bitmap?): Bitmap? {
        if (source == null || source.isRecycled) return null
        val id = System.identityHashCode(source)
        if (id == lastSourceArtId && lastScaledArt?.isRecycled == false) return lastScaledArt
        val maxDim = maxOf(source.width, source.height)
        val scaled = if (maxDim > SESSION_ART_MAX_PX && source.width > 0 && source.height > 0) {
            val scale = SESSION_ART_MAX_PX.toFloat() / maxDim
            val w = (source.width * scale).toInt().coerceAtLeast(1)
            val h = (source.height * scale).toInt().coerceAtLeast(1)
            runCatching { Bitmap.createScaledBitmap(source, w, h, true) }.getOrNull() ?: source
        } else {
            source
        }
        lastSourceArtId = id
        lastScaledArt = scaled
        return scaled
    }

    /**
     * Move our session back to the top of the system's media priority stack, so the media
     * card, lock screen and 流体云 show our lyrics instead of Spotify's own session.
     * The stack (AOSP MediaSessionStack) promotes a session when it *transitions* into
     * PLAYING; Spotify does exactly that on every track change, so we repeat the transition
     * right after it. Only while actually playing.
     *
     * The PAUSED step has to last a moment: SystemUI debounces session updates, and an
     * instant PAUSED→PLAYING flip moves the priority stack but not the 流体云 capsule.
     * Returns false when there is nothing to reclaim; otherwise call [endReclaim] after
     * [RECLAIM_GAP_MS].
     */
    fun beginReclaim(positionMs: Long): Boolean {
        if (currentTrack.trackId.isBlank() || currentTrack.isPaused) return false
        reclaiming = true
        val clampedPos = positionMs.coerceAtLeast(0L)
        lastPublishedState = PlaybackStateCompat.STATE_PAUSED
        lastPublishedPositionMs = clampedPos
        lastPublishedAtElapsed = SystemClock.elapsedRealtime()
        mediaSession?.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(TRANSPORT_ACTIONS)
                .setState(PlaybackStateCompat.STATE_PAUSED, clampedPos, 0f)
                .build()
        )
        return true
    }

    fun endReclaim(positionMs: Long) {
        if (!reclaiming) return
        reclaiming = false
        updatePlaybackState(isPlaying = !currentTrack.isPaused, positionMs = positionMs, force = true)
    }

    /**
     * Update just the playback state (position, playing/paused).
     */
    fun updatePlaybackState(isPlaying: Boolean, positionMs: Long, force: Boolean = false) {
        // Keep the reclaim's PAUSED step until endReclaim(); the position tick would undo it.
        if (reclaiming) return

        val state = if (isPlaying) PlaybackStateCompat.STATE_PLAYING
        else if (currentTrack.trackId.isNotBlank()) PlaybackStateCompat.STATE_PAUSED
        else PlaybackStateCompat.STATE_NONE

        val now = SystemClock.elapsedRealtime()
        val clampedPos = positionMs.coerceAtLeast(0L)
        val sameStateAndTrack =
            state == lastPublishedState && currentTrack.trackId == lastPublishedTrackId
        val jumped = positionJumped(
            lastPos = lastPublishedPositionMs,
            lastAt = lastPublishedAtElapsed,
            lastPlaying = lastPublishedState == PlaybackStateCompat.STATE_PLAYING,
            now = now,
            newPos = clampedPos
        )
        if (!force && sameStateAndTrack && !jumped) {
            return
        }
        lastPublishedState = state
        lastPublishedTrackId = currentTrack.trackId
        lastPublishedPositionMs = clampedPos
        lastPublishedAtElapsed = now

        val playbackState = PlaybackStateCompat.Builder()
            .setActions(TRANSPORT_ACTIONS)
            .setState(state, clampedPos, if (isPlaying) 1.0f else 0.0f)
            .build()
        mediaSession?.setPlaybackState(playbackState)
    }

    /**
     * Callback that proxies MediaSession commands to Spotify.
     */
    private inner class ProxyCallback : MediaSessionCompat.Callback() {
        override fun onPlay() { spotifyRepository.play() }
        override fun onPause() { spotifyRepository.pause() }
        override fun onSkipToNext() { spotifyRepository.skipNext() }
        override fun onSkipToPrevious() { spotifyRepository.skipPrevious() }
        override fun onSeekTo(pos: Long) { spotifyRepository.seekTo(pos) }
    }

    companion object {
        private const val TAG = "LyricsMediaSession"
        private const val SESSION_ART_MAX_PX = 720

        /** How long the reclaim's PAUSED step lasts; see [beginReclaim]. */
        const val RECLAIM_GAP_MS = 500L

        internal const val SEEK_REPUBLISH_THRESHOLD_MS = 1500L

        internal fun positionJumped(
            lastPos: Long,
            lastAt: Long,
            lastPlaying: Boolean,
            now: Long,
            newPos: Long
        ): Boolean {
            val elapsed = if (lastPlaying) (now - lastAt).coerceAtLeast(0L) else 0L
            val expected = lastPos + elapsed
            return abs(newPos - expected) > SEEK_REPUBLISH_THRESHOLD_MS
        }
    }
}

private const val TRANSPORT_ACTIONS = PlaybackStateCompat.ACTION_PLAY_PAUSE or
    PlaybackStateCompat.ACTION_PLAY or
    PlaybackStateCompat.ACTION_PAUSE or
    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
    PlaybackStateCompat.ACTION_SEEK_TO
