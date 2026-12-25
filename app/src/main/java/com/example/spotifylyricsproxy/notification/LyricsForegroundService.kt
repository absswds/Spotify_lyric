package com.example.spotifylyricsproxy.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.example.spotifylyricsproxy.BuildConfig
import com.example.spotifylyricsproxy.MainActivity
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.database.AppDatabase
import com.example.spotifylyricsproxy.lyrics.LyricStatus
import com.example.spotifylyricsproxy.lyrics.LyricsRepository
import com.example.spotifylyricsproxy.lyrics.isSpotifyTrackId
import com.example.spotifylyricsproxy.mediasession.MediaSessionController
import com.example.spotifylyricsproxy.playback.clock.PlaybackClock
import com.example.spotifylyricsproxy.spotify.remote.SpotifyConnectionState
import com.example.spotifylyricsproxy.spotify.auth.SpotifyAuth
import com.example.spotifylyricsproxy.spotify.remote.SpotifyRemoteRepository
import com.example.spotifylyricsproxy.spotify.remote.SpotifyTrackInfo
import com.example.spotifylyricsproxy.ui.playback.LyricDisplayPreferences
import com.example.spotifylyricsproxy.ui.theme.LocaleHelper
import com.example.spotifylyricsproxy.util.MeteredState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class LyricsForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notificationGate = LyricsNotificationUpdateGate()
    private val currentAlbumArt = MutableStateFlow<Bitmap?>(null)
    private val currentTrack = MutableStateFlow(SpotifyTrackInfo())

    private lateinit var spotifyRepository: SpotifyRemoteRepository
    private lateinit var lyricsRepository: LyricsRepository
    private lateinit var playbackClock: PlaybackClock
    private lateinit var mediaSessionController: MediaSessionController
    private var observerJob: Job? = null
    private var reclaimJob: Job? = null
    private var autoRetryJob: Job? = null
    private var lastFetchedTrackId = ""
    private var autoRetriedTrackId = ""
    /** The last track that got a full online search, so line-only lyrics are upgraded once. */
    private var searchedOnlineTrackId = ""
    private var lastStartAt = 0L
    private var wakeLock: PowerManager.WakeLock? = null
    private val silentAudio = SilentAudioKeeper()
    private var isForegroundActive = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        LyricDisplayPreferences.init(applicationContext)
        com.example.spotifylyricsproxy.core.AppSettings.init(applicationContext)
        setMeteredState(com.example.spotifylyricsproxy.util.ConnectivityObserver.currentState(applicationContext))
        createNotificationChannel()
        spotifyRepository = SpotifyRemoteRepository.getInstance(
            context = applicationContext,
            clientId = BuildConfig.SPOTIFY_CLIENT_ID,
            redirectUri = SpotifyAuth.REDIRECT_URI
        )
        lyricsRepository = LyricsRepository.getInstance(AppDatabase.getInstance(applicationContext))
        playbackClock = PlaybackClock()
        mediaSessionController = MediaSessionController(spotifyRepository)
        mediaSessionController.create(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        when (action) {
            ACTION_START -> startNotificationLoop()
            ACTION_PLAY -> {
                if (!ensureForegroundReady()) return START_NOT_STICKY
                spotifyRepository.play()
                publishToggledState(isPlayingNow = true)
            }
            ACTION_PAUSE -> {
                if (!ensureForegroundReady()) return START_NOT_STICKY
                spotifyRepository.pause()
                publishToggledState(isPlayingNow = false)
            }
            ACTION_PLAY_PAUSE -> {
                if (!ensureForegroundReady()) return START_NOT_STICKY
                val wasPaused = currentTrack.value.isPaused
                if (wasPaused) spotifyRepository.play() else spotifyRepository.pause()
                publishToggledState(isPlayingNow = wasPaused)
            }
            ACTION_PREVIOUS -> {
                if (!ensureForegroundReady()) return START_NOT_STICKY
                spotifyRepository.skipPrevious()
            }
            ACTION_NEXT -> {
                if (!ensureForegroundReady()) return START_NOT_STICKY
                spotifyRepository.skipNext()
            }
            ACTION_STOP -> {
                if (!isForegroundActive && intent?.getBooleanExtra(EXTRA_FROM_MEDIA_BUTTON, false) == true) {
                    // Android requires startForeground() after startForegroundService() even if stopping immediately.
                    runCatching { startForeground(NOTIFICATION_ID, buildNotification(waitingSnapshot(), null)) }
                }
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun publishToggledState(isPlayingNow: Boolean) {
        val track = currentTrack.value
        val snapshot = LyricsNotificationSnapshot(
            trackId = track.trackId,
            title = lyricsRepository.currentLine.value?.text?.takeIf { it.isNotBlank() }
                ?: track.title.ifBlank { getString(R.string.playback_title_waiting) },
            subtitle = if (track.title.isNotBlank() && track.artist.isNotBlank()) {
                "${track.title} - ${track.artist}"
            } else {
                track.title
            },
            isPlaying = isPlayingNow,
            hasAlbumArt = currentAlbumArt.value != null,
            albumArtKey = currentAlbumArt.value?.let(System::identityHashCode) ?: 0
        )
        notificationGate.reset()
        publishNotification(snapshot, currentAlbumArt.value)
        mediaSessionController.updateForTrack(
            track = track.copy(isPaused = !isPlayingNow),
            currentLine = lyricsRepository.currentLine.value,
            albumArt = currentAlbumArt.value,
            playbackPositionMs = playbackClock.estimatedPositionMs()
        )
    }

    private fun ensureForegroundReady(): Boolean {
        if (!isForegroundActive) {
            return startNotificationLoop()
        }
        return true
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        observerJob?.cancel()
        sessionsListener?.let {
            getSystemService(android.media.session.MediaSessionManager::class.java)?.removeOnActiveSessionsChangedListener(it)
        }
        serviceScope.cancel()
        silentAudio.stop()
        mediaSessionController.release()
        spotifyRepository.detach(isService = true)
        releaseWakeLock()
        isForegroundActive = false
        isRunning = false
        super.onDestroy()
    }

    private var idleStopJob: Job? = null

    private fun scheduleIdleStop() {
        if (idleStopJob?.isActive == true) return
        idleStopJob = serviceScope.launch {
            delay(IDLE_STOP_MS)
            stopSelf()
        }
    }

    private fun cancelIdleStop() {
        idleStopJob?.cancel()
        idleStopJob = null
    }

    private fun reclaimSoon() {
        reclaimJob?.cancel()
        reclaimJob = serviceScope.launch {
            delay(RECLAIM_DELAY_MS)
            try {
                val began = mediaSessionController.beginReclaim(playbackClock.estimatedPositionMs())
                Log.i(TAG, "Reclaim media card: began=$began")
                if (began) {
                    delay(MediaSessionController.RECLAIM_GAP_MS)
                }
            } finally {
                mediaSessionController.endReclaim(playbackClock.estimatedPositionMs())
            }
        }
    }

    private var sessionsListener: android.media.session.MediaSessionManager.OnActiveSessionsChangedListener? = null

    private fun watchSessionOrder() {
        if (sessionsListener != null) return
        val manager = getSystemService(android.media.session.MediaSessionManager::class.java) ?: return
        val listener = android.media.session.MediaSessionManager.OnActiveSessionsChangedListener { list ->
            val top = list?.firstOrNull() ?: return@OnActiveSessionsChangedListener
            if (top.packageName == SPOTIFY_PACKAGE) reclaimSoon()
        }
        try {
            manager.addOnActiveSessionsChangedListener(
                listener,
                android.content.ComponentName(this, com.example.spotifylyricsproxy.spotify.remote.MediaSessionNotificationListener::class.java),
                android.os.Handler(mainLooper)
            )
            sessionsListener = listener
        } catch (_: SecurityException) {
            // No notification access: fall back to track-change reclaims only.
        }
    }

    private fun startNotificationLoop(): Boolean {
        if (observerJob != null) {
            val now = android.os.SystemClock.elapsedRealtime()
            setMeteredState(com.example.spotifylyricsproxy.util.ConnectivityObserver.currentState(applicationContext))
            spotifyRepository.refreshState(hard = now - lastStartAt > STALE_AFTER_MS)
            lastStartAt = now
            val track = currentTrack.value
            if (track.trackId.isNotBlank()) {
                val status = lyricsRepository.lyricStatus.value
                if (needsLyricRecovery(
                        status = status,
                        hasLines = lyricsRepository.parsedLyrics.value.isNotEmpty(),
                        source = lyricsRepository.lyricSource.value,
                        onlineAllowed = isOnlineAllowedForLyrics(),
                        searchedOnline = searchedOnlineTrackId == track.trackId
                    )
                ) {
                    lastFetchedTrackId = ""
                    fetchLyricsWhenTrackChanges(track)
                }
            }
            return true
        }
        try {
            startForeground(NOTIFICATION_ID, buildNotification(waitingSnapshot(), null))
            isForegroundActive = true
            isRunning = true
        } catch (e: Exception) {
            // Android 12+ throws ForegroundServiceStartNotAllowedException on OS START_STICKY restarts in background.
            Log.w(TAG, "Unable to enter foreground, stopping service", e)
            stopSelf()
            return false
        }

        lastStartAt = android.os.SystemClock.elapsedRealtime()
        watchSessionOrder()
        serviceScope.launch {
            com.example.spotifylyricsproxy.util.ConnectivityObserver.observe(applicationContext).collect { state ->
                setMeteredState(state)
                val track = currentTrack.value
                if (isOnlineAllowedForLyrics() && track.trackId.isNotBlank()) {
                    val status = lyricsRepository.lyricStatus.value
                    if (status is LyricStatus.MobileDataRestricted ||
                        status is LyricStatus.Error ||
                        status is LyricStatus.NotFound ||
                        status is LyricStatus.Idle
                    ) {
                        lastFetchedTrackId = ""
                        fetchLyricsWhenTrackChanges(track)
                    }
                }
            }
        }
        serviceScope.launch {
            androidx.compose.runtime.snapshotFlow { com.example.spotifylyricsproxy.core.AppSettings.preferWordLyrics.value }
                .drop(1)
                .collect {
                    val online = isOnlineAllowedForLyrics()
                    lyricsRepository.repickForPreference(allowOnline = online)
                }
        }

        acquireWakeLock()
        spotifyRepository.attach(isService = true)

        observerJob = serviceScope.launch {
            launch {
                spotifyRepository.nextTrack.collect { next ->
                    next ?: return@collect
                    if (!isOnlineAllowedForLyrics()) return@collect
                    lyricsRepository.prefetch(
                        next.id, next.name, next.artists.firstOrNull()?.name ?: "",
                        next.album?.name ?: "", next.durationMs
                    )
                }
            }
            launch {
                spotifyRepository.currentTrack.collect { track ->
                    val previous = currentTrack.value
                    currentTrack.value = track
                    val resumed = previous.isPaused && !track.isPaused
                    if (track.trackId.isNotBlank() && (track.trackId != previous.trackId || resumed)) {
                        reclaimSoon()
                    }
                    playbackClock.update(
                        positionMs = track.playbackPositionMs,
                        paused = track.isPaused,
                        duration = track.durationMs
                    )
                    if (track.isPaused || track.trackId.isBlank()) {
                        releaseWakeLock()
                        scheduleIdleStop()
                    } else {
                        acquireWakeLock()
                        cancelIdleStop()
                    }
                    fetchLyricsWhenTrackChanges(track)
                }
            }

            launch {
                spotifyRepository.albumArt.collect { currentAlbumArt.value = it }
            }

            launch {
                currentTrack
                    .map { track -> track.trackId.isNotBlank() && !track.isPaused }
                    .distinctUntilChanged()
                    .collect { playing -> if (playing) silentAudio.start() else silentAudio.stop() }
            }

            launch {
                spotifyRepository.playbackAwayFlow.distinctUntilChanged().drop(1).collect { away ->
                    Log.i(TAG, "Playback away from this device: $away")
                    if (!away) {
                        reclaimSoon()
                        delay(HANDOVER_RECLAIM_MS)
                        reclaimSoon()
                    }
                }
            }

            launch {
                playbackClock.tick(400).collect { positionMs ->
                    lyricsRepository.updatePosition(positionMs)
                }
            }

            launch {
                combine(
                    currentTrack,
                    lyricsRepository.currentLine,
                    currentAlbumArt
                ) { track, line, albumArt ->
                    mediaSessionController.updateForTrack(
                        track = track,
                        currentLine = line,
                        albumArt = albumArt,
                        playbackPositionMs = playbackClock.estimatedPositionMs()
                    )
                    val snapshot = LyricsNotificationSnapshot.from(
                        track = track,
                        currentLine = line,
                        hasAlbumArt = albumArt != null,
                        waitingTitle = getString(R.string.generic_waiting_for_playback),
                        waitingSubtitle = getString(R.string.generic_waiting_subtitle),
                        albumArtKey = albumArt?.let(System::identityHashCode) ?: 0
                    )
                    snapshot to albumArt
                }.collect { (snapshot, albumArt) ->
                    if (notificationGate.shouldPublish(snapshot)) {
                        publishNotification(snapshot, albumArt)
                    }
                }
            }

            launch {
                spotifyRepository.connectionState.collect { state ->
                    if (state !is SpotifyConnectionState.Connected && currentTrack.value.trackId.isBlank()) {
                        val snapshot = waitingSnapshot()
                        if (notificationGate.shouldPublish(snapshot)) {
                            publishNotification(snapshot, currentAlbumArt.value)
                        }
                    }
                }
            }
        }
        return true
    }

    private fun isOnlineAllowedForLyrics(): Boolean {
        val state = getMeteredState()
        return state == MeteredState.UNMETERED ||
            (state == MeteredState.METERED && LyricDisplayPreferences.effectiveMobileDataChoice() == "allow")
    }

    private fun fetchLyricsWhenTrackChanges(track: SpotifyTrackInfo) {
        Log.i(TAG, "Track change received: id=${track.trackId} spotifyId=${isSpotifyTrackId(track.trackId)} title='${track.title}' artist='${track.artist}' album='${track.album}' dur=${track.durationMs} metered=${getMeteredState()}")
        if (track.trackId.isBlank() || track.title.isBlank() || track.artist.isBlank() || track.trackId == lastFetchedTrackId) {
            return
        }

        lastFetchedTrackId = track.trackId
        autoRetryJob?.cancel()
        val todayChoice = LyricDisplayPreferences.effectiveMobileDataChoice()
        val isMetered = getMeteredState() == MeteredState.METERED
        val isOffline = getMeteredState() == MeteredState.NONE

        when {
            isOffline -> {
                serviceScope.launch {
                    lyricsRepository.fetchLyrics(
                        trackId = track.trackId,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        durationMs = track.durationMs,
                        forceOnline = false,
                        allowOnline = false
                    )
                }
            }
            !isMetered || todayChoice == "allow" -> {
                searchedOnlineTrackId = track.trackId
                serviceScope.launch {
                    lyricsRepository.fetchLyrics(
                        trackId = track.trackId,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        durationMs = track.durationMs,
                        forceOnline = !isMetered
                    )
                    val status = lyricsRepository.lyricStatus.value
                    if (currentTrack.value.trackId == track.trackId &&
                        autoRetriedTrackId != track.trackId &&
                        isOnlineAllowedForLyrics() &&
                        (status is LyricStatus.NotFound || status is LyricStatus.Error)
                    ) {
                        autoRetryJob?.cancel()
                        autoRetryJob = serviceScope.launch {
                            delay(4_000L)
                            val curStatus = lyricsRepository.lyricStatus.value
                            if (currentTrack.value.trackId == track.trackId &&
                                autoRetriedTrackId != track.trackId &&
                                isOnlineAllowedForLyrics() &&
                                (curStatus is LyricStatus.NotFound || curStatus is LyricStatus.Error)
                            ) {
                                autoRetriedTrackId = track.trackId
                                lyricsRepository.fetchLyrics(
                                    trackId = track.trackId,
                                    title = track.title,
                                    artist = track.artist,
                                    album = track.album,
                                    durationMs = track.durationMs,
                                    forceOnline = true
                                )
                            }
                        }
                    }
                }
            }
            todayChoice == "deny" -> {
                serviceScope.launch {
                    lyricsRepository.fetchLyrics(
                        trackId = track.trackId,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        durationMs = track.durationMs,
                        forceOnline = false,
                        allowOnline = false
                    )
                }
            }
            else -> {
                serviceScope.launch {
                    lyricsRepository.fetchLyrics(
                        trackId = track.trackId,
                        title = track.title,
                        artist = track.artist,
                        album = track.album,
                        durationMs = track.durationMs,
                        forceOnline = false,
                        allowOnline = false
                    )
                }
            }
        }
    }

    private fun publishNotification(snapshot: LyricsNotificationSnapshot, albumArt: Bitmap?) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(snapshot, albumArt))
    }

    private fun buildNotification(
        snapshot: LyricsNotificationSnapshot,
        albumArt: Bitmap?
    ) = buildMediaNotification(snapshot, albumArt)

    private fun buildMediaNotification(
        snapshot: LyricsNotificationSnapshot,
        albumArt: Bitmap?
    ) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification_lyrics)
        .setContentTitle(snapshot.title)
        .setContentText(snapshot.subtitle)
        .setLargeIcon(albumArt)
        .setContentIntent(openAppIntent())
        .setOngoing(snapshot.isPlaying)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
        .setStyle(MediaStyle().setMediaSession(mediaSessionController.getSessionToken()))
        .setPriority(
            if (snapshot.isPlaying) NotificationCompat.PRIORITY_HIGH
            else NotificationCompat.PRIORITY_DEFAULT
        )
        .addAction(android.R.drawable.ic_media_previous, getString(R.string.notification_action_previous), serviceIntent(ACTION_PREVIOUS))
        .addAction(
            if (snapshot.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            if (snapshot.isPlaying) getString(R.string.notification_action_pause) else getString(R.string.notification_action_play),
            serviceIntent(ACTION_PLAY_PAUSE)
        )
        .addAction(android.R.drawable.ic_media_next, getString(R.string.notification_action_next), serviceIntent(ACTION_NEXT))
        .build()

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_OPEN_APP,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceIntent(action: String): PendingIntent =
        PendingIntent.getService(
            this,
            action.hashCode(),
            Intent(this, LyricsForegroundService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        getSystemService(NotificationManager::class.java).deleteNotificationChannel("lyrics_live")
    }

    private fun waitingSnapshot() = LyricsNotificationSnapshot(
        trackId = "",
        title = getString(R.string.generic_waiting_for_playback),
        subtitle = getString(R.string.generic_waiting_subtitle),
        isPlaying = false
    )

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
            acquire(12 * 60 * 60 * 1000L)
        }
        Log.i(TAG, "WakeLock acquired")
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
                Log.i(TAG, "WakeLock released")
            }
        }
        wakeLock = null
    }

    companion object {
        private const val SPOTIFY_PACKAGE = "com.spotify.music"
        private const val TAG = "LyricsForegroundSvc"
        private const val CHANNEL_ID = "lyrics_foreground"
        private const val RECLAIM_DELAY_MS = 1_200L
        private const val HANDOVER_RECLAIM_MS = 3_000L
        private const val STALE_AFTER_MS = 60_000L
        private const val IDLE_STOP_MS = 10 * 60_000L
        private const val NOTIFICATION_ID = 4001
        private const val REQUEST_OPEN_APP = 4002
        private const val WAKE_LOCK_TAG = "SpotifyLyricProxy::WakeLock"

        /** True while the lyrics notification is up. */
        @Volatile
        var isRunning = false
            private set

        @Volatile
        private var _meteredStateOverride: MeteredState = MeteredState.NONE

        @JvmStatic
        fun setMeteredState(state: MeteredState) {
            _meteredStateOverride = state
        }
        fun getMeteredState(): MeteredState = _meteredStateOverride

        const val ACTION_START = "com.example.spotifylyricsproxy.notification.START"
        const val ACTION_PLAY = "com.example.spotifylyricsproxy.notification.PLAY"
        const val ACTION_PAUSE = "com.example.spotifylyricsproxy.notification.PAUSE"
        const val ACTION_PLAY_PAUSE = "com.example.spotifylyricsproxy.notification.PLAY_PAUSE"
        const val ACTION_PREVIOUS = "com.example.spotifylyricsproxy.notification.PREVIOUS"
        const val ACTION_NEXT = "com.example.spotifylyricsproxy.notification.NEXT"
        const val ACTION_STOP = "com.example.spotifylyricsproxy.notification.STOP"
        const val EXTRA_FROM_MEDIA_BUTTON = "from_media_button"

        fun start(context: Context) {
            val intent = Intent(context, LyricsForegroundService::class.java)
                .setAction(ACTION_START)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure {
                Log.w("LyricsForegroundSvc", "Unable to start foreground service", it)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, LyricsForegroundService::class.java))
            }
        }
    }
}
