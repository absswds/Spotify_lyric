package com.example.spotifylyricsproxy.spotify.remote

import android.util.Log
import com.spotify.android.appremote.api.SpotifyAppRemote

private const val TAG = "AppRemoteSource"

class AppRemoteSource(private val remote: () -> SpotifyAppRemote?) : PlaybackModeSource {
    private val player get() = remote()?.playerApi

    override val available get() = remote() != null
    override fun play() { player?.resume() }
    override fun pause() { player?.pause() }
    override fun skipNext() { player?.skipNext() }
    override fun skipPrevious() { player?.skipPrevious() }
    override fun seekTo(positionMs: Long) { player?.seekTo(positionMs) }

    override fun setShuffle(shuffling: Boolean, onFailed: () -> Unit) {
        player?.setShuffle(shuffling)
            ?.setResultCallback { Log.i(TAG, "Shuffle set to $shuffling succeeded") }
            ?.setErrorCallback { e ->
                Log.w(TAG, "Shuffle set to $shuffling failed", e)
                onFailed()
            }
    }

    override fun setRepeat(repeatMode: Int, onFailed: () -> Unit) {
        player?.setRepeat(repeatMode)
            ?.setResultCallback { Log.i(TAG, "Repeat set to $repeatMode succeeded") }
            ?.setErrorCallback { e ->
                Log.w(TAG, "Repeat set to $repeatMode failed", e)
                onFailed()
            }
    }
}
