package com.example.spotifylyricsproxy.spotify.remote

import android.util.Log
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyPlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** An answer from the Web API player endpoint; [state] is null when nothing plays anywhere. */
class PlayerAnswer(val state: SpotifyPlayerState?)

/**
 * Follows playback on other Spotify Connect devices by polling the Web API, and says
 * whether the phone's own Spotify or the other device is authoritative.
 */
class ConnectDeviceFollower(
    private val scope: CoroutineScope,
    private val host: Host,
    private val matcher: DeviceMatcher,
    /** Null when the request failed. */
    private val fetchPlayer: suspend () -> PlayerAnswer?,
    private val followEnabled: () -> Boolean,
    /** False while nothing needs the answer, or signed out, or offline. */
    private val canPoll: suspend () -> Boolean
) {
    /** What the follower reads and changes in the current playback. */
    interface Host {
        val track: SpotifyTrackInfo

        /** The phone's own Spotify counts again: re-read it. */
        fun refreshLocal()

        /** Playback stopped or moved somewhere that is not followed. */
        fun showPaused(positionMs: Long?)

        /** Show what another device is playing. */
        fun showRemote(track: SpotifyTrackInfo, shuffling: Boolean, repeatMode: Int, artUrl: String?)
    }

    private companion object {
        const val TAG = "ConnectFollower"
        const val OTHER_DEVICE_POLL_MS = 5_000L
        const val IDLE_POLL_MS = 15_000L
        const val LOCAL_CHECK_POLL_MS = 30_000L
        const val IDLE_POLL_MAX_MS = 120_000L
    }

    /**
     * Playback is on another Spotify Connect device. The phone's Spotify then keeps
     * reporting the last local state (paused, old track) through both App Remote and its
     * MediaSession, so the Web API is the only source; local paused events are ignored.
     */
    private val _otherDevicePlaying = MutableStateFlow(false)
    val otherDevicePlayingFlow: StateFlow<Boolean> = _otherDevicePlaying.asStateFlow()
    var otherDevicePlaying: Boolean
        get() = _otherDevicePlaying.value
        private set(value) { _otherDevicePlaying.value = value }

    /**
     * Another device plays while following it is turned off. The phone's Spotify mirrors that
     * playback as its own "playing" state, so we show paused and ignore its playing events,
     * or the media card would keep showing lyrics for music the user chose not to follow.
     */
    private val _playingElsewhere = MutableStateFlow(false)
    var playingElsewhere: Boolean
        get() = _playingElsewhere.value
        private set(value) { _playingElsewhere.value = value }

    /** Playback is on another device, followed or not: true → false means it came back here. */
    val playbackAwayFlow: Flow<Boolean> = combine(_otherDevicePlaying, _playingElsewhere) { a, b -> a || b }

    // Nothing playing anywhere: back off from IDLE_POLL_MS up to IDLE_POLL_MAX_MS.
    private var idlePollMs = IDLE_POLL_MS
    private var loop: Job? = null

    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (true) delay(step())
        }
    }

    fun stop() {
        loop?.cancel()
        loop = null
    }

    /** One round of the loop; returns how long to wait before the next. */
    internal suspend fun step(): Long {
        val localPlaying = !host.track.isPaused && !otherDevicePlaying
        if (localPlaying) idlePollMs = IDLE_POLL_MS
        if (!followEnabled() && otherDevicePlaying) otherDevicePlaying = false
        if (canPoll()) {
            poll()
        } else if (otherDevicePlaying || playingElsewhere) {
            // Without polls (signed out, offline) the Web API state goes stale,
            // so trust the phone's own Spotify again.
            Log.i(TAG, "Web API unavailable, back to local playback events")
            otherDevicePlaying = false
            playingElsewhere = false
            host.refreshLocal()
        }
        return when {
            otherDevicePlaying || playingElsewhere -> OTHER_DEVICE_POLL_MS
            localPlaying -> LOCAL_CHECK_POLL_MS
            else -> idlePollMs
        }
    }

    suspend fun poll() {
        val state = (fetchPlayer() ?: return).state
        val item = state?.item
        if (state != null && state.isPlaying && item != null && item.id.isNotBlank()) {
            idlePollMs = IDLE_POLL_MS
            val here = matcher.isThisDevice(state.device, item.id, host.track, otherDevicePlaying)
            Log.i(TAG, "Web player: device='${state.device?.name}' type=${state.device?.type} id=${state.device?.id} thisDevice=$here")
            // Track change in flight: decide on a later poll.
            if (here == null) return
            // Playing on this device: App Remote reports it directly.
            if (here) {
                otherDevicePlaying = false
                backFromElsewhere()
                return
            }
            if (!followEnabled()) {
                playingElsewhere = true
                if (!host.track.isPaused) host.showPaused(null)
                return
            }
            playingElsewhere = false
            otherDevicePlaying = true
            host.showRemote(
                SpotifyTrackInfo(
                    trackId = item.id,
                    trackUri = item.uri,
                    title = item.name,
                    artist = item.artists.firstOrNull()?.name ?: "",
                    album = item.album?.name ?: "",
                    durationMs = item.durationMs,
                    playbackPositionMs = state.progressMs ?: 0L,
                    isPaused = false
                ),
                shuffling = state.shuffleState,
                repeatMode = when (state.repeatState) {
                    "track" -> RepeatMode.TRACK
                    "context" -> RepeatMode.CONTEXT
                    else -> RepeatMode.OFF
                },
                artUrl = item.album?.images
                    ?.filter { it.url.isNotBlank() }
                    ?.maxByOrNull { it.width ?: 0 }
                    ?.url
            )
        } else if (!otherDevicePlaying) {
            // Stopped elsewhere: the phone's own events count again.
            backFromElsewhere()
            idlePollMs = (idlePollMs * 2).coerceAtMost(IDLE_POLL_MAX_MS)
        } else {
            otherDevicePlaying = false
            if (state == null || matcher.isThisDevice(state.device, state.item?.id, host.track, false) != false) {
                host.refreshLocal()
            } else {
                host.showPaused(state.progressMs)
            }
        }
    }

    private fun backFromElsewhere() {
        if (!playingElsewhere) return
        playingElsewhere = false
        host.refreshLocal()
    }
}
