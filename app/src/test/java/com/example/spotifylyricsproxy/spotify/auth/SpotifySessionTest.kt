package com.example.spotifylyricsproxy.spotify.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemoryStorage(var tokens: Tokens = Tokens()) : TokenStorage {
    override fun read() = tokens
    override fun write(tokens: Tokens) { this.tokens = tokens }
    override fun clear() { tokens = Tokens() }
}

class SpotifySessionTest {
    private var clock = 1_000_000L
    private val storage = MemoryStorage()
    private val refreshedWith = mutableListOf<String>()
    private var answer: RefreshResult = RefreshResult.Success("new-access", "new-refresh", 3600)

    private fun session(refresh: suspend (String) -> RefreshResult = { refreshedWith += it; answer }) =
        SpotifySession(storage, refresh) { clock }

    private fun expired(refreshToken: String? = "refresh-1") {
        storage.tokens = Tokens("old-access", refreshToken, clock - 1, SpotifySession.SCOPE_VERSION)
    }

    @Test
    fun `a valid token is handed out without refreshing`() = runBlocking {
        val s = session()
        s.onAuthorized("access", "refresh", 3600)
        assertEquals(TokenResult.Valid("access"), s.token())
        assertTrue(refreshedWith.isEmpty())
        assertTrue(s.signedIn.value)
    }

    @Test
    fun `an expired token is renewed and the rotated refresh token is kept`() = runBlocking {
        expired()
        val s = session()
        assertEquals(TokenResult.Valid("new-access"), s.token())
        assertEquals(listOf("refresh-1"), refreshedWith)
        assertEquals("new-refresh", storage.tokens.refreshToken)
        assertEquals("new-access", s.cachedToken())
    }

    @Test
    fun `without a new refresh token the old one stays`() = runBlocking {
        expired()
        answer = RefreshResult.Success("new-access", null, 3600)
        session().token()
        assertEquals("refresh-1", storage.tokens.refreshToken)
    }

    @Test
    fun `a rejected refresh token is discarded and asks for login`() = runBlocking {
        expired()
        answer = RefreshResult.Rejected
        val s = session()
        assertEquals(TokenResult.NeedsLogin, s.token())
        assertNull(storage.tokens.refreshToken)
        assertNull(storage.tokens.accessToken)
        assertFalse(s.signedIn.value)
        assertTrue("still someone who had signed in", s.hasAuthorizedBefore())
    }

    @Test
    fun `a temporary failure keeps the tokens and pauses before retrying`() = runBlocking {
        expired()
        answer = RefreshResult.Failed
        val s = session()
        assertEquals(TokenResult.Unavailable, s.token())
        assertEquals("refresh-1", storage.tokens.refreshToken)
        assertEquals(TokenResult.Unavailable, s.token())
        assertEquals(1, refreshedWith.size)
        assertTrue(s.signedIn.value)

        clock += 31_000
        answer = RefreshResult.Success("later", null, 3600)
        assertEquals(TokenResult.Valid("later"), s.token())
    }

    @Test
    fun `no refresh token means login`() = runBlocking {
        expired(refreshToken = null)
        val s = session()
        assertEquals(TokenResult.NeedsLogin, s.token())
        assertTrue(refreshedWith.isEmpty())
        assertFalse(s.signedIn.value)
    }

    @Test
    fun `tokens with old scopes are not renewed`() = runBlocking {
        storage.tokens = Tokens("a", "r", clock + 10_000, SpotifySession.SCOPE_VERSION - 1)
        val s = session()
        assertNull(s.cachedToken())
        assertEquals(TokenResult.NeedsLogin, s.token())
    }

    @Test
    fun `concurrent callers share one refresh`() = runBlocking {
        expired()
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val s = session { calls++; gate.await(); RefreshResult.Success("one", "two", 3600) }
        val callers = List(5) { async { s.token() } }
        repeat(10) { yield() }
        gate.complete(Unit)
        assertEquals(List(5) { TokenResult.Valid("one") }, callers.awaitAll())
        assertEquals(1, calls)
    }

    @Test
    fun `signing out during a refresh drops its result`() = runBlocking {
        expired()
        val gate = CompletableDeferred<Unit>()
        val s = session { gate.await(); RefreshResult.Success("late", "late-refresh", 3600) }
        val caller = async { s.token() }
        repeat(10) { yield() }
        s.signOut()
        gate.complete(Unit)
        assertEquals(TokenResult.NeedsLogin, caller.await())
        assertEquals(Tokens(), storage.tokens)
    }

    @Test
    fun `401 renews once and leaves a newer token alone`() = runBlocking {
        val s = session()
        s.onAuthorized("first", "refresh-1", 3600)
        assertEquals(TokenResult.Valid("new-access"), s.tokenAfterUnauthorized("first"))
        // A second caller that was still holding "first" gets the renewed token, no new request.
        assertEquals(TokenResult.Valid("new-access"), s.tokenAfterUnauthorized("first"))
        assertEquals(1, refreshedWith.size)
    }
}
