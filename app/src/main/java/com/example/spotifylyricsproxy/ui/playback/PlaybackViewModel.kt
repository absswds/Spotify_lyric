package com.example.spotifylyricsproxy.ui.playback

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.database.AppDatabase
import com.example.spotifylyricsproxy.lyrics.LyricStatus
import com.example.spotifylyricsproxy.lyrics.LyricsRepository
import com.example.spotifylyricsproxy.notification.LyricsForegroundService
import com.example.spotifylyricsproxy.spotify.auth.SpotifyAuth
import com.example.spotifylyricsproxy.spotify.auth.TokenResult
import com.example.spotifylyricsproxy.util.ConnectivityObserver
import com.example.spotifylyricsproxy.util.MeteredState
import com.example.spotifylyricsproxy.playback.clock.PlaybackClock
import com.example.spotifylyricsproxy.spotify.remote.PlaybackOptions
import com.example.spotifylyricsproxy.spotify.remote.SpotifyConnectionState
import com.example.spotifylyricsproxy.spotify.remote.SpotifyRemoteRepository
import com.example.spotifylyricsproxy.spotify.remote.SpotifyTrackInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PlaybackViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "PlaybackVM"
        /** Quiet reconnect interval while Spotify is not running. */
        private const val RETRY_MIN_MS = 5_000L
        private const val RETRY_MAX_MS = 60_000L
    }

    private val clientId = com.example.spotifylyricsproxy.BuildConfig.SPOTIFY_CLIENT_ID
    private val redirectUri = SpotifyAuth.REDIRECT_URI

    private val repository = SpotifyRemoteRepository.getInstance(application, clientId, redirectUri)
    private val db = AppDatabase.getInstance(application)
    private val lyricsRepo = LyricsRepository.getInstance(db)
    private val clock = PlaybackClock()

    /** Continuous playback position, read every frame by the lyric sweep (not the 300 ms tick). */
    fun livePositionMs(): Long = clock.estimatedPositionMs()

    private val _estimatedPositionMs = MutableStateFlow(0L)
    val estimatedPositionMs: StateFlow<Long> = _estimatedPositionMs.asStateFlow()

    /** Following another Spotify Connect device through the Web API. */
    val nextTrack: StateFlow<com.example.spotifylyricsproxy.spotify.webapi.SpotifyTrack?>
        get() = repository.nextTrack

    val otherDevicePlaying: StateFlow<Boolean>
        get() = repository.otherDevicePlayingFlow

    val connectionState: StateFlow<SpotifyConnectionState>
        get() = repository.connectionState

    val playbackOptions: StateFlow<PlaybackOptions>
        get() = repository.playbackOptions

    val currentTrack: StateFlow<SpotifyTrackInfo>
        get() = repository.currentTrack

    val albumArt: StateFlow<Bitmap?>
        get() = repository.albumArt

    val currentLyricLine: StateFlow<LrcLine?>
        get() = lyricsRepo.currentLine

    val activeLineIndices: StateFlow<Set<Int>>
        get() = lyricsRepo.activeLineIndices

    val parsedLyrics: StateFlow<List<LrcLine>>
        get() = lyricsRepo.parsedLyrics

    val lyricStatus: StateFlow<LyricStatus>
        get() = lyricsRepo.lyricStatus

    val candidates: StateFlow<List<LyricCandidate>>
        get() = lyricsRepo.candidates

    val currentOffsetMs: StateFlow<Long>
        get() = lyricsRepo.currentOffsetMs

    val lyricSource: StateFlow<String>
        get() = lyricsRepo.lyricSource

    // ---- Translation ----

    private val translator by lazy {
        LyricsTranslator(
            application, viewModelScope, lyricsRepo.parsedLyrics, lyricsRepo.currentLine,
            isOnline = { currentMeteredState != MeteredState.NONE }
        )
    }
    val translatedLine: StateFlow<String?> get() = translator.translatedLine
    val lineTranslations: StateFlow<Map<Int, String>> get() = translator.lineTranslations
    val pendingTranslationIndices: StateFlow<Set<Int>> get() = translator.pendingTranslationIndices
    val isPreparingTranslation: StateFlow<Boolean> get() = translator.isPreparingTranslation
    val isTranslationEnabled: StateFlow<Boolean> get() = translator.isTranslationEnabled
    val targetTranslationLang: StateFlow<String> get() = translator.targetTranslationLang
    val detectedLyricsLang: StateFlow<String?> get() = translator.detectedLyricsLang

    fun setTranslationEnabled(enabled: Boolean) = translator.setEnabled(enabled)
    fun setTranslationTargetLang(lang: String) = translator.setTargetLang(lang)

    /** True when the candidate selection dialog should be shown. */
    private val _showCandidatePicker = MutableStateFlow(false)
    val showCandidatePicker: StateFlow<Boolean> = _showCandidatePicker.asStateFlow()

    private var lastFetchedTrackId: String = ""
    private var pendingConnectionOnResume: Boolean = false
    private var connectLaunchJob: Job? = null
    @Volatile private var uiForeground: Boolean = true

    // ---- Mobile data / connectivity ----

    private var currentMeteredState: MeteredState = MeteredState.NONE

    init {
        repository.attach(isService = false)
        repository.setUiForeground(true)
        startClock()
        observeTrackChanges()
        observePlayRequests()
        translator // starts following the lyrics
        autoReconnectOnFailure()
        viewModelScope.launch {
            ConnectivityObserver.observe(getApplication()).collect { state ->
                currentMeteredState = state
                LyricsForegroundService.setMeteredState(state)
            }
        }
        // Auto-fetch on startup if the foreground service hasn't loaded lyrics yet:
        // check cache first via fetchLyrics and honor mobile-data policy.
        viewModelScope.launch {
            delay(2000)
            val track: SpotifyTrackInfo = repository.currentTrack.first { t ->
                t.trackId.isNotBlank() && t.title.isNotBlank()
            }
            if (lyricsRepo.parsedLyrics.value.isEmpty() && lyricsRepo.lyricStatus.value is LyricStatus.Idle) {
                val state = currentMeteredState
                val allowOnline = state == MeteredState.UNMETERED ||
                    (state == MeteredState.METERED && LyricDisplayPreferences.effectiveMobileDataChoice() == "allow")
                Log.i(TAG, "Auto-fetch triggered for '${track.title}' (${track.trackId.take(8)}) allowOnline=$allowOnline")
                lyricsRepo.fetchLyrics(
                    trackId = track.trackId,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    durationMs = track.durationMs,
                    forceOnline = false,
                    allowOnline = allowOnline
                )
            }
        }
    }

    private var reconnectJob: Job? = null

    /**
     * Watches connection state. If the connection fails (usually Spotify is not running),
     * retries quietly instead of pulling Spotify to the foreground; as soon as the user
     * starts Spotify, lyrics connect on their own. Retries only while the app is on screen
     * or the lyrics notification is up, less and less often. Spotify is only opened when
     * the user taps "Open Spotify" on the connect panel.
     */
    private fun autoReconnectOnFailure() {
        reconnectJob?.cancel()
        reconnectJob = viewModelScope.launch {
            // Wait a moment for the initial connection attempt to resolve
            kotlinx.coroutines.delay(4000)
            var pause = RETRY_MIN_MS
            while (true) {
                val state = repository.connectionState.value
                val failed = state is SpotifyConnectionState.Error ||
                    state is SpotifyConnectionState.Disconnected ||
                    state is SpotifyConnectionState.SpotifyNotInstalled ||
                    state is SpotifyConnectionState.SpotifyNotLoggedIn
                if (state is SpotifyConnectionState.Connected) pause = RETRY_MIN_MS
                if (failed && (uiForeground || LyricsForegroundService.isRunning)) {
                    android.util.Log.i("PlaybackVM", "autoReconnect: state=$state, retrying")
                    // Not running: start Spotify invisibly first; the wake callback reconnects.
                    if (state is SpotifyConnectionState.SpotifyNotInstalled && isSpotifyInstalled()) {
                        repository.wakeSpotifyInBackground()
                    }
                    repository.tryConnect()
                    kotlinx.coroutines.delay(pause)
                    pause = (pause * 2).coerceAtMost(RETRY_MAX_MS)
                } else {
                    kotlinx.coroutines.delay(RETRY_MIN_MS)
                }
            }
        }
    }

    private fun observePlayRequests() {
        viewModelScope.launch {
            PlayRequestHolder.request.collect { req ->
                if (req != null && req.uri.isNotBlank()) {
                    if (req.contextTrackIndex >= 0) {
                        // Play context (playlist/album) starting at this track.
                        // Pass the specific track URI for reliable playback.
                        repository.playContext(req.uri, req.contextTrackIndex, req.trackUri)
                    } else {
                        repository.playUri(req.uri)
                    }
                    PlayRequestHolder.consume()
                }
            }
        }
    }

    fun onSignedIn() {
        repository.tryConnect()
    }

    private fun startClock() {
        viewModelScope.launch {
            launch {
                repository.currentTrack.collect { track ->
                    if (track.trackId.isNotEmpty()) {
                        clock.update(
                            positionMs = track.playbackPositionMs,
                            paused = track.isPaused,
                            duration = track.durationMs
                        )
                    }
                }
            }
            launch {
                clock.tick(300).collect { pos ->
                    _estimatedPositionMs.value = pos
                    // Do NOT call lyricsRepo.updatePosition() here.
                    // The LyricsForegroundService owns the single source of truth for
                    // position tracking and lyric sync. Having two independent clocks
                    // (one in the VM, one in the service) both calling updatePosition()
                    // causes the currentLine to twitch when the app returns from background
                    // — the VM's fresh clock and the service's drifted clock fight over
                    // which position to use.
                }
            }
        }
    }

    private fun observeTrackChanges() {
        viewModelScope.launch {
            repository.currentTrack.collect { track ->
                Log.d(TAG, "observeTrackChanges: trackId=${track.trackId}, lastFetched=$lastFetchedTrackId, isEmpty=${track.trackId.isEmpty()}")
                if (track.trackId.isNotEmpty() && track.trackId != lastFetchedTrackId) {
                    Log.i(TAG, "Track changed → fetching lyrics for ${track.title}")
                    LyricsForegroundService.start(getApplication())
                    lastFetchedTrackId = track.trackId

                    // Lyrics fetching is handled entirely by the foreground service.
                    // The ViewModel starts the service above and reads the shared
                    // LyricsRepository singleton for display. Do NOT call
                    // lyricsRepo.fetchLyrics() here — that would race with the
                    // service and can overwrite successfully-loaded lyrics with
                    // a failed search result from a different source order.
                }
            }
        }
    }

    private var lastTokenRequestAt = -10 * 60_000L

    private fun authorize() = SpotifyAuth.requestLogin()

    /**
     * The Web API token (other-device sync) lasts an hour and is renewed silently. Only when
     * that is impossible, and only for someone who had signed in, ask again, rarely.
     */
    private fun renewSignInIfNeeded() {
        if (!SpotifyAuth.session.hasAuthorizedBefore()) return
        viewModelScope.launch {
            if (SpotifyAuth.session.token() != TokenResult.NeedsLogin || !uiForeground) return@launch
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastTokenRequestAt > 10 * 60_000L && SpotifyAuth.loginLauncher != null) {
                lastTokenRequestAt = now
                authorize()
            }
        }
    }

    fun disconnect() {
        LyricsForegroundService.stop(getApplication())
        repository.disconnect()
        lyricsRepo.reset()
        lastFetchedTrackId = ""
    }

    fun connect() {
        // Spotify asks for its own authorization first (shown as "authorization required"):
        // reconnecting cannot fix that, the auth flow can.
        val state = repository.connectionState.value
        if (state is SpotifyConnectionState.Error &&
            state.message == getApplication<Application>().getString(com.example.spotifylyricsproxy.R.string.error_auth_required)
        ) {
            authorize()
            return
        }
        android.util.Log.i("PlaybackVM", "connect() called — force reconnecting")
        // Try a fresh connection. If Spotify isn't running, the SDK will
        // call onFailure quickly; we also auto-launch Spotify so the user
        // doesn't have to do it manually.
        pendingConnectionOnResume = true
        repository.forceReconnect()
        connectLaunchJob?.cancel()
        connectLaunchJob = viewModelScope.launch {
            kotlinx.coroutines.delay(3000)
            if (!uiForeground) return@launch
            val state = repository.connectionState.value
            if (state is SpotifyConnectionState.Disconnected ||
                state is SpotifyConnectionState.Error ||
                state is SpotifyConnectionState.SpotifyNotInstalled ||
                state is SpotifyConnectionState.SpotifyNotLoggedIn
            ) {
                android.util.Log.i("PlaybackVM", "connect() timed out (state=$state), launching Spotify")
                openSpotifyAndConnect()
            }
        }
    }

    private fun isSpotifyInstalled(): Boolean =
        getApplication<Application>().packageManager.getLaunchIntentForPackage("com.spotify.music") != null

    fun openSpotifyAndConnect() {
        val app = getApplication<Application>()
        val launchIntent = app.packageManager.getLaunchIntentForPackage("com.spotify.music")
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            app.startActivity(launchIntent)
            pendingConnectionOnResume = true
            android.util.Log.i("PlaybackVM", "Launched Spotify, will retry connection on resume")
        }
        // Don't try connecting now — when the user returns from Spotify,
        // onResume() will pick up the pending flag and attempt a fresh connection.
    }

    /** Called from MainActivity.onResume — gentle auto-reconnect when returning
     *  to foreground (e.g. after opening Spotify). */
    private var pausedAt = 0L

    fun onPause() {
        uiForeground = false
        repository.setUiForeground(false)
        pausedAt = android.os.SystemClock.elapsedRealtime()
    }

    fun onResume() {
        uiForeground = true
        repository.setUiForeground(true)
        // Back on screen: retry quickly again.
        autoReconnectOnFailure()
        if (pendingConnectionOnResume) {
            pendingConnectionOnResume = false
            android.util.Log.i("PlaybackVM", "onResume: retrying connection after opening Spotify")
            repository.forceReconnect()
        } else {
            renewSignInIfNeeded()
            val away = pausedAt != 0L && android.os.SystemClock.elapsedRealtime() - pausedAt > 60_000L
            repository.refreshState(hard = away)
            // Not only when connected: the service keeps its own connection and may need the nudge.
            LyricsForegroundService.start(getApplication())
        }
    }

    fun togglePlayPause() {
        if (repository.currentTrack.value.isPaused) {
            repository.play()
        } else {
            repository.pause()
        }
    }

    fun skipNext() {
        repository.skipNext()
    }

    fun skipPrevious() {
        repository.skipPrevious()
    }

    fun seekTo(positionMs: Long) {
        repository.seekTo(positionMs)
        clock.update(
            positionMs = positionMs,
            paused = repository.currentTrack.value.isPaused,
            duration = repository.currentTrack.value.durationMs
        )
        _estimatedPositionMs.value = positionMs
        lyricsRepo.updatePosition(positionMs)
    }

    // ---- Playback mode controls ----

    fun toggleShuffle() {
        repository.toggleShuffle()
    }

    fun cycleRepeat() {
        repository.cycleRepeat()
    }

    // ---- Offset controls ----

    fun adjustOffset(deltaMs: Long) {
        viewModelScope.launch {
            lyricsRepo.adjustOffset(deltaMs)
        }
    }

    fun resetOffset() {
        viewModelScope.launch {
            lyricsRepo.setOffsetMs(0)
        }
    }

    // ---- Manual re-match ----

    /** Trigger a fresh search and show the candidate picker if multiple candidates found. */
    fun reSearchLyrics() {
        val track = repository.currentTrack.value
        viewModelScope.launch {
            lyricsRepo.reSearch(
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs
            )
            // Always show the picker when there are multiple candidates.
            // The user explicitly asked to re-search — they want to see all options.
            val count = lyricsRepo.candidates.value.size
            if (count > 1) {
                _showCandidatePicker.value = true
            }
        }
    }

    /** Dismiss the candidate picker without selecting. */
    fun dismissCandidatePicker() {
        _showCandidatePicker.value = false
    }

    // ---- Mobile data confirmation ----

    /** Candidates for the correction screen while good lyrics are already showing. */
    fun loadCandidatesIfNeeded() {
        if (lyricsRepo.candidates.value.isNotEmpty()) return
        val track = repository.currentTrack.value
        viewModelScope.launch {
            lyricsRepo.loadCandidates(track.title, track.artist, track.album, track.durationMs)
        }
    }

    /** User confirmed: fetch lyrics online even on mobile data. */
    fun confirmMobileDataFetch() {
        val t = repository.currentTrack.value
        if (t.trackId.isBlank()) return
        viewModelScope.launch {
            lyricsRepo.fetchLyrics(
                trackId = t.trackId, title = t.title, artist = t.artist,
                album = t.album, durationMs = t.durationMs, forceOnline = true
            )
        }
    }

    /** User declined mobile data — try cache only. */
    fun declineMobileDataFetch() {
        val t = repository.currentTrack.value
        if (t.trackId.isBlank()) return
        viewModelScope.launch {
            lyricsRepo.fetchLyrics(
                trackId = t.trackId, title = t.title, artist = t.artist,
                album = t.album, durationMs = t.durationMs, forceOnline = false, allowOnline = false
            )
        }
    }

    /** Select a candidate by index and apply it. */
    fun selectCandidate(index: Int) {
        viewModelScope.launch {
            lyricsRepo.selectCandidate(index)
            _showCandidatePicker.value = false
            // When user manually selects a different source, reset chinese form
            // to original so the new lyrics are shown as-is from the source.
            LyricDisplayPreferences.setChineseForm("original")
        }
    }

    /** Show candidate picker for manual selection. */
    fun showCandidateSelection() {
        _showCandidatePicker.value = true
    }

    // ---- Blacklist ----

    /** Mark current match as wrong and blacklist it. */
    fun rejectCurrentMatch() {
        viewModelScope.launch {
            lyricsRepo.rejectCurrentMatch("User rejected manually")
        }
    }

    // ---- Manual Lyrics Import ----

    /** Import manually provided LRC text for the current track. */
    fun importManualLyrics(lrcText: String) {
        val track = currentTrack.value
        viewModelScope.launch {
            lyricsRepo.saveManualLyrics(
                trackId = track.trackId,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
                lrcText = lrcText
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        repository.detach(isService = false)
        translator.release()
    }
}
