package com.example.spotifylyricsproxy.spotify.remote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyTokenStore
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyWebApiClient
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.types.Image
import com.spotify.protocol.types.ImageUri
import com.spotify.protocol.types.PlayerState
import com.spotify.sdk.android.auth.AuthorizationClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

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
    private val redirectUri: String,
    private val albumArtDimension: Image.Dimension = Image.Dimension.LARGE
) {
    private val appContext = context.applicationContext

    companion object {
        private const val TAG = "SpotifyRemoteRepo"
        private const val SPOTIFY_PACKAGE = "com.spotify.music"
        const val AUTH_REQUEST_CODE = 0x10
        private const val CONNECTION_TIMEOUT_MS = 15_000L
        private const val WAKE_TIMEOUT_MS = 8_000L
        private const val ART_TIMEOUT_MS = 8_000L
        private const val WATCHDOG_MS = 3_000L
        private const val OTHER_DEVICE_POLL_MS = 5_000L
        private const val IDLE_POLL_MS = 15_000L
        private const val LOCAL_CHECK_POLL_MS = 30_000L
        private const val IDLE_POLL_MAX_MS = 120_000L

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
    private val imageHttpClient: OkHttpClient = SpotifyWebApiClient.httpClient

    private val albumArtCache = AlbumArtCache.getInstance(appContext)

    private var spotifyAppRemote: SpotifyAppRemote? = null
    private var albumArtJob: Job? = null
    private var lastImageUri: String = ""
    private var connectionTimeoutJob: Job? = null
    private var watchdogJob: Job? = null
    private var forceReconnectJob: Job? = null
    private var wakeTimeoutJob: Job? = null
    private var queueLoopJob: Job? = null
    private var otherDeviceLoopJob: Job? = null
    private val connectGeneration = AtomicLong(0L)

    @Volatile private var uiAttached = false
    @Volatile private var serviceAttached = false
    @Volatile private var uiForeground = false

    /**
     * Playback is on another Spotify Connect device. The phone's Spotify then keeps
     * reporting the last local state (paused, old track) through both App Remote and its
     * MediaSession, so the Web API is the only source; local paused events are ignored.
     */
    private val _otherDevicePlaying = MutableStateFlow(false)
    val otherDevicePlayingFlow: StateFlow<Boolean> = _otherDevicePlaying.asStateFlow()
    private var otherDevicePlaying: Boolean
        get() = _otherDevicePlaying.value
        set(value) { _otherDevicePlaying.value = value }

    /**
     * Another device plays while following it is turned off. The phone's Spotify mirrors that
     * playback as its own "playing" state, so we show paused and ignore its playing events,
     * or the media card would keep showing lyrics for music the user chose not to follow.
     */
    private val _playingElsewhere = MutableStateFlow(false)
    private var playingElsewhere: Boolean
        get() = _playingElsewhere.value
        set(value) { _playingElsewhere.value = value }

    /** Playback is on another device, followed or not: true → false means it came back here. */
    val playbackAwayFlow: kotlinx.coroutines.flow.Flow<Boolean> =
        kotlinx.coroutines.flow.combine(_otherDevicePlaying, _playingElsewhere) { a, b -> a || b }

    private val webPollAllowed: Boolean
        get() = serviceAttached || uiForeground

    // Nothing playing anywhere: back off from IDLE_POLL_MS up to IDLE_POLL_MAX_MS.
    private var idlePollMs = IDLE_POLL_MS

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
            otherDeviceLoopJob?.cancel()
            otherDeviceLoopJob = null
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
        if (otherDeviceLoopJob?.isActive != true) {
            otherDeviceLoopJob = repositoryScope.launch(Dispatchers.Main) {
                while (true) {
                    val localPlaying = !_currentTrack.value.isPaused && !otherDevicePlaying
                    if (localPlaying) idlePollMs = IDLE_POLL_MS
                    if (!com.example.spotifylyricsproxy.core.AppSettings.followOtherDevices.value && otherDevicePlaying) {
                        otherDevicePlaying = false
                    }
                    if (webPollAllowed && !SpotifyTokenStore.needsRefresh()) {
                        pollOtherDevice()
                    } else if (otherDevicePlaying || playingElsewhere) {
                        // The token is renewed only from the foreground. Without polls the Web
                        // API state goes stale, so trust the phone's own Spotify again.
                        Log.i(TAG, "Web API unavailable, back to local playback events")
                        otherDevicePlaying = false
                        playingElsewhere = false
                        refreshState()
                    }
                    delay(
                        when {
                            otherDevicePlaying || playingElsewhere -> OTHER_DEVICE_POLL_MS
                            localPlaying -> LOCAL_CHECK_POLL_MS
                            else -> idlePollMs
                        }
                    )
                }
            }
        }
    }

    /** False when the queue could not be read (signed out, expired token, offline). */
    private suspend fun refreshQueue(): Boolean {
        val token = SpotifyTokenStore.getAccessToken()
        if (token == null || SpotifyTokenStore.needsRefresh()) {
            Log.d(TAG, "Queue skipped: token=${token != null} age=${SpotifyTokenStore.ageMs()}")
            return false
        }
        val response = runCatching {
            withContext(Dispatchers.IO) { SpotifyWebApiClient.api.getQueue(SpotifyWebApiClient.authHeader(token)) }
        }.getOrNull()
        if (response?.code() == 401) {
            SpotifyTokenStore.invalidateAccessToken()
            return false
        }
        if (response?.isSuccessful != true) {
            Log.w(TAG, "Queue lookup failed: ${response?.code()}")
            return false
        }
        _nextTrack.value = response.body()?.queue?.firstOrNull()?.takeIf { it.id.isNotBlank() }
        Log.i(TAG, "Next up: ${_nextTrack.value?.name}")
        return true
    }

    /**
     * The phone's Spotify can't control another Connect device's playback, so while one
     * plays, controls go through the Web API; then poll soon to pick up the result.
     */
    private fun webControl(call: suspend (com.example.spotifylyricsproxy.spotify.webapi.SpotifyWebApi, String) -> retrofit2.Response<Unit>) {
        val token = SpotifyTokenStore.getAccessToken() ?: return
        if (SpotifyTokenStore.needsRefresh()) return
        repositoryScope.launch {
            val resp = runCatching {
                withContext(Dispatchers.IO) { call(SpotifyWebApiClient.api, SpotifyWebApiClient.authHeader(token)) }
            }.getOrNull()
            if (resp?.code() == 401) {
                SpotifyTokenStore.invalidateAccessToken()
                return@launch
            }
            if (resp?.isSuccessful != true) Log.w(TAG, "Web API playback control failed: ${resp?.code()}")
            delay(600)
            pollOtherDevice()
        }
    }

    private suspend fun pollOtherDevice() {
        val token = SpotifyTokenStore.getAccessToken() ?: return
        val response = runCatching {
            withContext(Dispatchers.IO) { SpotifyWebApiClient.api.getPlayer(SpotifyWebApiClient.authHeader(token)) }
        }.getOrNull() ?: return
        if (response.code() == 401) {
            SpotifyTokenStore.invalidateAccessToken()
            return
        }
        if (!response.isSuccessful) return
        val state = response.body()
        val item = state?.item
        if (state != null && state.isPlaying && item != null && item.id.isNotBlank()) {
            idlePollMs = IDLE_POLL_MS
            val here = isThisDevice(state.device, item.id)
            Log.i(TAG, "Web player: device='${state.device?.name}' type=${state.device?.type} id=${state.device?.id} thisDevice=$here local=$localDeviceNames")
            // Track change in flight: decide on a later poll.
            if (here == null) return
            // Playing on this device: App Remote reports it directly.
            if (here == true) {
                otherDevicePlaying = false
                if (playingElsewhere) {
                    playingElsewhere = false
                    refreshState()
                }
                return
            }
            if (!com.example.spotifylyricsproxy.core.AppSettings.followOtherDevices.value) {
                playingElsewhere = true
                if (!_currentTrack.value.isPaused) _currentTrack.value = _currentTrack.value.copy(isPaused = true)
                return
            }
            playingElsewhere = false
            otherDevicePlaying = true
            watchdogJob?.cancel()
            _playbackOptions.value = _playbackOptions.value.copy(
                isShuffling = state.shuffleState,
                repeatMode = when (state.repeatState) {
                    "track" -> RepeatMode.TRACK
                    "context" -> RepeatMode.CONTEXT
                    else -> RepeatMode.OFF
                }
            )
            val changed = item.id != _currentTrack.value.trackId
            _currentTrack.value = SpotifyTrackInfo(
                trackId = item.id,
                trackUri = item.uri,
                title = item.name,
                artist = item.artists.firstOrNull()?.name ?: "",
                album = item.album?.name ?: "",
                durationMs = item.durationMs,
                playbackPositionMs = state.progressMs ?: 0L,
                isPaused = false
            )
            if (changed) {
                lastImageUri = ""
                val directUrl = item.album?.images
                    ?.filter { it.url.isNotBlank() }
                    ?.maxByOrNull { it.width ?: 0 }
                    ?.url
                loadAlbumArt(item.id, null, directImageUrl = directUrl)
            }
        } else if (!otherDevicePlaying) {
            // Stopped elsewhere: the phone's own events count again.
            if (playingElsewhere) {
                playingElsewhere = false
                refreshState()
            }
            idlePollMs = (idlePollMs * 2).coerceAtMost(IDLE_POLL_MAX_MS)
        } else {
            otherDevicePlaying = false
            if (state == null || isThisDevice(state.device, state.item?.id) != false) {
                refreshState()
            } else {
                _currentTrack.value = _currentTrack.value.copy(
                    isPaused = true,
                    playbackPositionMs = state.progressMs ?: _currentTrack.value.playbackPositionMs
                )
            }
        }
    }

    /** Names Spotify may list this device under (the system device name, or the model). */
    private val localDeviceNames: Set<String> by lazy {
        setOfNotNull(
            runCatching { android.provider.Settings.Global.getString(appContext.contentResolver, "device_name") }.getOrNull(),
            android.os.Build.MODEL
        ).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    }

    /**
     * This phone's Spotify Connect device id, learned the first time a poll is sure the
     * playback is here. Spotify's device name often matches neither the system name nor the
     * model, so without it every check falls back to comparing tracks.
     */
    @Volatile private var ownDeviceId: String = ""

    /**
     * Null while unsure: right after a track change the Web API and App Remote briefly report
     * different tracks. Deciding "elsewhere" then latched [otherDevicePlaying], after which
     * the phone's own events were ignored and the player stayed on the old track.
     */
    private fun isThisDevice(device: com.example.spotifylyricsproxy.spotify.webapi.SpotifyDevice?, itemId: String?): Boolean? {
        if (device == null) return false
        if (ownDeviceId.isNotEmpty() && device.id.isNotEmpty()) return device.id == ownDeviceId
        val ownType = if (appContext.resources.configuration.smallestScreenWidthDp >= 600) "Tablet" else "Smartphone"
        val local = _currentTrack.value
        val here = when {
            device.name.trim().lowercase() in localDeviceNames -> true
            !device.type.equals(ownType, ignoreCase = true) -> false
            local.isPaused || otherDevicePlaying || itemId == null -> false
            local.trackId == itemId -> true
            else -> null
        }
        if (here == true && device.id.isNotEmpty()) {
            ownDeviceId = device.id
            Log.i(TAG, "This device is Spotify device ${device.id} ('${device.name}')")
        }
        return here
    }

    fun authorize(activity: Activity) {
        val request = AuthorizationRequest.Builder(
            clientId,
            AuthorizationResponse.Type.TOKEN,
            redirectUri
        )
            .setScopes(arrayOf("app-remote-control"))
            .build()

        AuthorizationClient.openLoginActivity(activity, AUTH_REQUEST_CODE, request)
    }

    fun handleAuthResponse(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != AUTH_REQUEST_CODE) return false

        val response = AuthorizationClient.getResponse(resultCode, data)
        when (response.type) {
            AuthorizationResponse.Type.TOKEN -> {
                Log.i(TAG, "Auth successful, token received")
                tryConnect()
                return true
            }

            AuthorizationResponse.Type.ERROR -> {
                Log.e(TAG, "Auth error: ${response.error}")
                _connectionState.value = SpotifyConnectionState.Error(
                    response.error ?: appContext.getString(R.string.error_auth_required)
                )
                return true
            }

            else -> {
                _connectionState.value = SpotifyConnectionState.Disconnected
                return true
            }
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
                if (otherDevicePlaying) {
                    return@collect
                }
                if (playingElsewhere && !track.isPaused) return@collect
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
                if (!otherDevicePlaying &&
                    !playingElsewhere &&
                    _connectionState.value !is SpotifyConnectionState.Connected &&
                    tid.isNotBlank() &&
                    systemTrackSource.currentTrack.value.trackId == tid
                ) {
                    if (art != null) {
                        if (tid == artTrackId && _albumArt.value != null) return@collect
                        artTrackId = tid
                        _albumArt.value = art
                        launch {
                            val better = withContext(Dispatchers.IO) { albumArtCache.get(tid) }
                                ?: fetchHighResAlbumArt(tid)?.let {
                                    withContext(Dispatchers.IO) { albumArtCache.put(tid, it) }
                                }
                            if (better != null &&
                                !otherDevicePlaying &&
                                !playingElsewhere &&
                                _currentTrack.value.trackId == tid &&
                                _connectionState.value !is SpotifyConnectionState.Connected
                            ) {
                                _albumArt.value = better
                            }
                        }
                    } else {
                        val cached = withContext(Dispatchers.IO) { albumArtCache.get(tid) }
                        if (!otherDevicePlaying &&
                            !playingElsewhere &&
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
                if (otherDevicePlaying) {
                    return@setEventCallback
                }
                if (playingElsewhere && !playerState.isPaused) return@setEventCallback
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

    /**
     * ColorOS freezes a paused Spotify about 20 s later, and App Remote calls to a frozen
     * Spotify are silently dropped, so the media card's play did nothing until our app was
     * opened. A transport control sent to Spotify's own MediaSession thaws it (checked
     * on-device), so play and skips go there first while it exists.
     */
    fun play() {
        if (otherDevicePlaying) {
            webControl { api, auth -> api.resume(auth) }
        } else if (systemTrackSource.play() == null) {
            spotifyAppRemote?.playerApi?.resume()
        }
    }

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

    fun pause() {
        if (otherDevicePlaying) {
            webControl { api, auth -> api.pause(auth) }
        } else if (spotifyAppRemote != null) {
            spotifyAppRemote?.playerApi?.pause()
        } else {
            systemTrackSource.pause()
        }
    }

    fun skipNext() {
        if (otherDevicePlaying) {
            webControl { api, auth -> api.next(auth) }
        } else if (systemTrackSource.skipNext() == null) {
            spotifyAppRemote?.playerApi?.skipNext()
        }
    }

    fun skipPrevious() {
        if (otherDevicePlaying) {
            webControl { api, auth -> api.previous(auth) }
        } else if (systemTrackSource.skipPrevious() == null) {
            spotifyAppRemote?.playerApi?.skipPrevious()
        }
    }

    fun seekTo(positionMs: Long) {
        if (otherDevicePlaying) {
            _currentTrack.value = _currentTrack.value.copy(playbackPositionMs = positionMs)
            webControl { api, auth -> api.seek(auth, positionMs) }
        } else if (spotifyAppRemote != null) {
            spotifyAppRemote?.playerApi?.seekTo(positionMs)
        } else {
            systemTrackSource.seekTo(positionMs)
        }
    }

    fun toggleShuffle() {
        val currentOpts = _playbackOptions.value
        val newShuffling = !currentOpts.isShuffling
        _playbackOptions.value = currentOpts.copy(isShuffling = newShuffling)
        Log.i(TAG, "toggleShuffle → $newShuffling")
        if (otherDevicePlaying) {
            webControl { api, auth -> api.shuffle(auth, newShuffling) }
            repositoryScope.launch { delay(1_500); refreshQueue() }
            return
        }
        repositoryScope.launch { delay(1_500); refreshQueue() }

        spotifyAppRemote?.playerApi?.setShuffle(newShuffling)
            ?.setResultCallback { Log.i(TAG, "Shuffle set to $newShuffling succeeded") }
            ?.setErrorCallback { e ->
                Log.w(TAG, "Shuffle set to $newShuffling failed", e)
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
        if (otherDevicePlaying) {
            val state = when (next) { RepeatMode.TRACK -> "track"; RepeatMode.CONTEXT -> "context"; else -> "off" }
            webControl { api, auth -> api.repeat(auth, state) }
            return
        }

        spotifyAppRemote?.playerApi?.setRepeat(next)
            ?.setResultCallback { Log.i(TAG, "Repeat set to $next succeeded") }
            ?.setErrorCallback { e ->
                Log.w(TAG, "Repeat set to $next failed", e)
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
            val cached = withContext(Dispatchers.IO) { albumArtCache.get(trackId) }
            if (cached != null) {
                if (trackId == _currentTrack.value.trackId) _albumArt.value = cached
                return@launch
            }

            val downloaded = (directImageUrl?.let { downloadBitmap(it) }
                ?: fetchHighResAlbumArt(trackId)
                ?: fetchScdnDirectAlbumArt(imageUri)
                ?: fetchAppRemoteAlbumArt(imageUri))
            val bitmap = downloaded?.let { withContext(Dispatchers.IO) { albumArtCache.put(trackId, it) } }
            if (trackId == _currentTrack.value.trackId) {
                _albumArt.value = bitmap
            }
        }
    }

    private suspend fun downloadBitmap(imageUrl: String): Bitmap? {
        if (imageUrl.isBlank()) return null
        return runCatching {
            withContext(Dispatchers.IO) {
                val request = Request.Builder().url(imageUrl).build()
                imageHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "downloadBitmap: HTTP ${response.code}")
                        return@withContext null
                    }
                    response.body?.byteStream()?.use(BitmapFactory::decodeStream)
                }
            }
        }.onFailure {
            Log.w(TAG, "Unable to download album art", it)
        }.getOrNull()
    }

    private suspend fun fetchScdnDirectAlbumArt(imageUri: ImageUri?): Bitmap? {
        val raw = imageUri?.raw?.takeIf { it.isNotBlank() } ?: return null
        val hash = raw.substringAfterLast(":")
        if (hash.isBlank() || hash == raw) return null
        return downloadBitmap("https://i.scdn.co/image/$hash")
    }

    private suspend fun fetchHighResAlbumArt(trackId: String): Bitmap? {
        if (trackId.isBlank()) return null

        val accessToken = SpotifyTokenStore.getAccessToken()
        if (accessToken.isNullOrBlank() || SpotifyTokenStore.needsRefresh()) {
            return null
        }
        val imageUrl = runCatching {
            withContext(Dispatchers.IO) {
                SpotifyWebApiClient.api.getTrack(
                    SpotifyWebApiClient.authHeader(accessToken),
                    trackId
                )
            }?.album?.images
                ?.filter { it.url.isNotBlank() }
                ?.maxByOrNull { it.width ?: 0 }
                ?.url
        }.onFailure {
            Log.w(TAG, "Unable to query Spotify Web API album art", it)
        }.getOrNull() ?: return null

        return downloadBitmap(imageUrl)
    }

    private suspend fun fetchAppRemoteAlbumArt(imageUri: ImageUri?): Bitmap? {
        if (imageUri == null) return null
        return withTimeoutOrNull(ART_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val call = spotifyAppRemote?.imagesApi?.getImage(imageUri, albumArtDimension)
                if (call == null) {
                    if (continuation.isActive) continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                continuation.invokeOnCancellation { runCatching { call.cancel() } }
                call.setResultCallback { bitmap ->
                    if (continuation.isActive) continuation.resume(bitmap)
                }.setErrorCallback { error ->
                    Log.w(TAG, "Unable to fetch App Remote album art", error)
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }
}
