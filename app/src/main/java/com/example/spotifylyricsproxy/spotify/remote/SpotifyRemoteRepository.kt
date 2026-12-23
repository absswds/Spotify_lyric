package com.example.spotifylyricsproxy.spotify.remote

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.core.AppSettings
import com.example.spotifylyricsproxy.spotify.auth.SpotifyAuth
import com.example.spotifylyricsproxy.spotify.auth.TokenResult
import com.example.spotifylyricsproxy.spotify.auth.authorized
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyWebApiClient
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.types.Image
import com.spotify.protocol.types.ImageUri
import com.spotify.protocol.types.PlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/** Repeat mode constants matching Spotify's PlayerOptions.repeatMode */
object RepeatMode {
    const val OFF = 0
    const val TRACK = 1
    const val CONTEXT = 2
}

data class PlaybackOptions(
    val isShuffling: Boolean = false,
    val repeatMode: Int = RepeatMode.OFF,
    val canToggleShuffle: Boolean = true,
    val canRepeatTrack: Boolean = true,
    val canRepeatContext: Boolean = true,
    val canSkipNext: Boolean = true,
    val canSkipPrev: Boolean = true,
    val canSeek: Boolean = true
)

class SpotifyRemoteRepository private constructor(
    context: Context,
    private val clientId: String,
    private val redirectUri: String
) {
    private val appContext = context.applicationContext

    companion object {
        private const val TAG = "SpotifyRemoteRepo"
        private const val SPOTIFY_PACKAGE = "com.spotify.music"
        private const val CONNECTION_TIMEOUT_MS = 15_000L
        private const val WAKE_TIMEOUT_MS = 8_000L
        private const val WATCHDOG_MS = 3_000L

        @Volatile
        private var instance: SpotifyRemoteRepository? = null

        fun getInstance(
            context: Context,
            clientId: String,
            redirectUri: String
        ): SpotifyRemoteRepository =
            instance ?: synchronized(this) {
                instance ?: SpotifyRemoteRepository(
                    context = context.applicationContext,
                    clientId = clientId,
                    redirectUri = redirectUri
                ).also { instance = it }
            }
    }

    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val albumArtCache = AlbumArtCache.getInstance(appContext)

    private var spotifyAppRemote: SpotifyAppRemote? = null
    private var albumArtJob: Job? = null
    private var lastImageUri: String = ""
    private var connectionTimeoutJob: Job? = null
    private var watchdogJob: Job? = null
    private var forceReconnectJob: Job? = null
    private var wakeTimeoutJob: Job? = null
    private var queueLoopJob: Job? = null
    private val connectGeneration = AtomicLong(0L)

    @Volatile private var uiAttached = false
    @Volatile private var serviceAttached = false
    @Volatile private var uiForeground = false

    /** The track Spotify plays next (from the Web API queue), or null when unknown. */
    private val _nextTrack = MutableStateFlow<com.example.spotifylyricsproxy.spotify.webapi.SpotifyTrack?>(null)
    val nextTrack: StateFlow<com.example.spotifylyricsproxy.spotify.webapi.SpotifyTrack?> = _nextTrack.asStateFlow()

    /**
     * Offline fallback: App Remote requires a network to connect, so when the
     * device is offline we read the track from Spotify's system MediaSession
     * instead. This keeps the lyric pipeline (and LRCLIB cache) working.
     */
    private val systemTrackSource = SystemMediaSessionTrackSource(appContext)
    private var systemTrackJob: Job? = null
    private var systemAlbumArtJob: Job? = null

    private val _connectionState = MutableStateFlow<SpotifyConnectionState>(
        SpotifyConnectionState.Disconnected
    )
    val connectionState: StateFlow<SpotifyConnectionState> = _connectionState.asStateFlow()

    private val _currentTrack = MutableStateFlow(SpotifyTrackInfo())
    val currentTrack: StateFlow<SpotifyTrackInfo> = _currentTrack.asStateFlow()

    private val _albumArt = MutableStateFlow<Bitmap?>(null)
    val albumArt: StateFlow<Bitmap?> = _albumArt.asStateFlow()

    private val _playbackOptions = MutableStateFlow(PlaybackOptions())
    val playbackOptions: StateFlow<PlaybackOptions> = _playbackOptions.asStateFlow()

    /** Poll the Web API only while the service or the visible UI needs the answer. */
    private val webPollAllowed: Boolean
        get() = serviceAttached || uiForeground

    private val albumArtFetcher = AlbumArtFetcher(albumArtCache, { spotifyAppRemote })

    private val follower: ConnectDeviceFollower = ConnectDeviceFollower(
        scope = repositoryScope,
        host = object : ConnectDeviceFollower.Host {
            override val track get() = _currentTrack.value
            override fun refreshLocal() = refreshState()
            override fun showPaused(positionMs: Long?) {
                val track = _currentTrack.value
                _currentTrack.value = track.copy(isPaused = true, playbackPositionMs = positionMs ?: track.playbackPositionMs)
            }
            override fun showRemote(track: SpotifyTrackInfo, shuffling: Boolean, repeatMode: Int, artUrl: String?) =
                adoptRemote(track, shuffling, repeatMode, artUrl)
        },
        matcher = DeviceMatcher(
            localNames = setOfNotNull(
                runCatching { android.provider.Settings.Global.getString(appContext.contentResolver, "device_name") }.getOrNull(),
                android.os.Build.MODEL
            ),
            isTablet = { appContext.resources.configuration.smallestScreenWidthDp >= 600 }
        ),
        fetchPlayer = ::fetchPlayer,
        followEnabled = { AppSettings.followOtherDevices.value },
        canPoll = { webPollAllowed && SpotifyAuth.session.token() is TokenResult.Valid }
    )

    val otherDevicePlayingFlow: StateFlow<Boolean> get() = follower.otherDevicePlayingFlow

    /** Playback is on another device, followed or not: true → false means it came back here. */
    val playbackAwayFlow get() = follower.playbackAwayFlow

    private val router = PlaybackRouter(
        appRemote = AppRemoteSource { spotifyAppRemote },
        mediaSession = systemTrackSource,
        webApi = WebApiSource(repositoryScope) { follower.poll() },
        otherDevicePlaying = { follower.otherDevicePlaying }
    )

    @Synchronized
    fun attach(isService: Boolean) {
        if (isService) serviceAttached = true else uiAttached = true
        ensureLoopsRunning()
        tryConnect()
    }

    @Synchronized
    fun detach(isService: Boolean) {
        if (isService) serviceAttached = false else uiAttached = false
        if (!isService) uiForeground = false
        if (!uiAttached && !serviceAttached) {
            queueLoopJob?.cancel()
            queueLoopJob = null
            follower.stop()
            disconnect()
        }
    }

    fun setUiForeground(foreground: Boolean) {
        uiForeground = foreground
    }

    private fun ensureLoopsRunning() {
        if (queueLoopJob?.isActive != true) {
            queueLoopJob = repositoryScope.launch(Dispatchers.Main) {
                var queuedFor = ""
                _currentTrack
                    .map { it.trackId }
                    .distinctUntilChanged()
                    .collect { id ->
                        _nextTrack.value = null
                        if (id.isBlank()) return@collect
                        delay(1_500) // let Spotify settle the new queue
                        if (_currentTrack.value.trackId == id && id != queuedFor) {
                            if (refreshQueue()) queuedFor = id
                        }
                    }
            }
        }
        follower.start()
    }

    /** False when the queue could not be read (signed out, expired token, offline). */
    private suspend fun refreshQueue(): Boolean {
        val response = runCatching {
            withContext(Dispatchers.IO) { SpotifyAuth.session.authorized { SpotifyWebApiClient.api.getQueue(it) } }
        }.getOrNull()
        if (response?.isSuccessful != true) {
            Log.w(TAG, "Queue lookup failed: ${response?.code()}")
            return false
        }
        _nextTrack.value = response.body()?.queue?.firstOrNull()?.takeIf { it.id.isNotBlank() }
        Log.i(TAG, "Next up: ${_nextTrack.value?.name}")
        return true
    }

    private suspend fun fetchPlayer(): PlayerAnswer? {
        val response = runCatching {
            withContext(Dispatchers.IO) { SpotifyAuth.session.authorized { SpotifyWebApiClient.api.getPlayer(it) } }
        }.getOrNull() ?: return null
        return if (response.isSuccessful) PlayerAnswer(response.body()) else null
    }

    private fun adoptRemote(track: SpotifyTrackInfo, shuffling: Boolean, repeatMode: Int, artUrl: String?) {
        watchdogJob?.cancel()
        _playbackOptions.value = _playbackOptions.value.copy(isShuffling = shuffling, repeatMode = repeatMode)
        val changed = track.trackId != _currentTrack.value.trackId
        _currentTrack.value = track
        if (changed) {
            lastImageUri = ""
            loadAlbumArt(track.trackId, null, directImageUrl = artUrl)
        }
    }

    private var wakeBrowser: android.media.browse.MediaBrowser? = null

    /**
     * Start Spotify's process without showing its UI, by binding its MediaBrowserService
     * (the same path Android Auto and headunits use). App Remote cannot bind a Spotify that
     * is not running, but once this wakes it the next [tryConnect] succeeds.
     */
    fun wakeSpotifyInBackground() {
        if (wakeBrowser != null) return
        val gen = connectGeneration.get()
        val browser = android.media.browse.MediaBrowser(
            appContext,
            android.content.ComponentName(
                SPOTIFY_PACKAGE,
                "com.spotify.mediabrowserservice.mediabrowserservice.SpotifyMediaBrowserService"
            ),
            object : android.media.browse.MediaBrowser.ConnectionCallback() {
                override fun onConnected() {
                    Log.i(TAG, "Spotify woken via MediaBrowserService")
                    release()
                    if (gen == connectGeneration.get()) tryConnect()
                }

                override fun onConnectionFailed() {
                    Log.w(TAG, "MediaBrowserService wake refused")
                    release()
                }

                override fun onConnectionSuspended() {
                    release()
                }

                private fun release() {
                    wakeTimeoutJob?.cancel()
                    wakeTimeoutJob = null
                    runCatching { wakeBrowser?.disconnect() }
                    wakeBrowser = null
                }
            },
            null
        )
        wakeBrowser = browser
        wakeTimeoutJob?.cancel()
        wakeTimeoutJob = repositoryScope.launch {
            delay(WAKE_TIMEOUT_MS)
            if (wakeBrowser === browser) {
                Log.w(TAG, "MediaBrowserService wake timed out")
                runCatching { browser.disconnect() }
                wakeBrowser = null
            }
        }
        try {
            browser.connect()
        } catch (e: Exception) {
            Log.w(TAG, "MediaBrowserService wake failed: ${e.message}")
            wakeTimeoutJob?.cancel()
            wakeBrowser = null
        }
    }

    fun tryConnect() {
        // Already connected — nothing to do
        if (_connectionState.value is SpotifyConnectionState.Connected) {
            if (spotifyAppRemote?.isConnected == true) {
                Log.d(TAG, "tryConnect: already connected, skipping")
                return
            }
            dropRemote()
        }
        if (_connectionState.value is SpotifyConnectionState.Connecting) {
            Log.d(TAG, "tryConnect: already connecting, skipping")
            return
        }

        Log.i(TAG, "tryConnect: state=${_connectionState.value}, attempting connection")

        startSystemTrackFallback()

        val gen = connectGeneration.incrementAndGet()
        connectionTimeoutJob?.cancel()
        _connectionState.value = SpotifyConnectionState.Connecting

        connectionTimeoutJob = repositoryScope.launch {
            delay(CONNECTION_TIMEOUT_MS)
            if (gen == connectGeneration.get() && _connectionState.value is SpotifyConnectionState.Connecting) {
                Log.w(TAG, "Connection timed out after ${CONNECTION_TIMEOUT_MS}ms")
                _connectionState.value = SpotifyConnectionState.Disconnected
                startSystemTrackFallback()
            }
        }

        val connectionParams = ConnectionParams.Builder(clientId)
            .setRedirectUri(redirectUri)
            .showAuthView(false)
            .build()

        SpotifyAppRemote.connect(
            appContext,
            connectionParams,
            object : com.spotify.android.appremote.api.Connector.ConnectionListener {
                override fun onConnected(appRemote: SpotifyAppRemote) {
                    if (gen != connectGeneration.get()) {
                        runCatching { SpotifyAppRemote.disconnect(appRemote) }
                        return
                    }
                    connectionTimeoutJob?.cancel()
                    Log.i(TAG, "Connected to Spotify")
                    spotifyAppRemote?.takeIf { it !== appRemote }?.let {
                        runCatching { SpotifyAppRemote.disconnect(it) }
                    }
                    spotifyAppRemote = appRemote
                    _connectionState.value = SpotifyConnectionState.Connected
                    subscribeToPlayerState()
                }

                override fun onFailure(throwable: Throwable) {
                    if (gen != connectGeneration.get()) return
                    connectionTimeoutJob?.cancel()
                    Log.e(TAG, "Connection failed", throwable)
                    val message = throwable.message ?: "Unknown error"
                    _connectionState.value = when {
                        message.contains("not installed", ignoreCase = true) ||
                            message.contains("unavailable", ignoreCase = true) ||
                            message.contains("Unable to connect", ignoreCase = true) ||
                            message.contains("Can't connect", ignoreCase = true) -> {
                            SpotifyConnectionState.SpotifyNotInstalled
                        }

                        message.contains("not logged in", ignoreCase = true) -> {
                            SpotifyConnectionState.SpotifyNotLoggedIn
                        }

                        message.contains("UserNotAuthorized") ||
                            message.contains("authorization is required", ignoreCase = true) ||
                            message.contains("auth-flow", ignoreCase = true) ||
                            message.contains("user is required to use Spotify") -> {
                            SpotifyConnectionState.Error(appContext.getString(R.string.error_auth_required))
                        }

                        else -> SpotifyConnectionState.Error(message)
                    }
                    startSystemTrackFallback()
                }
            }
        )
    }

    fun disconnect() {
        connectGeneration.incrementAndGet()
        connectionTimeoutJob?.cancel()
        connectionTimeoutJob = null
        forceReconnectJob?.cancel()
        forceReconnectJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        wakeTimeoutJob?.cancel()
        wakeTimeoutJob = null
        runCatching { wakeBrowser?.disconnect() }
        wakeBrowser = null
        albumArtJob?.cancel()
        albumArtJob = null
        playerSubscription?.cancel()
        playerSubscription = null
        stopSystemTrackFallback()
        spotifyAppRemote?.let {
            runCatching { SpotifyAppRemote.disconnect(it) }
        }
        spotifyAppRemote = null
        lastImageUri = ""
        _connectionState.value = SpotifyConnectionState.Disconnected
        _currentTrack.value = SpotifyTrackInfo()
        _albumArt.value = null
    }

    /** Start reading the current track from Spotify's system MediaSession. */
    private fun startSystemTrackFallback() {
        if (!systemTrackSource.isObserving) {
            systemTrackSource.start()
        }
        if (systemTrackJob?.isActive == true) return
        systemTrackJob = repositoryScope.launch {
            systemTrackSource.currentTrack.collect { track ->
                if (track.trackId.isBlank()) return@collect
                if (follower.otherDevicePlaying) {
                    return@collect
                }
                if (follower.playingElsewhere && !track.isPaused) return@collect
                if (_connectionState.value !is SpotifyConnectionState.Connected) {
                    _currentTrack.value = track
                } else {
                    checkRemoteAlive(track.trackId)
                }
            }
        }
        systemAlbumArtJob = repositoryScope.launch {
            // Spotify's session hands out a fresh (small) Bitmap on every metadata update;
            // swapping it in each time restarts the cover fade and background sampling, so
            // keep one cover per track and upgrade it once from the cache / Web API.
            var artTrackId = ""
            systemTrackSource.albumArt.collect { art ->
                val tid = _currentTrack.value.trackId
                if (!follower.otherDevicePlaying &&
                    !follower.playingElsewhere &&
                    _connectionState.value !is SpotifyConnectionState.Connected &&
                    tid.isNotBlank() &&
                    systemTrackSource.currentTrack.value.trackId == tid
                ) {
                    if (art != null) {
                        if (tid == artTrackId && _albumArt.value != null) return@collect
                        artTrackId = tid
                        _albumArt.value = art
                        launch {
                            val better = albumArtFetcher.loadHighRes(tid)
                            if (better != null &&
                                !follower.otherDevicePlaying &&
                                !follower.playingElsewhere &&
                                _currentTrack.value.trackId == tid &&
                                _connectionState.value !is SpotifyConnectionState.Connected
                            ) {
                                _albumArt.value = better
                            }
                        }
                    } else {
                        val cached = albumArtFetcher.cached(tid)
                        if (!follower.otherDevicePlaying &&
                            !follower.playingElsewhere &&
                            _connectionState.value !is SpotifyConnectionState.Connected &&
                            _currentTrack.value.trackId == tid
                        ) {
                            _albumArt.value = cached
                        }
                    }
                }
            }
        }
    }

    /** Stop the system MediaSession fallback and clear its state. */
    private fun stopSystemTrackFallback() {
        systemTrackJob?.cancel()
        systemTrackJob = null
        systemAlbumArtJob?.cancel()
        systemAlbumArtJob = null
        systemTrackSource.stop()
    }

    /** Force a fresh connection — disconnect first, then reconnect. */
    fun forceReconnect() {
        Log.i(TAG, "forceReconnect: disconnecting then reconnecting")
        disconnect()
        forceReconnectJob = repositoryScope.launch {
            delay(500)
            Log.i(TAG, "forceReconnect: attempting connect after delay")
            tryConnect()
        }
    }

    private fun checkRemoteAlive(systemTrackId: String) {
        watchdogJob?.cancel()
        if (systemTrackId == _currentTrack.value.trackId) return
        watchdogJob = repositoryScope.launch {
            delay(WATCHDOG_MS)
            if (_connectionState.value is SpotifyConnectionState.Connected &&
                systemTrackId != _currentTrack.value.trackId
            ) {
                Log.w(TAG, "App Remote is stale (system=$systemTrackId), reconnecting")
                dropRemote()
                tryConnect()
            }
        }
    }

    /** Forget a dead App Remote connection, keeping the system fallback running. */
    private fun dropRemote() {
        connectGeneration.incrementAndGet()
        playerSubscription?.cancel()
        playerSubscription = null
        spotifyAppRemote?.let { runCatching { SpotifyAppRemote.disconnect(it) } }
        spotifyAppRemote = null
        lastImageUri = ""
        _connectionState.value = SpotifyConnectionState.Disconnected
    }

    private var playerSubscription: com.spotify.protocol.client.PendingResult<PlayerState>? = null

    fun refreshState(hard: Boolean = false) {
        if (hard) {
            dropRemote()
            tryConnect()
        } else if (spotifyAppRemote?.isConnected == true) subscribeToPlayerState() else tryConnect()
    }

    private fun subscribeToPlayerState() {
        playerSubscription?.cancel()
        playerSubscription = spotifyAppRemote?.playerApi?.subscribeToPlayerState()
            ?.setEventCallback { playerState: PlayerState ->
                if (follower.otherDevicePlaying) {
                    return@setEventCallback
                }
                if (follower.playingElsewhere && !playerState.isPaused) return@setEventCallback
                val rawUri = playerState.track?.imageUri?.raw ?: ""
                val track = SpotifyTrackInfo(
                    trackId = playerState.track?.uri?.split(":")?.lastOrNull() ?: "",
                    trackUri = playerState.track?.uri ?: "",
                    title = playerState.track?.name ?: "",
                    artist = playerState.track?.artist?.name ?: "",
                    album = playerState.track?.album?.name ?: "",
                    durationMs = playerState.track?.duration ?: 0,
                    playbackPositionMs = playerState.playbackPosition,
                    isPaused = playerState.isPaused,
                    imageUri = rawUri
                )
                _currentTrack.value = track
                watchdogJob?.cancel()

                val opts = playerState.playbackOptions
                val restrictions = playerState.playbackRestrictions
                if (opts != null || restrictions != null) {
                    _playbackOptions.value = PlaybackOptions(
                        isShuffling = opts?.isShuffling ?: _playbackOptions.value.isShuffling,
                        repeatMode = opts?.repeatMode ?: _playbackOptions.value.repeatMode,
                        canToggleShuffle = restrictions?.canToggleShuffle ?: true,
                        canRepeatTrack = restrictions?.canRepeatTrack ?: true,
                        canRepeatContext = restrictions?.canRepeatContext ?: true,
                        canSkipNext = restrictions?.canSkipNext ?: true,
                        canSkipPrev = restrictions?.canSkipPrev ?: true,
                        canSeek = restrictions?.canSeek ?: true
                    )
                }

                if (rawUri != lastImageUri) {
                    lastImageUri = rawUri
                    loadAlbumArt(
                        trackId = track.trackId,
                        imageUri = playerState.track?.imageUri
                    )
                }
            }
            ?.setErrorCallback { error: Throwable ->
                Log.e(TAG, "Player state subscription error", error)
                dropRemote()
                tryConnect()
            }
    }

    fun play() = router.play()

    fun playUri(uri: String) {
        if (uri.isBlank()) return
        spotifyAppRemote?.playerApi?.play(uri)
    }

    fun playContext(contextUri: String, startIndex: Int, specificTrackUri: String = "") {
        if (contextUri.isBlank()) return
        val api = spotifyAppRemote?.playerApi ?: return

        Log.i(TAG, "playContext: context=$contextUri index=$startIndex track=$specificTrackUri")
        val wasShuffling = _playbackOptions.value.isShuffling
        if (wasShuffling) {
            api.setShuffle(false).setErrorCallback { e ->
                Log.w(TAG, "playContext: setShuffle(false) failed: ${e.message}")
            }
        }

        fun restoreShuffleIfNeeded() {
            if (wasShuffling) {
                api.setShuffle(true).setResultCallback {
                    Log.i(TAG, "Shuffle re-enabled after playContext")
                }.setErrorCallback { e ->
                    Log.w(TAG, "playContext: setShuffle(true) failed: ${e.message}")
                }
            }
        }

        if (specificTrackUri.isNotBlank()) {
            api.play(specificTrackUri).setResultCallback {
                Log.i(TAG, "playContext: track playing, binding playlist context")
                if (startIndex >= 0) {
                    api.skipToIndex(contextUri, startIndex)
                        .setResultCallback {
                            Log.i(TAG, "playContext: bound to playlist index $startIndex in $contextUri")
                            restoreShuffleIfNeeded()
                        }
                        .setErrorCallback { e ->
                            Log.w(TAG, "playContext: skipToIndex failed: ${e.message}")
                            restoreShuffleIfNeeded()
                        }
                } else {
                    restoreShuffleIfNeeded()
                }
            }.setErrorCallback { e ->
                Log.w(TAG, "playContext: play(track) failed: ${e.message}, falling back to playlist")
                api.play(contextUri).setResultCallback {
                    if (startIndex > 0) {
                        api.skipToIndex(contextUri, startIndex).setResultCallback {
                            Log.i(TAG, "playContext: skipped to index $startIndex in $contextUri")
                            restoreShuffleIfNeeded()
                        }.setErrorCallback { e2 ->
                            Log.w(TAG, "playContext: skipToIndex failed: ${e2.message}")
                            restoreShuffleIfNeeded()
                        }
                    } else {
                        restoreShuffleIfNeeded()
                    }
                }.setErrorCallback { e2 ->
                    Log.w(TAG, "playContext: play(playlist) failed: ${e2.message}")
                    restoreShuffleIfNeeded()
                }
            }
        } else {
            api.play(contextUri).setResultCallback {
                if (startIndex > 0) {
                    api.skipToIndex(contextUri, startIndex).setResultCallback {
                        Log.i(TAG, "playContext: skipped to index $startIndex in $contextUri")
                        restoreShuffleIfNeeded()
                    }.setErrorCallback { e ->
                        Log.w(TAG, "playContext: skipToIndex failed: ${e.message}")
                        restoreShuffleIfNeeded()
                    }
                } else {
                    restoreShuffleIfNeeded()
                }
            }.setErrorCallback { e ->
                Log.w(TAG, "playContext: play failed: ${e.message}")
                restoreShuffleIfNeeded()
            }
        }
    }

    fun pause() = router.pause()

    fun skipNext() = router.skipNext()

    fun skipPrevious() = router.skipPrevious()

    fun seekTo(positionMs: Long) {
        // The other device reports the new position only with the next poll.
        if (follower.otherDevicePlaying) {
            _currentTrack.value = _currentTrack.value.copy(playbackPositionMs = positionMs)
        }
        router.seekTo(positionMs)
    }

    fun toggleShuffle() {
        val currentOpts = _playbackOptions.value
        val newShuffling = !currentOpts.isShuffling
        _playbackOptions.value = currentOpts.copy(isShuffling = newShuffling)
        Log.i(TAG, "toggleShuffle → $newShuffling")
        repositoryScope.launch { delay(1_500); refreshQueue() }
        router.setShuffle(newShuffling) {
            _playbackOptions.value = _playbackOptions.value.copy(isShuffling = currentOpts.isShuffling)
        }
    }

    /** Cycle repeat: OFF → CONTEXT → TRACK → OFF → ... */
    fun cycleRepeat() {
        val current = _playbackOptions.value
        val next = when (current.repeatMode) {
            RepeatMode.OFF -> RepeatMode.CONTEXT
            RepeatMode.CONTEXT -> RepeatMode.TRACK
            else -> RepeatMode.OFF
        }
        _playbackOptions.value = current.copy(repeatMode = next)
        Log.i(TAG, "cycleRepeat → $next")
        router.setRepeat(next) {
            _playbackOptions.value = _playbackOptions.value.copy(repeatMode = current.repeatMode)
        }
    }

    fun isConnected(): Boolean =
        _connectionState.value is SpotifyConnectionState.Connected

    fun isPlaying(): Boolean =
        !_currentTrack.value.isPaused && _currentTrack.value.trackId.isNotEmpty()

    private fun loadAlbumArt(trackId: String, imageUri: ImageUri?, directImageUrl: String? = null) {
        albumArtJob?.cancel()
        if (trackId.isBlank() && imageUri == null && directImageUrl.isNullOrBlank()) {
            _albumArt.value = null
            return
        }

        albumArtJob = repositoryScope.launch {
            val bitmap = albumArtFetcher.load(trackId, imageUri, directImageUrl)
            if (trackId == _currentTrack.value.trackId) {
                _albumArt.value = bitmap
            }
        }
    }
}
