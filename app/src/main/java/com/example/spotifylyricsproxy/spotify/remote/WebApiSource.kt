package com.example.spotifylyricsproxy.spotify.remote

import android.util.Log
import com.example.spotifylyricsproxy.spotify.auth.SpotifyAuth
import com.example.spotifylyricsproxy.spotify.auth.authorized
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyWebApi
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyWebApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.Response

private const val TAG = "WebApiSource"

/**
 * The phone's Spotify can't control another Connect device's playback, so while one plays,
 * controls go through the Web API; [afterControl] then picks up the result.
 */
class WebApiSource(
    private val scope: CoroutineScope,
    private val afterControl: suspend () -> Unit
) : PlaybackModeSource {
    override val available = true
    override fun play() = control { api, auth -> api.resume(auth) }
    override fun pause() = control { api, auth -> api.pause(auth) }
    override fun skipNext() = control { api, auth -> api.next(auth) }
    override fun skipPrevious() = control { api, auth -> api.previous(auth) }
    override fun seekTo(positionMs: Long) = control { api, auth -> api.seek(auth, positionMs) }

    // A failed mode change shows up with the next poll, so there is nothing to undo.
    override fun setShuffle(shuffling: Boolean, onFailed: () -> Unit) =
        control { api, auth -> api.shuffle(auth, shuffling) }

    override fun setRepeat(repeatMode: Int, onFailed: () -> Unit) {
        val state = when (repeatMode) {
            RepeatMode.TRACK -> "track"
            RepeatMode.CONTEXT -> "context"
            else -> "off"
        }
        control { api, auth -> api.repeat(auth, state) }
    }

    private fun control(call: suspend (SpotifyWebApi, String) -> Response<Unit>) {
        scope.launch {
            val resp = runCatching {
                withContext(Dispatchers.IO) { SpotifyAuth.session.authorized { call(SpotifyWebApiClient.api, it) } }
            }.getOrNull()
            if (resp?.isSuccessful != true) Log.w(TAG, "Web API playback control failed: ${resp?.code()}")
            delay(600)
            afterControl()
        }
    }
}
