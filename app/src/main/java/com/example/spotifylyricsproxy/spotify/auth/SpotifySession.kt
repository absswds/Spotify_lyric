package com.example.spotifylyricsproxy.spotify.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface TokenResult {
    data class Valid(val token: String) : TokenResult
    /** Nothing to renew with: the user has to authorize again. */
    data object NeedsLogin : TokenResult
    /** Renewing failed for now (offline, server trouble); try again later. */
    data object Unavailable : TokenResult
}

/**
 * The one owner of the Spotify Web API tokens: stores them, hands out a valid access token,
 * renews it with the refresh token (one request at a time) and forgets a dead one.
 */
class SpotifySession(
    private val storage: TokenStorage,
    private val refresh: suspend (refreshToken: String) -> RefreshResult,
    private val now: () -> Long = System::currentTimeMillis
) {
    companion object {
        /** Bump when the requested scopes change, so older tokens get replaced. */
        const val SCOPE_VERSION = 3
        private const val DEFAULT_LIFETIME_MS = 55 * 60_000L
        /** Renew this long before Spotify's own expiry. */
        private const val EXPIRY_MARGIN_SEC = 120L
        private const val RETRY_PAUSE_MS = 30_000L
    }

    private val lock = Any()
    private val refreshMutex = Mutex()
    /** Bumped on login and logout, so a refresh that was in flight meanwhile is dropped. */
    private var generation = 0
    private var retryNotBefore = 0L

    private val _signedIn = MutableStateFlow(isUsable(storage.read()))
    /** True while a token is at hand or can be renewed without the user. */
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    /** The user has authorized the current scopes at least once (the tokens may be gone since). */
    fun hasAuthorizedBefore(): Boolean = storage.read().scopeVersion >= SCOPE_VERSION

    /** A still-valid access token without touching the network, or null. */
    fun cachedToken(): String? {
        val t = storage.read()
        return t.accessToken?.takeIf { t.scopeVersion >= SCOPE_VERSION && now() < t.expiresAtMs }
    }

    /** A valid access token, renewing it first if it has expired. */
    suspend fun token(): TokenResult = cachedToken()?.let { TokenResult.Valid(it) } ?: renew()

    /** Spotify answered 401 to [rejectedToken]: drop it and renew (unless someone already has). */
    suspend fun tokenAfterUnauthorized(rejectedToken: String): TokenResult {
        synchronized(lock) {
            val t = storage.read()
            if (t.accessToken == rejectedToken) store(t.copy(accessToken = null, expiresAtMs = 0))
        }
        return token()
    }

    /** A new authorization replaces the whole session, including any old refresh token. */
    fun onAuthorized(accessToken: String, refreshToken: String?, expiresInSec: Long?) {
        synchronized(lock) {
            generation++
            retryNotBefore = 0
            store(Tokens(accessToken, refreshToken?.takeIf { it.isNotBlank() }, expiryFrom(expiresInSec), SCOPE_VERSION))
        }
    }

    fun signOut() {
        synchronized(lock) {
            generation++
            retryNotBefore = 0
            storage.clear()
            _signedIn.value = false
        }
    }

    private suspend fun renew(): TokenResult = refreshMutex.withLock {
        // Another caller may have renewed while this one waited.
        cachedToken()?.let { return@withLock TokenResult.Valid(it) }
        val (before, startedAt) = synchronized(lock) { storage.read() to generation }
        val refreshToken = before.refreshToken
        if (refreshToken == null || before.scopeVersion < SCOPE_VERSION) return@withLock TokenResult.NeedsLogin
        if (now() < retryNotBefore) return@withLock TokenResult.Unavailable
        // Once Spotify has rotated the refresh token the new one must be saved, so a
        // cancelled caller must not abort this halfway.
        withContext(NonCancellable) {
            val result = try {
                refresh(refreshToken)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                RefreshResult.Failed
            }
            synchronized(lock) {
                if (startedAt != generation) {
                    return@synchronized cachedToken()?.let { TokenResult.Valid(it) } ?: TokenResult.NeedsLogin
                }
                when (result) {
                    is RefreshResult.Success -> {
                        store(
                            before.copy(
                                accessToken = result.accessToken,
                                refreshToken = result.refreshToken ?: refreshToken,
                                expiresAtMs = expiryFrom(result.expiresInSec)
                            )
                        )
                        TokenResult.Valid(result.accessToken)
                    }
                    RefreshResult.Rejected -> {
                        store(Tokens(scopeVersion = before.scopeVersion))
                        TokenResult.NeedsLogin
                    }
                    RefreshResult.Failed -> {
                        retryNotBefore = now() + RETRY_PAUSE_MS
                        TokenResult.Unavailable
                    }
                }
            }
        }
    }

    private fun expiryFrom(expiresInSec: Long?): Long = now() +
        if (expiresInSec != null && expiresInSec > EXPIRY_MARGIN_SEC) (expiresInSec - EXPIRY_MARGIN_SEC) * 1000
        else DEFAULT_LIFETIME_MS

    private fun store(tokens: Tokens) {
        storage.write(tokens)
        _signedIn.value = isUsable(tokens)
    }

    private fun isUsable(t: Tokens): Boolean = t.scopeVersion >= SCOPE_VERSION &&
        (t.refreshToken != null || (t.accessToken != null && now() < t.expiresAtMs))
}
