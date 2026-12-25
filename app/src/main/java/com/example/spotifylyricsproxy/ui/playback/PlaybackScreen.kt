package com.example.spotifylyricsproxy.ui.playback

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.core.AppSettings
import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.lyrics.LyricStatus
import com.example.spotifylyricsproxy.spotify.remote.PlaybackOptions
import com.example.spotifylyricsproxy.spotify.remote.SpotifyConnectionState
import com.example.spotifylyricsproxy.spotify.remote.SpotifyTrackInfo
import com.example.spotifylyricsproxy.ui.common.findComponentActivity

/**
 * Everything the three player layouts need, gathered once from the ViewModel.
 * Positions are lambdas: only the progress bar and the lyric sweep read them, so the
 * 300 ms clock tick no longer recomposes the whole screen.
 */
@Immutable
internal data class PlayerUiState(
    val connectionState: SpotifyConnectionState,
    val trackInfo: SpotifyTrackInfo,
    val albumArt: Bitmap?,
    val palette: AlbumPalette,
    /** Playback position (300 ms ticks) for the progress bar. */
    val positionMs: () -> Long,
    /** Live position with per-song + global offsets removed, for the per-frame lyric sweep. */
    val lyricPositionMs: () -> Long,
    val currentLine: LrcLine?,
    val activeLineIndices: Set<Int> = emptySet(),
    val lines: List<LrcLine>,
    val lyricStatus: LyricStatus,
    val translatedLine: String?,
    val lineTranslations: Map<Int, String> = emptyMap(),
    val isTranslationEnabled: Boolean,
    val targetTranslationLang: String,
    /** Language detected in the current lyrics (null until known). */
    val detectedLyricsLang: String?,
    val playbackOptions: PlaybackOptions,
    val isSpotifyInstalled: Boolean,
    /** "Title · Artist" of the queued next track, or null. */
    val nextUp: String? = null
) {
    val isPlaying get() = !trackInfo.isPaused && trackInfo.trackId.isNotEmpty()
    val hasTrack get() = connectionState is SpotifyConnectionState.Connected || trackInfo.trackId.isNotEmpty()
}

internal class PlayerActions(
    val onSeek: (Long) -> Unit,
    val onPlayPause: () -> Unit,
    val onSkipNext: () -> Unit,
    val onSkipPrevious: () -> Unit,
    val onToggleShuffle: () -> Unit,
    val onCycleRepeat: () -> Unit,
    /** null turns translation off; a language tag turns it on with that target. */
    val onSelectTranslation: (String?) -> Unit,
    val onOpenMenu: () -> Unit,
    val onSearchManually: () -> Unit,
    val onConnect: () -> Unit,
    val onOpenSpotify: () -> Unit,
    val onAllowMobileData: () -> Unit,
    val onDenyMobileData: () -> Unit
)

@Composable
fun PlaybackScreen(
    viewModel: PlaybackViewModel,
    onOpenDrawer: () -> Unit = {},
    onOpenLyricsCorrection: () -> Unit = {},
    showLyricSettingsFromDrawer: Boolean = false,
    onLyricSettingsShown: () -> Unit = {}
) {
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val playbackOptions by viewModel.playbackOptions.collectAsStateWithLifecycle()
    val nextTrack by viewModel.nextTrack.collectAsStateWithLifecycle()
    val trackInfo by viewModel.currentTrack.collectAsStateWithLifecycle()
    val albumArt by viewModel.albumArt.collectAsStateWithLifecycle()
    val positionState = viewModel.estimatedPositionMs.collectAsStateWithLifecycle()
    val currentLyricLine by viewModel.currentLyricLine.collectAsStateWithLifecycle()
    val activeLineIndices by viewModel.activeLineIndices.collectAsStateWithLifecycle()
    val parsedLyrics by viewModel.parsedLyrics.collectAsStateWithLifecycle()
    val lyricStatus by viewModel.lyricStatus.collectAsStateWithLifecycle()
    val translatedLine by viewModel.translatedLine.collectAsStateWithLifecycle()
    val lineTranslations by viewModel.lineTranslations.collectAsStateWithLifecycle()
    val pendingTranslationIndices by viewModel.pendingTranslationIndices.collectAsStateWithLifecycle()
    val isTranslationEnabled by viewModel.isTranslationEnabled.collectAsStateWithLifecycle()
    val targetTranslationLang by viewModel.targetTranslationLang.collectAsStateWithLifecycle()
    val detectedLyricsLang by viewModel.detectedLyricsLang.collectAsStateWithLifecycle()
    val isPreparingTranslation by viewModel.isPreparingTranslation.collectAsStateWithLifecycle()
    val preparingText = stringResource(R.string.translation_preparing)
    val songOffsetMs by viewModel.currentOffsetMs.collectAsStateWithLifecycle()
    val palette = remember(albumArt) { albumPalette(albumArt) }
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isTablet = configuration.smallestScreenWidthDp >= 600
    var showLyricDisplaySettings by remember { mutableStateOf(false) }
    LaunchedEffect(showLyricSettingsFromDrawer) {
        if (showLyricSettingsFromDrawer) {
            showLyricDisplaySettings = true
            onLyricSettingsShown()
        }
    }
    val isSpotifyInstalled = rememberIsSpotifyInstalled()
    val activity = LocalContext.current.findComponentActivity()

    // Phones in landscape go full-bleed; tablets keep their system bars.
    val hideSystemBars = isLandscape && !isTablet
    DisposableEffect(activity, hideSystemBars) {
        val window = activity?.window
        val controller = window?.let { WindowInsetsControllerCompat(it, it.decorView) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hideSystemBars) {
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }

    val allowMobileData = {
        LyricDisplayPreferences.setTodayMobileDataChoice("allow")
        viewModel.confirmMobileDataFetch()
    }
    val denyMobileData = {
        LyricDisplayPreferences.setTodayMobileDataChoice("deny")
        viewModel.declineMobileDataFetch()
    }

    // Stable lambdas (remembered once) that read the latest values when invoked.
    val currentSongOffset = rememberUpdatedState(songOffsetMs)
    val positionLambda = remember(positionState) { { positionState.value } }
    val lyricPositionLambda = remember(viewModel) {
        { viewModel.livePositionMs() - currentSongOffset.value - AppSettings.globalOffsetMs.longValue }
    }

    val currentLineIndex = remember(currentLyricLine, parsedLyrics) {
        currentLyricLine?.let { l ->
            parsedLyrics.indexOfFirst { it === l }.takeIf { it >= 0 } ?: parsedLyrics.indexOf(l)
        } ?: -1
    }
    val isCurrentLinePreparing = isTranslationEnabled && isPreparingTranslation &&
        currentLineIndex >= 0 && currentLineIndex in pendingTranslationIndices

    val state = PlayerUiState(
        connectionState = connectionState,
        trackInfo = trackInfo,
        albumArt = albumArt,
        palette = palette,
        positionMs = positionLambda,
        lyricPositionMs = lyricPositionLambda,
        currentLine = currentLyricLine,
        activeLineIndices = activeLineIndices,
        lines = parsedLyrics,
        lyricStatus = lyricStatus,
        // Say something while a language pack downloads instead of staying silent.
        translatedLine = translatedLine
            ?: preparingText.takeIf { isCurrentLinePreparing },
        lineTranslations = lineTranslations,
        isTranslationEnabled = isTranslationEnabled,
        targetTranslationLang = targetTranslationLang,
        detectedLyricsLang = detectedLyricsLang,
        playbackOptions = playbackOptions,
        isSpotifyInstalled = isSpotifyInstalled,
        nextUp = nextTrack?.takeIf { LyricDisplayPreferences.showNextUp.value }?.let { t -> listOf(t.name, t.artists.firstOrNull()?.name.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ") }
    )
    val actions = PlayerActions(
        onSeek = viewModel::seekTo,
        onPlayPause = viewModel::togglePlayPause,
        onSkipNext = viewModel::skipNext,
        onSkipPrevious = viewModel::skipPrevious,
        onToggleShuffle = viewModel::toggleShuffle,
        onCycleRepeat = viewModel::cycleRepeat,
        onSelectTranslation = { lang ->
            if (lang == null) {
                viewModel.setTranslationEnabled(false)
            } else {
                if (lang != targetTranslationLang) viewModel.setTranslationTargetLang(lang)
                if (!isTranslationEnabled) viewModel.setTranslationEnabled(true)
            }
        },
        onOpenMenu = onOpenDrawer,
        onSearchManually = onOpenLyricsCorrection,
        onConnect = viewModel::connect,
        onOpenSpotify = viewModel::openSpotifyAndConnect,
        onAllowMobileData = allowMobileData,
        onDenyMobileData = denyMobileData
    )

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0)
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(palette.deep)
        ) {
            when {
                isLandscape && !isTablet -> PhoneLandscapeLayout(state, actions)
                isLandscape -> SplitPlayerLayout(state, actions, scale = 1.25f)
                isTablet -> TabletPortraitLayout(state, actions)
                else -> PhonePortraitLayout(state, actions)
            }
        }

        if (showLyricDisplaySettings) {
            LyricDisplaySettingsSheet(
                onDismiss = { showLyricDisplaySettings = false }
            )
        }

    }
}
