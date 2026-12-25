package com.example.spotifylyricsproxy.spotify.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class TokenRefreshTest {
    @Test
    fun `success with and without a rotated refresh token`() {
        assertEquals(
            RefreshResult.Success("a", "r", 3600),
            parseRefreshResponse(200, """{"access_token":"a","refresh_token":"r","expires_in":3600}""")
        )
        assertEquals(
            RefreshResult.Success("a", null, null),
            parseRefreshResponse(200, """{"access_token":"a"}""")
        )
    }

    @Test
    fun `only invalid_grant throws the refresh token away`() {
        assertEquals(RefreshResult.Rejected, parseRefreshResponse(400, """{"error":"invalid_grant"}"""))
        assertEquals(RefreshResult.Failed, parseRefreshResponse(400, """{"error":"invalid_client"}"""))
        assertEquals(RefreshResult.Failed, parseRefreshResponse(429, """{"error":"invalid_grant"}"""))
        assertEquals(RefreshResult.Failed, parseRefreshResponse(503, "Service Unavailable"))
        assertEquals(RefreshResult.Failed, parseRefreshResponse(200, "{}"))
        assertEquals(RefreshResult.Failed, parseRefreshResponse(200, null))
    }
}
