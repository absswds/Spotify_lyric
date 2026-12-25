package com.example.spotifylyricsproxy.spotify.auth

import android.content.Context
import android.util.Log
import com.example.spotifylyricsproxy.BuildConfig
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyWebApiClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import java.util.UUID

/**
 * Login entry point. The Spotify auth library uses PKCE (through the Spotify app when it is
 * installed, else a browser tab) and returns a refresh token along with the access token.
 */
object SpotifyAuth {
    private const val TAG = "SpotifyAuth"
    const val REDIRECT_URI = "spotifylyricsproxy://callback"

    private val SCOPES = arrayOf(
        "app-remote-control",
        "playlist-read-private",
        "playlist-read-collaborative",
        "user-read-private",
        "user-read-playback-state",
        "user-modify-playback-state"
    )

    lateinit var session: SpotifySession
        private set

    /** Set by the activity that can show Spotify's authorization screen. */
    var loginLauncher: ((AuthorizationRequest) -> Unit)? = null

    private var pendingState: String? = null

    fun init(context: Context) {
        if (::session.isInitialized) return
        session = SpotifySession(
            PrefsTokenStorage(context),
            { requestTokenRefresh(SpotifyWebApiClient.httpClient, BuildConfig.SPOTIFY_CLIENT_ID, it) }
        )
    }

    fun requestLogin() {
        val launch = loginLauncher ?: return
        val state = UUID.randomUUID().toString()
        pendingState = state
        launch(
            AuthorizationRequest.Builder(
                BuildConfig.SPOTIFY_CLIENT_ID,
                AuthorizationResponse.Type.TOKEN,
                REDIRECT_URI
            )
                .setScopes(SCOPES)
                .setState(state)
                .build()
        )
    }

    /** True when [response] signed the user in. */
    fun onLoginResult(response: AuthorizationResponse): Boolean {
        val expected = pendingState
        pendingState = null
        if (response.type != AuthorizationResponse.Type.TOKEN) {
            Log.i(TAG, "Login ended without a token: ${response.type} ${response.error.orEmpty()}")
            return false
        }
        // The Spotify app may leave the state out; a different one is never acceptable.
        if (expected != null && !response.state.isNullOrEmpty() && response.state != expected) {
            Log.w(TAG, "Login response state does not match the request, ignoring it")
            return false
        }
        val token = response.accessToken?.takeIf { it.isNotBlank() } ?: return false
        session.onAuthorized(token, response.refreshToken, response.expiresIn.toLong())
        Log.i(TAG, "Signed in (renewable=${!response.refreshToken.isNullOrBlank()})")
        return true
    }
}
