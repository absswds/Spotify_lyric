package com.example.spotifylyricsproxy.ui.playback

import android.app.Activity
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
import com.example.spotifylyricsproxy.lyrics.TranslationService
import com.example.spotifylyricsproxy.notification.LyricsForegroundService
import com.example.spotifylyricsproxy.ui.theme.TranslationPrefs
import com.example.spotifylyricsproxy.SpotifyAuthHolder
import com.example.spotifylyricsproxy.util.ConnectivityObserver
import com.example.spotifylyricsproxy.util.MeteredState
import com.example.spotifylyricsproxy.playback.clock.PlaybackClock
import com.example.spotifylyricsproxy.spotify.remote.PlaybackOptions
import com.example.spotifylyricsproxy.spotify.remote.SpotifyConnectionState
import com.example.spotifylyricsproxy.spotify.remote.SpotifyRemoteRepository
import com.example.spotifylyricsproxy.spotify.remote.SpotifyTrackInfo
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PlaybackViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "PlaybackVM"
        /** Quiet reconnect interval while Spotify is not running. */
        private const val BACKGROUND_RETRY_MS = 5_000L
    }

    private val clientId = com.example.spotifylyricsproxy.BuildConfig.SPOTIFY_CLIENT_ID
    private val redirectUri = "spotifylyricsproxy://callback"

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

    // ---- Translation state ----

    private val translationService = TranslationService(application)

    private val _translatedLine = MutableStateFlow<String?>(null)
    val translatedLine: StateFlow<String?> = _translatedLine.asStateFlow()

    private val _fullTranslation = MutableStateFlow<String?>(null)
    private var translationMap: Map<Long, String> = emptyMap()

    /** True while a machine translation is pending (first use also downloads a language pack). */
    private val _isPreparingTranslation = MutableStateFlow(false)
    val isPreparingTranslation: StateFlow<Boolean> = _isPreparingTranslation.asStateFlow()

    /**
     * Translation shipped with the lyrics (NetEase / TTML), converted for the target.
     * These are Chinese, so they only serve Chinese targets. Instant, no ML model needed.
     */
    private fun shippedTranslation(line: com.example.spotifylyricsproxy.core.model.LrcLine): String? {
        val text = line.translation ?: return null
        return when (_targetTranslationLang.value) {
            "zh" -> convertChineseForm(text, "simplified")
            "zh-TW" -> convertChineseForm(text, "traditional")
            else -> null
        }
    }

    private var translationJob: kotlinx.coroutines.Job? = null
    private var fullTranslationJob: kotlinx.coroutines.Job? = null

    private val _isTranslationEnabled = MutableStateFlow(false)
    val isTranslationEnabled: StateFlow<Boolean> = _isTranslationEnabled.asStateFlow()

    private val _targetTranslationLang = MutableStateFlow(TranslationPrefs.loadTargetLang(application))
    val targetTranslationLang: StateFlow<String> = _targetTranslationLang.asStateFlow()

    private val _detectedLyricsLang = MutableStateFlow<String?>(null)
    val detectedLyricsLang: StateFlow<String?> = _detectedLyricsLang.asStateFlow()

    /** True when the candidate selection dialog should be shown. */
    private val _showCandidatePicker = MutableStateFlow(false)
    val showCandidatePicker: StateFlow<Boolean> = _showCandidatePicker.asStateFlow()

    private var lastFetchedTrackId: String = ""
    private var pendingConnectionOnResume: Boolean = false
    private var connectLaunchJob: Job? = null
    @Volatile private var uiForeground: Boolean = true

    // ---- Mobile data / connectivity ----

    private val _showMobileDataDialog = MutableStateFlow(false)
    val showMobileDataDialog: StateFlow<Boolean> = _showMobileDataDialog.asStateFlow()

    /** Track info saved while the user is being asked about mobile data. */
    private var pendingFetchTrack: SpotifyTrackInfo? = null
    private var currentMeteredState: MeteredState = MeteredState.NONE

    init {
        repository.attach(isService = false)
        repository.setUiForeground(true)
        startClock()
        observeTrackChanges()
        observePlayRequests()
        observeCurrentLineForTranslation()
        observeLyricsForFullTranslation()
        viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow { LyricDisplayPreferences.chineseConvertMode.value }
                .drop(1)
                .collect { onChineseConvertModeChanged() }
        }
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

    /**
     * Watches connection state. If the connection fails (usually Spotify is not running),
     * retries quietly in the background instead of pulling Spotify to the foreground;
     * as soon as the user starts Spotify, lyrics connect on their own. Spotify is only
     * opened when the user taps "Open Spotify" on the connect panel.
     */
    private fun autoReconnectOnFailure() {
        viewModelScope.launch {
            // Wait a moment for the initial connection attempt to resolve
            kotlinx.coroutines.delay(4000)
            while (true) {
                val state = repository.connectionState.value
                if (state is SpotifyConnectionState.Error ||
                    state is SpotifyConnectionState.Disconnected ||
                    state is SpotifyConnectionState.SpotifyNotInstalled ||
                    state is SpotifyConnectionState.SpotifyNotLoggedIn
                ) {
                    android.util.Log.i("PlaybackVM", "autoReconnect: state=$state, retrying in background")
                    // Not running: start Spotify invisibly first; the wake callback reconnects.
                    if (state is SpotifyConnectionState.SpotifyNotInstalled && isSpotifyInstalled()) {
                        repository.wakeSpotifyInBackground()
                    }
                    repository.tryConnect()
                }
                kotlinx.coroutines.delay(BACKGROUND_RETRY_MS)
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

    fun handleAuthResponse(response: AuthorizationResponse) {
        if (response.type != AuthorizationResponse.Type.TOKEN) return
        android.util.Log.i("PlaybackVM", "Auth token received")
        repository.tryConnect()
    }

    fun handleRestoredToken(token: String) {
        android.util.Log.i("PlaybackVM", "Restored token, reconnecting")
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

    fun authorize(activity: Activity) = authorize()

    private fun authorize() = SpotifyAuthHolder.requestAuth()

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
        if (pendingConnectionOnResume) {
            pendingConnectionOnResume = false
            android.util.Log.i("PlaybackVM", "onResume: retrying connection after opening Spotify")
            repository.forceReconnect()
        } else {
            // The Web API token (other-device sync) lasts an hour and can only be
            // renewed from the foreground. Only renew for someone who signed in with the
            // guide's button; never pop the authorization up unasked.
            if (com.example.spotifylyricsproxy.spotify.webapi.SpotifyTokenStore.hasCurrentScopes() &&
                com.example.spotifylyricsproxy.spotify.webapi.SpotifyTokenStore.needsRefresh() &&
                android.os.SystemClock.elapsedRealtime() - lastTokenRequestAt > 10 * 60_000L
            ) {
                lastTokenRequestAt = android.os.SystemClock.elapsedRealtime()
                SpotifyAuthHolder.startAuth?.let { authorize() }
            }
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
        _showMobileDataDialog.value = false
        pendingFetchTrack = null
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
    fun dismissMobileDataDialog() {
        _showMobileDataDialog.value = false
        pendingFetchTrack = null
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

    // ---- Translation ----

    fun setTranslationEnabled(enabled: Boolean) {
        _isTranslationEnabled.value = enabled
        if (enabled) {
            // Sync chineseForm with the current translation target
            syncChineseFormFromTarget(_targetTranslationLang.value)
            // Re-translate the current lyrics with the active target.
            val lines = lyricsRepo.parsedLyrics.value
            if (lines.isNotEmpty()) {
                translationMap = emptyMap()
                translateLyricsInFull(lines)
            }
        } else {
            fullTranslationJob?.cancel()
            translationJob?.cancel()
            translationMap = emptyMap()
            _isPreparingTranslation.value = false
            _translatedLine.value = null
            _detectedLyricsLang.value = null
            _fullTranslation.value = null
            // Reset chinese form to original when translation is off
            LyricDisplayPreferences.setChineseForm("original")
        }
    }

    fun setTranslationTargetLang(lang: String) {
        _targetTranslationLang.value = lang
        TranslationPrefs.saveTargetLang(getApplication(), lang)
        syncChineseFormFromTarget(lang)
        // Re-translate in the new target language.
        if (_isTranslationEnabled.value) {
            translationMap = emptyMap()
            _translatedLine.value = null
            val lines = lyricsRepo.parsedLyrics.value
            if (lines.isNotEmpty()) {
                translateLyricsInFull(lines)
            }
        }
    }

    private fun syncChineseFormFromTarget(lang: String) {
        if (!_isTranslationEnabled.value) return
        // "below" keeps the lyrics as-is; the converted text goes in the translation line.
        if (LyricDisplayPreferences.chineseConvertMode.value == "below") {
            LyricDisplayPreferences.setChineseForm("original")
            return
        }
        when (lang) {
            "zh-TW" -> LyricDisplayPreferences.setChineseForm("traditional")
            "zh" -> LyricDisplayPreferences.setChineseForm("simplified")
            else -> LyricDisplayPreferences.setChineseForm("original")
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

    private fun observeCurrentLineForTranslation() {
        viewModelScope.launch {
            lyricsRepo.currentLine.collect { line ->
                if (line == null || !_isTranslationEnabled.value) {
                    _translatedLine.value = null
                    return@collect
                }
                shippedTranslation(line)?.let {
                    _translatedLine.value = it
                    return@collect
                }
                val tlyricText = translationMap[line.startMs]
                if (tlyricText != null) {
                    _translatedLine.value = tlyricText
                    return@collect
                }
                // Full translation covers every line; only fall back to per-line
                // translation when the full pass is not running or failed.
                if (fullTranslationJob?.isActive == true) {
                    _translatedLine.value = null
                    return@collect
                }
                translationJob?.cancel()
                _translatedLine.value = null
                translateCurrentLine(line.text)
            }
        }
    }

    /** Translate the entire lyrics block in one call so context is preserved. */
    private fun observeLyricsForFullTranslation() {
        viewModelScope.launch {
            lyricsRepo.parsedLyrics.collect { lines ->
                if (lines.isNotEmpty() && _isTranslationEnabled.value) {
                    translateLyricsInFull(lines)
                }
            }
        }
    }

    /**
     * Whether a translation pass is meaningful for [detected] -> [target].
     * zh -> zh-TW still needs work (simplified -> traditional conversion),
     * but nothing to do when the lyrics are already traditional.
     */
    private fun needsTranslation(detected: String, target: String): Boolean {
        val d = translationService.normalizeLang(detected)
        val t = translationService.normalizeLang(target)
        if (d != t) return true
        val tradTarget = target == "zh-TW" || target == "zh-Hant" || target == "zh-HK"
        val detectedAlreadyTrad =
            detected == "zh-TW" || detected == "zh-Hant" || detected == "zh-HK"
        return tradTarget && !detectedAlreadyTrad
    }

    /**
     * Language ID only says "zh", never which script, so Chinese lyrics with a
     * Chinese target skip the translator and are converted by script instead.
     */
    private fun isChineseToChinese(detected: String, target: String): Boolean =
        translationService.normalizeLang(detected) == "zh" && (target == "zh" || target == "zh-TW")

    private fun applyChineseConversion(
        lines: List<com.example.spotifylyricsproxy.core.model.LrcLine>,
        target: String
    ) {
        val form = if (target == "zh-TW") "traditional" else "simplified"
        _fullTranslation.value = null
        if (LyricDisplayPreferences.chineseConvertMode.value == "below") {
            LyricDisplayPreferences.setChineseForm("original")
            translationMap = lines.mapNotNull { l ->
                val converted = convertChineseForm(l.text, form)
                if (converted != l.text) l.startMs to converted else null
            }.toMap()
            _translatedLine.value = lyricsRepo.currentLine.value?.let { translationMap[it.startMs] }
        } else {
            LyricDisplayPreferences.setChineseForm(form)
            translationMap = emptyMap()
            _translatedLine.value = null
        }
    }

    /** Re-apply after the user switches between "replace" and "below". */
    private fun onChineseConvertModeChanged() {
        syncChineseFormFromTarget(_targetTranslationLang.value)
        val lines = lyricsRepo.parsedLyrics.value
        if (_isTranslationEnabled.value && lines.isNotEmpty()) translateLyricsInFull(lines)
    }

    /** Translate all lines together (better context than line-by-line). */
    private fun translateLyricsInFull(lines: List<com.example.spotifylyricsproxy.core.model.LrcLine>) {
        fullTranslationJob?.cancel()
        // Lyrics that ship their own translation need no model at all.
        val textLines = lines.filter { it.text.isNotBlank() }
        if (textLines.isNotEmpty() && textLines.all { shippedTranslation(it) != null }) {
            _isPreparingTranslation.value = false
            _translatedLine.value = lyricsRepo.currentLine.value?.let { shippedTranslation(it) }
            return
        }
        fullTranslationJob = viewModelScope.launch {
            _isPreparingTranslation.value = true
            val self = coroutineContext[kotlinx.coroutines.Job]
            try {
                translateLyricsInFullInner(lines)
            } finally {
                // A replacement job may already be running; only the current one clears the flag.
                if (fullTranslationJob === self) _isPreparingTranslation.value = false
            }
        }
    }

    private suspend fun translateLyricsInFullInner(lines: List<com.example.spotifylyricsproxy.core.model.LrcLine>) {
        run {
            val target = _targetTranslationLang.value
            val fullText = lines.joinToString("\n") { it.text }
            if (fullText.isBlank()) return@run
            try {
                val detected = translationService.detectLanguage(fullText)
                _detectedLyricsLang.value = detected
                if (detected != null && isChineseToChinese(detected, target)) {
                    applyChineseConversion(lines, target)
                    return@run
                }
                if (detected == null || !needsTranslation(detected, target)) {
                    // Same language — no translation needed.
                    _fullTranslation.value = null
                    _translatedLine.value = null
                    return@run
                }
                val translated = translationService.translate(fullText, detected, target)
                if (translated == null) {
                    _fullTranslation.value = null
                    _translatedLine.value = null
                    return@run
                }
                val translatedLines = translated.split("\n")
                if (translatedLines.size == lines.size) {
                    translationMap = lines.indices.associate { i -> lines[i].startMs to translatedLines[i] }
                    _fullTranslation.value = translated
                    val cur = lyricsRepo.currentLine.value
                    _translatedLine.value = cur?.let { translationMap[it.startMs] }
                    Log.i(TAG, "Full translation done: ${lines.size} lines -> $target")
                } else {
                    // Line count mismatch (translator merged/split lines): fall back per-line.
                    Log.w(TAG, "Full translation line mismatch (${translatedLines.size} vs ${lines.size}), falling back per-line")
                    _fullTranslation.value = null
                    translationMap = emptyMap()
                    val cur = lyricsRepo.currentLine.value
                    if (cur != null) translateCurrentLine(cur.text)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Full translation failed", e)
                _fullTranslation.value = null
                _translatedLine.value = null
            }
        }
    }

    /** Translate a single line of lyrics on the IO dispatcher. */
    private fun translateCurrentLine(text: String) {
        translationJob = viewModelScope.launch {
            val target = _targetTranslationLang.value
            try {
                val detected = translationService.detectLanguage(text)
                _detectedLyricsLang.value = detected
                if (detected == null || isChineseToChinese(detected, target) || !needsTranslation(detected, target)) {
                    _translatedLine.value = null
                    return@launch
                }
                val translated = translationService.translate(text, detected, target)
                _translatedLine.value = translated
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _translatedLine.value = null
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        repository.detach(isService = false)
        translationService.onCleared()
    }
}
