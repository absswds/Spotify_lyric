package com.example.spotifylyricsproxy.spotify.remote

/**
 * Somewhere playback controls can be sent: the phone's Spotify through App Remote or
 * through its system MediaSession, or another Connect device through the Web API.
 */
interface PlaybackSource {
    /** False when commands sent now would go nowhere. */
    val available: Boolean
    fun play()
    fun pause()
    fun skipNext()
    fun skipPrevious()
    fun seekTo(positionMs: Long)
}

/** A source that can also change the playback mode (the MediaSession cannot). */
interface PlaybackModeSource : PlaybackSource {
    fun setShuffle(shuffling: Boolean, onFailed: () -> Unit)
    fun setRepeat(repeatMode: Int, onFailed: () -> Unit)
}

/** Picks the source each command goes to. */
class PlaybackRouter(
    private val appRemote: PlaybackModeSource,
    private val mediaSession: PlaybackSource,
    private val webApi: PlaybackModeSource,
    private val otherDevicePlaying: () -> Boolean
) {
    /**
     * ColorOS freezes a paused Spotify about 20 s later, and App Remote calls to a frozen
     * Spotify are silently dropped, so the media card's play did nothing until our app was
     * opened. A transport control sent to Spotify's own MediaSession thaws it (checked
     * on-device), so play and skips go there first while it exists.
     */
    private fun waking(): PlaybackSource = when {
        otherDevicePlaying() -> webApi
        mediaSession.available -> mediaSession
        else -> appRemote
    }

    /** Pause and seek only matter while Spotify is awake: App Remote first. */
    private fun direct(): PlaybackSource = when {
        otherDevicePlaying() -> webApi
        appRemote.available -> appRemote
        else -> mediaSession
    }

    private fun modes(): PlaybackModeSource = if (otherDevicePlaying()) webApi else appRemote

    fun play() = waking().play()
    fun skipNext() = waking().skipNext()
    fun skipPrevious() = waking().skipPrevious()
    fun pause() = direct().pause()
    fun seekTo(positionMs: Long) = direct().seekTo(positionMs)
    fun setShuffle(shuffling: Boolean, onFailed: () -> Unit) = modes().setShuffle(shuffling, onFailed)
    fun setRepeat(repeatMode: Int, onFailed: () -> Unit) = modes().setRepeat(repeatMode, onFailed)
}
