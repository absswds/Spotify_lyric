package com.example.spotifylyricsproxy.spotify.auth

import com.example.spotifylyricsproxy.util.awaitResponse
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

sealed interface RefreshResult {
    data class Success(val accessToken: String, val refreshToken: String?, val expiresInSec: Long?) : RefreshResult
    /** The refresh token is dead (revoked, or older than six months): only a new login helps. */
    data object Rejected : RefreshResult
    /** Network, rate limit, server or client-configuration trouble: keep the tokens. */
    data object Failed : RefreshResult
}

/**
 * PKCE refresh, no client secret.
 * https://developer.spotify.com/documentation/web-api/concepts/refresh-tokens
 */
suspend fun requestTokenRefresh(client: OkHttpClient, clientId: String, refreshToken: String): RefreshResult {
    val request = Request.Builder()
        .url("https://accounts.spotify.com/api/token")
        .post(
            FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .add("client_id", clientId)
                .build()
        )
        .build()
    return client.newCall(request).awaitResponse().use { parseRefreshResponse(it.code, it.body?.string()) }
}

fun parseRefreshResponse(httpCode: Int, body: String?): RefreshResult {
    val json = runCatching { JSONObject(body.orEmpty()) }.getOrNull() ?: return RefreshResult.Failed
    if (httpCode in 200..299) {
        val access = json.optString("access_token")
        if (access.isBlank()) return RefreshResult.Failed
        return RefreshResult.Success(
            accessToken = access,
            // Only present when Spotify rotates it; otherwise the old one stays valid.
            refreshToken = json.optString("refresh_token").takeIf { it.isNotBlank() },
            expiresInSec = json.optLong("expires_in").takeIf { it > 0 }
        )
    }
    return if (httpCode == 400 && json.optString("error") == "invalid_grant") RefreshResult.Rejected
    else RefreshResult.Failed
}
