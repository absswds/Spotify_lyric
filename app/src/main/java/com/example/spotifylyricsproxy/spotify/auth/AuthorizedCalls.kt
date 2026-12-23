package com.example.spotifylyricsproxy.spotify.auth

import retrofit2.HttpException
import retrofit2.Response

class NotSignedInException : Exception("Not signed in to Spotify")

private fun bearer(token: String) = "Bearer $token"

/** Runs a Web API call with a valid token, renewing and retrying once on 401. Null without a token. */
suspend fun <T> SpotifySession.authorized(call: suspend (authorization: String) -> Response<T>): Response<T>? {
    val token = (token() as? TokenResult.Valid)?.token ?: return null
    val response = call(bearer(token))
    if (response.code() != 401) return response
    val renewed = (tokenAfterUnauthorized(token) as? TokenResult.Valid)?.token ?: return response
    return call(bearer(renewed))
}

/**
 * [authorized] for calls that return the body and throw [HttpException].
 * @throws NotSignedInException when there is no token and none can be fetched.
 */
suspend fun <T> SpotifySession.authorizedBody(call: suspend (authorization: String) -> T): T {
    val token = (token() as? TokenResult.Valid)?.token ?: throw NotSignedInException()
    return try {
        call(bearer(token))
    } catch (e: HttpException) {
        if (e.code() != 401) throw e
        val renewed = (tokenAfterUnauthorized(token) as? TokenResult.Valid)?.token ?: throw e
        call(bearer(renewed))
    }
}
