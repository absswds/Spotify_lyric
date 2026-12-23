package com.example.spotifylyricsproxy.spotify.remote

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Fallback track source used when Spotify App Remote cannot connect —
 * which happens whenever the device is offline (App Remote's connection
 * handshake requires a network). The Spotify client itself keeps publishing
 * a system MediaSession (com.spotify.music) even when playing downloaded
 * tracks without a network, so we read the current track (and album art)
 * from there so the lyric pipeline can still start and hit the LRCLIB cache.
 *
 * Transport controls (play/pause/next/prev/seek) are forwarded directly to
 * Spotify's system MediaSession, so they keep working offline too.
 */
class SystemMediaSessionTrackSource(context: Context) : PlaybackSource {

    companion object {
        private const val TAG = "SysMediaSession"
        private const val SPOTIFY_PACKAGE = "com.spotify.music"
    }

    private val appContext = context.applicationContext
    private val sessionManager =
        appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _currentTrack = MutableStateFlow(SpotifyTrackInfo())
    val currentTrack: StateFlow<SpotifyTrackInfo> = _currentTrack.asStateFlow()

    private val _albumArt = MutableStateFlow<Bitmap?>(null)
    val albumArt: StateFlow<Bitmap?> = _albumArt.asStateFlow()

    /** True when the user has granted notification-access (needed to see
     *  other apps' MediaSessions on Android 11+). */
    val hasListenerPermission: Boolean
        get() = NotificationManagerCompat.getEnabledListenerPackages(appContext)
            .contains(appContext.packageName)

    private var controller: MediaController? = null
    private var callback: MediaController.Callback? = null
    private var started = false
    private var lastTrackId = ""

    val isObserving: Boolean
        get() = started && controller != null

    // ---- Transport controls (work offline, straight to Spotify) ----

    override val available: Boolean get() = controller != null
    override fun play() { controller?.transportControls?.play() }
    override fun pause() { controller?.transportControls?.pause() }
    override fun skipNext() { controller?.transportControls?.skipToNext() }
    override fun skipPrevious() { controller?.transportControls?.skipToPrevious() }
    override fun seekTo(positionMs: Long) { controller?.transportControls?.seekTo(positionMs) }

    // ---- Lifecycle ----

    /** Start observing Spotify's system MediaSession. Idempotent. */
    fun start() {
        if (started && controller != null) return
        started = true
        if (!hasListenerPermission) {
            Log.w(TAG, "Notification access not granted — cannot read Spotify session")
            started = false
            return
        }
        try {
            // On Android 11+ only a notification listener may enumerate other
            // apps' sessions; getActiveSessions(null) throws SecurityException.
            val listenerComponent = ComponentName(
                appContext, MediaSessionNotificationListener::class.java
            )
            val controllers = sessionManager.getActiveSessions(listenerComponent)
            val spotify = controllers.firstOrNull {
                it.packageName == SPOTIFY_PACKAGE
            } ?: run {
                Log.d(TAG, "No active Spotify MediaSession found")
                started = false
                return
            }
            controller = spotify
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    publish(metadata, spotify.playbackState)
                }

                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    publish(spotify.metadata, state)
                }

                override fun onSessionDestroyed() {
                    runCatching { callback?.let { controller?.unregisterCallback(it) } }
                    controller = null
                    callback = null
                    started = false
                    lastTrackId = ""
                    _currentTrack.value = SpotifyTrackInfo()
                    _albumArt.value = null
                }
            }
            callback = cb
            spotify.registerCallback(cb, mainHandler)
            publish(spotify.metadata, spotify.playbackState)
            Log.i(TAG, "Observing Spotify system MediaSession")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to observe system MediaSession", e)
            runCatching { callback?.let { controller?.unregisterCallback(it) } }
            controller = null
            callback = null
            started = false
        }
    }

    /** Stop observing. Idempotent. */
    fun stop() {
        if (!started && controller == null) return
        started = false
        try {
            callback?.let { controller?.unregisterCallback(it) }
        } catch (_: Exception) {
        }
        controller = null
        callback = null
        lastTrackId = ""
        _currentTrack.value = SpotifyTrackInfo()
        _albumArt.value = null
    }

    private fun publish(metadata: MediaMetadata?, state: PlaybackState?) {
        if (metadata == null) return
        val rawMediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID) ?: ""
        val rawMediaUri = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_URI) ?: ""
        val uri = rawMediaUri.takeIf { it.isNotBlank() } ?: rawMediaId
        // Spotify's mediaId is the spotify:track:<id> URI; App Remote's
        // trackId is the bare <id>. Extract the id so lyric cache keys match.
        val trackId = uri.substringAfterLast(":", uri)
            .ifBlank { rawMediaId.substringAfterLast(":", rawMediaId) }

        val rawPos = (state?.position ?: 0L).coerceAtLeast(0L)
        val livePos = if (state?.state == PlaybackState.STATE_PLAYING && state.lastPositionUpdateTime > 0L) {
            val elapsed = (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime).coerceAtLeast(0L)
            rawPos + (elapsed * state.playbackSpeed).toLong().coerceAtLeast(0L)
        } else {
            rawPos
        }

        val track = SpotifyTrackInfo(
            trackId = trackId,
            trackUri = uri,
            title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "",
            artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "",
            album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "",
            durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
            playbackPositionMs = livePos,
            isPaused = state?.state != PlaybackState.STATE_PLAYING,
            imageUri = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI) ?: ""
        )
        val art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (trackId != lastTrackId) {
            Log.i(TAG, "Derived trackId='$trackId' from mediaId='$rawMediaId' mediaUri='$rawMediaUri'")
        }
        Log.i(TAG, "System session track: ${track.title} - ${track.artist} id=${track.trackId.take(8)} paused=${track.isPaused} art=${art != null}")
        _currentTrack.value = track
        // Album art: prefer the embedded bitmap (works offline); clear old art on track change
        // if none is embedded so the previous song's cover isn't retained.
        if (art != null) {
            _albumArt.value = art
        } else if (trackId != lastTrackId) {
            _albumArt.value = null
        }
        lastTrackId = trackId
    }
}
