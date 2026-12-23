package com.example.spotifylyricsproxy.spotify.auth

import android.content.Context

data class Tokens(
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val expiresAtMs: Long = 0,
    /** The [SpotifySession.SCOPE_VERSION] the user authorized; 0 = never signed in. */
    val scopeVersion: Int = 0
)

interface TokenStorage {
    fun read(): Tokens
    fun write(tokens: Tokens)
    fun clear()
}

/** App-private SharedPreferences (backup is off in the manifest). Keys match older versions. */
class PrefsTokenStorage(context: Context) : TokenStorage {
    private val prefs = context.applicationContext.getSharedPreferences("spotify_webapi_auth", Context.MODE_PRIVATE)

    override fun read() = Tokens(
        accessToken = prefs.getString("access_token", null)?.takeIf { it.isNotBlank() },
        refreshToken = prefs.getString("refresh_token", null)?.takeIf { it.isNotBlank() },
        expiresAtMs = prefs.getLong("expires_at_ms", 0L),
        scopeVersion = prefs.getInt("scope_version", 0)
    )

    override fun write(tokens: Tokens) {
        prefs.edit()
            .putString("access_token", tokens.accessToken)
            .putString("refresh_token", tokens.refreshToken)
            .putLong("expires_at_ms", tokens.expiresAtMs)
            .putInt("scope_version", tokens.scopeVersion)
            .apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }
}
