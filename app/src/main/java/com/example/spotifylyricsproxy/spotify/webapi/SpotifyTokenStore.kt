package com.example.spotifylyricsproxy.spotify.webapi

import android.content.Context
import android.content.SharedPreferences
import android.util.Log

/**
 * Persists the Spotify Web API access token (and optional PKCE refresh token) so it survives process death.
 * Tokens expire after ~1 hour; the caller should handle 401s gracefully.
 */
object SpotifyTokenStore {

    private const val PREFS_NAME = "spotify_webapi_auth"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_EXPIRES_AT = "expires_at_ms"
    private const val KEY_SAVED_AT = "saved_at_ms"
    private const val KEY_SCOPE_VERSION = "scope_version"
    private const val KEY_PKCE_VERIFIER = "pkce_verifier"
    /** Bump when the requested scopes change, so older tokens get replaced. */
    const val SCOPE_VERSION = 3
    private const val DEFAULT_EXPIRES_IN_MS = 55 * 60_000L
    private const val TAG = "SpotifyTokenStore"

    @Volatile
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            Log.i(TAG, "TokenStore initialized")
        }
    }

    fun save(
        accessToken: String,
        refreshToken: String? = null,
        expiresInSec: Long? = null
    ) {
        val p = prefs ?: return
        val now = System.currentTimeMillis()
        val ttlMs = if (expiresInSec != null && expiresInSec > 120) {
            (expiresInSec - 120) * 1000L
        } else {
            DEFAULT_EXPIRES_IN_MS
        }
        p.edit().apply {
            putString(KEY_ACCESS_TOKEN, accessToken)
            putLong(KEY_SAVED_AT, now)
            putLong(KEY_EXPIRES_AT, now + ttlMs)
            putInt(KEY_SCOPE_VERSION, SCOPE_VERSION)
            if (!refreshToken.isNullOrBlank()) {
                putString(KEY_REFRESH_TOKEN, refreshToken)
            }
        }.apply()
        Log.i(TAG, "Token saved (length=${accessToken.length}, hasRefresh=${!refreshToken.isNullOrBlank()})")
    }

    fun getAccessToken(): String? {
        val p = prefs ?: return null
        val token = p.getString(KEY_ACCESS_TOKEN, null)
        if (token.isNullOrBlank()) return null
        return token
    }

    fun getRefreshToken(): String? {
        val p = prefs ?: return null
        return p.getString(KEY_REFRESH_TOKEN, null)?.takeIf { it.isNotBlank() }
    }

    /** Clears only the expired access token (e.g. on 401), keeping refresh token & scope flag. */
    fun invalidateAccessToken() {
        val p = prefs ?: return
        p.edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_SAVED_AT)
            .remove(KEY_EXPIRES_AT)
            .apply()
        Log.i(TAG, "Access token invalidated")
    }

    fun clear() {
        val p = prefs ?: return
        p.edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_SAVED_AT)
            .remove(KEY_EXPIRES_AT)
            .remove(KEY_SCOPE_VERSION)
            .remove(KEY_PKCE_VERIFIER)
            .apply()
        Log.i(TAG, "Token cleared")
    }

    fun savePkceVerifier(verifier: String) {
        prefs?.edit()?.putString(KEY_PKCE_VERIFIER, verifier)?.apply()
    }

    fun consumePkceVerifier(): String? {
        val p = prefs ?: return null
        val v = p.getString(KEY_PKCE_VERIFIER, null)?.takeIf { it.isNotBlank() }
        p.edit().remove(KEY_PKCE_VERIFIER).apply()
        return v
    }

    /** Authorized at least once with the current scopes (the token may have expired since). */
    fun hasCurrentScopes(): Boolean {
        val p = prefs ?: return false
        return p.getInt(KEY_SCOPE_VERSION, 0) >= SCOPE_VERSION
    }

    /** Missing, expired (tokens last an hour) or lacking the current scopes. */
    fun needsRefresh(): Boolean {
        val p = prefs ?: return true
        if (getAccessToken() == null) return true
        val expiresAt = p.getLong(KEY_EXPIRES_AT, -1L)
        val expired = if (expiresAt > 0L) {
            System.currentTimeMillis() >= expiresAt
        } else {
            val age = ageMs()
            age < 0 || age > DEFAULT_EXPIRES_IN_MS
        }
        return expired || p.getInt(KEY_SCOPE_VERSION, 0) < SCOPE_VERSION
    }

    /** Returns the age of the saved token in milliseconds, or -1 if none. */
    fun ageMs(): Long {
        val p = prefs ?: return -1
        val savedAt = p.getLong(KEY_SAVED_AT, -1L)
        return if (savedAt < 0) -1 else System.currentTimeMillis() - savedAt
    }
}
