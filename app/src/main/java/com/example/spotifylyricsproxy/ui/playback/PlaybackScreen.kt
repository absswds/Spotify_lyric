package com.example.spotifylyricsproxy.ui.playback

import androidx.compose.foundation.basicMarquee
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.example.spotifylyricsproxy.ui.theme.SpotifyLyricProxyTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.example.spotifylyricsproxy.ui.common.MaterialSwitch
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Immutable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.core.AppSettings
import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.lyrics.LyricStatus
import com.example.spotifylyricsproxy.spotify.remote.PlaybackOptions
import com.example.spotifylyricsproxy.spotify.remote.RepeatMode
import com.example.spotifylyricsproxy.spotify.remote.SpotifyConnectionState
import com.example.spotifylyricsproxy.spotify.remote.SpotifyTrackInfo
import com.example.spotifylyricsproxy.ui.common.LinearWavyProgressIndicator
import com.example.spotifylyricsproxy.ui.common.findComponentActivity

/**
 * Everything the three player layouts need, gathered once from the ViewModel.
 * Positions are lambdas: only the progress bar and the lyric sweep read them, so the
 * 300 ms clock tick no longer recomposes the whole screen.
 */
@Immutable
private data class PlayerUiState(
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

private class PlayerActions(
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
    val connectionState by viewModel.connectionState.collectAsState()
    val playbackOptions by viewModel.playbackOptions.collectAsState()
    val nextTrack by viewModel.nextTrack.collectAsState()
    val trackInfo by viewModel.currentTrack.collectAsState()
    val albumArt by viewModel.albumArt.collectAsState()
    val positionState = viewModel.estimatedPositionMs.collectAsState()
    val currentLyricLine by viewModel.currentLyricLine.collectAsState()
    val activeLineIndices by viewModel.activeLineIndices.collectAsState()
    val parsedLyrics by viewModel.parsedLyrics.collectAsState()
    val lyricStatus by viewModel.lyricStatus.collectAsState()
    val translatedLine by viewModel.translatedLine.collectAsState()
    val lineTranslations by viewModel.lineTranslations.collectAsState()
    val pendingTranslationIndices by viewModel.pendingTranslationIndices.collectAsState()
    val isTranslationEnabled by viewModel.isTranslationEnabled.collectAsState()
    val targetTranslationLang by viewModel.targetTranslationLang.collectAsState()
    val detectedLyricsLang by viewModel.detectedLyricsLang.collectAsState()
    val isPreparingTranslation by viewModel.isPreparingTranslation.collectAsState()
    val preparingText = stringResource(R.string.translation_preparing)
    val songOffsetMs by viewModel.currentOffsetMs.collectAsState()
    val showMobileDataDialog by viewModel.showMobileDataDialog.collectAsState()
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
        viewModel.dismissMobileDataDialog()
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

        if (showMobileDataDialog) {
            AlertDialog(
                onDismissRequest = { viewModel.dismissMobileDataDialog() },
                title = { Text(stringResource(R.string.mobile_data_dialog_title)) },
                text = { Text(stringResource(R.string.mobile_data_dialog_message)) },
                confirmButton = {
                    TextButton(onClick = allowMobileData) { Text(stringResource(R.string.mobile_data_allow)) }
                },
                dismissButton = {
                    TextButton(onClick = denyMobileData) { Text(stringResource(R.string.mobile_data_deny)) }
                }
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Layouts
// ---------------------------------------------------------------------------

/**
 * Cover size from the settings slider: 0 is 60 % of the layout's default cover, the middle
 * is the default and 1 is [max], the largest that still leaves room. Each layout passes its
 * own bounds, so the whole slider range visibly changes the cover everywhere.
 */
@Composable
private fun sliderCover(default: Dp, max: Dp): Dp {
    val t = LyricDisplayPreferences.coverScale.value
    val top = maxOf(max, default)
    return if (t <= 0.5f) androidx.compose.ui.unit.lerp(default * 0.6f, default, t * 2f)
    else androidx.compose.ui.unit.lerp(default, top, (t - 0.5f) * 2f)
}

/** Phone portrait: clear cover stage on top, header + scrubber, lyrics fill the rest. */
@Composable
private fun PhonePortraitLayout(state: PlayerUiState, actions: PlayerActions) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        AmbientAlbumBackdrop(albumArt = state.albumArt, palette = state.palette, animate = state.isPlaying)

        // Also capped by height so short screens & floating windows keep room for lyrics.
        val coverSize = sliderCover(
            default = min(maxWidth * 0.58f, maxHeight * 0.29f),
            max = min(maxWidth * 0.86f, maxHeight * 0.42f)
        )

        PlayerChrome(
            state = state,
            actions = actions,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(
                    WindowInsets.statusBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.End)
                )
                .padding(top = 6.dp, end = 12.dp)
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
        ) {
            // Cover starts right under the top-right buttons; it shrinks toward its top edge
            // when paused so the gap above it stays the same.
            Spacer(modifier = Modifier.statusBarsPadding().height(46.dp))
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                AlbumCover(state.albumArt, state.isPlaying, coverSize, shrinkOrigin = TransformOrigin(0.5f, 0f))
            }
            ImmersiveTrackHeader(
                trackInfo = state.trackInfo,
                connectionState = state.connectionState,
                isPlaying = state.isPlaying,
                isConnected = state.hasTrack,
                onPlayPause = actions.onPlayPause,
                onSkipNext = actions.onSkipNext,
                onSkipPrevious = actions.onSkipPrevious,
                modifier = Modifier.padding(top = 16.dp)
            )
            ReadPosition(state.positionMs) { position ->
                ImmersiveSeekControl(
                    estimatedPositionMs = position,
                    durationMs = state.trackInfo.durationMs,
                    onSeek = actions.onSeek,
                    modifier = Modifier
                        .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = if (state.nextUp.isNullOrBlank()) 14.dp else 4.dp)
                        .coachTarget("progress")
                )
            }
            Box(Modifier.padding(horizontal = 24.dp)) { NextUpLine(state) }
            if (!state.nextUp.isNullOrBlank()) Spacer(Modifier.height(10.dp))
            if (state.hasTrack) {
                PlayerLyrics(
                    state = state,
                    actions = actions,
                    config = LyricDisplayPreferences.resolvedConfig(),
                    textScale = 1f,
                    anchorFraction = 0.12f,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 14.dp)
                        .fadingEdges(top = 0.06f, bottom = 0.18f)
                )
            } else {
                ConnectActionPanel(
                    state = state.connectionState,
                    accent = state.palette.accent,
                    isSpotifyInstalled = state.isSpotifyInstalled,
                    onConnect = actions.onConnect,
                    onOpenSpotify = actions.onOpenSpotify,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 24.dp)
                )
            }
        }
    }
}

/**
 * Phone landscape (StandBy / desk-card style): large square cover on the left,
 * single-line synced lyric + concise metadata + next up + bold transport + progress bar on the right.
 * Decouples cover size from the right stack so resizing the cover never clips controls or NextUp.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PhoneLandscapeLayout(state: PlayerUiState, actions: PlayerActions) {
    Box(modifier = Modifier.fillMaxSize()) {
        PlayerBackground(state)

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
        ) {
            val availH = (maxHeight - 32.dp).coerceAtLeast(120.dp)
            val availW = (maxWidth - 48.dp).coerceAtLeast(240.dp)
            val coverSize = sliderCover(
                default = min(availH * 0.84f, availW * 0.40f),
                max = min(availH * 0.94f, availW * 0.46f)
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(28.dp)
            ) {
                AlbumCover(
                    albumArt = state.albumArt,
                    isPlaying = state.isPlaying,
                    size = coverSize,
                    cornerRadius = 18.dp
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        PlayerChrome(
                            state = state,
                            actions = actions,
                            scale = 0.95f,
                            inline = true
                        )
                    }
                    Spacer(modifier = Modifier.weight(0.5f))
                    if (state.hasTrack) {
                        SingleLineLyricStage(
                            currentLine = state.currentLine,
                            activeLineIndices = state.activeLineIndices,
                            allLines = state.lines,
                            status = state.lyricStatus,
                            translatedLine = state.translatedLine,
                            isTranslationEnabled = state.isTranslationEnabled,
                            isPlaying = state.isPlaying,
                            positionMs = state.lyricPositionMs,
                            config = LyricDisplayPreferences.resolvedConfig(),
                            fallbackTitle = state.trackInfo.title,
                            onAllowMobileData = actions.onAllowMobileData,
                            onDenyMobileData = actions.onDenyMobileData,
                            onSearchManually = actions.onSearchManually,
                            modifier = Modifier
                                .fillMaxWidth()
                                .coachTarget("lyrics")
                        )
                        val meta = listOf(state.trackInfo.title, state.trackInfo.artist)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = meta,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White.copy(alpha = 0.68f),
                                maxLines = 1,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .wrapContentWidth(Alignment.CenterHorizontally)
                                    .basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2000)
                            )
                        }
                        NextUpLine(state, scale = 1.15f)
                    } else {
                        ConnectActionPanel(
                            state = state.connectionState,
                            accent = state.palette.accent,
                            isSpotifyInstalled = state.isSpotifyInstalled,
                            onConnect = actions.onConnect,
                            onOpenSpotify = actions.onOpenSpotify,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(modifier = Modifier.weight(0.8f))
                    DeskTransportButtons(state = state, actions = actions)
                    Spacer(modifier = Modifier.weight(0.8f))
                    LiveProgressBar(
                        state = state,
                        actions = actions,
                        scale = 1f,
                        idleThickness = 9.dp,
                        dragThickness = 13.dp,
                        timeFontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
private fun DeskTransportButtons(state: PlayerUiState, actions: PlayerActions) {
    val enabled = state.hasTrack
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.coachTarget("shuffle")) {
            ModeToggle(
                icon = Icons.Rounded.Shuffle,
                active = state.playbackOptions.isShuffling,
                contentDescription = stringResource(R.string.playback_cd_shuffle),
                scale = 1.05f,
                onClick = actions.onToggleShuffle
            )
        }
        BareIconButton(onClick = actions.onSkipPrevious, size = 56.dp, enabled = enabled) {
            Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.playback_cd_previous), Modifier.size(44.dp), tint = Color.White)
        }
        Box(Modifier.coachTarget("play")) {
            BareIconButton(onClick = actions.onPlayPause, size = 68.dp, enabled = enabled) {
                PlayPauseGlyph(isPlaying = state.isPlaying, size = 50.dp)
            }
        }
        BareIconButton(onClick = actions.onSkipNext, size = 56.dp, enabled = enabled) {
            Icon(Icons.Rounded.SkipNext, stringResource(R.string.playback_cd_next), Modifier.size(44.dp), tint = Color.White)
        }
        Box(Modifier.coachTarget("repeat")) {
            ModeToggle(
                icon = if (state.playbackOptions.repeatMode == RepeatMode.TRACK) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                active = state.playbackOptions.repeatMode != RepeatMode.OFF,
                contentDescription = stringResource(R.string.playback_cd_repeat),
                scale = 1.05f,
                onClick = actions.onCycleRepeat
            )
        }
    }
}

/**
 * Tablet landscape: Apple-Music-style split. Left, one centred block whose
 * every row shares the cover's width; right, left-aligned lyrics with faded edges.
 */
@Composable
private fun SplitPlayerLayout(state: PlayerUiState, actions: PlayerActions, scale: Float) {
    Box(modifier = Modifier.fillMaxSize()) {
        PlayerBackground(state)

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
        ) {
            val reserved = (if (state.nextUp.isNullOrBlank()) 224.dp else 252.dp) * scale
            val coverMax = min((maxHeight - reserved).coerceAtLeast(120.dp), maxWidth * 0.42f)
            val coverDefault = min(maxHeight * 0.54f, coverMax * 0.85f)
            val coverSize = sliderCover(default = coverDefault, max = coverMax)
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(0.45f)
                        .fillMaxHeight()
                        .padding(start = 24.dp * scale, top = 20.dp * scale, bottom = 12.dp * scale),
                    contentAlignment = Alignment.TopCenter
                ) {
                    NowPlayingBlock(
                        state = state,
                        actions = actions,
                        coverSize = coverSize,
                        scale = scale
                    )
                }
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(0.55f)
                        .fillMaxHeight()
                ) {
                    if (state.hasTrack) {
                        PlayerLyrics(
                            state = state,
                            actions = actions,
                            config = LyricDisplayPreferences.resolvedConfig(),
                            textScale = scale * 1.08f,
                            // Current line in the upper third, like Lyricify / Apple Music.
                            anchorFraction = 0.24f,
                            contentPadding = PaddingValues(top = maxHeight * 0.24f, bottom = maxHeight * 0.65f),
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 32.dp * scale)
                                .fadingEdges(top = 0.16f, bottom = 0.30f)
                        )
                    } else {
                        ConnectActionPanel(
                            state = state.connectionState,
                            accent = state.palette.accent,
                            isSpotifyInstalled = state.isSpotifyInstalled,
                            onConnect = actions.onConnect,
                            onOpenSpotify = actions.onOpenSpotify,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(32.dp)
                                .wrapContentSize(Alignment.Center)
                        )
                    }
                }
            }

            PlayerChrome(
                state = state,
                actions = actions,
                scale = scale,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 10.dp, end = 14.dp)
            )
        }
    }
}

/** Tablet portrait: cover and controls side by side on top, full-width lyrics below. */
@Composable
private fun TabletPortraitLayout(state: PlayerUiState, actions: PlayerActions) {
    val scale = 1.3f
    Box(modifier = Modifier.fillMaxSize()) {
        PlayerBackground(state)

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
        ) {
            val coverSize = sliderCover(
                default = maxWidth * 0.30f,
                max = min(maxWidth * 0.45f, maxHeight * 0.35f)
            )
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 40.dp, end = 40.dp, top = 64.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(32.dp)
                ) {
                    AlbumCover(state.albumArt, state.isPlaying, coverSize)
                    Column(modifier = Modifier.weight(1f)) {
                        TrackMeta(state.trackInfo, scale)
                        Spacer(modifier = Modifier.height(12.dp))
                        LiveProgressBar(state, actions, scale)
                        TransportRow(state, actions, scale)
                    }
                }
                if (state.hasTrack) {
                    PlayerLyrics(
                        state = state,
                        actions = actions,
                        config = LyricDisplayPreferences.resolvedConfig(),
                        textScale = scale,
                        anchorFraction = 0.2f,
                        contentPadding = PaddingValues(top = 48.dp, bottom = 320.dp),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 36.dp)
                            .fadingEdges(top = 0.10f, bottom = 0.25f)
                    )
                } else {
                    ConnectActionPanel(
                        state = state.connectionState,
                        accent = state.palette.accent,
                        isSpotifyInstalled = state.isSpotifyInstalled,
                        onConnect = actions.onConnect,
                        onOpenSpotify = actions.onOpenSpotify,
                        modifier = Modifier
                            .weight(1f)
                            .padding(40.dp)
                            .wrapContentSize(Alignment.Center)
                    )
                }
            }

            PlayerChrome(
                state = state,
                actions = actions,
                scale = scale,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 10.dp, end = 18.dp)
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Building blocks
// ---------------------------------------------------------------------------

@Composable
private fun PlayerBackground(state: PlayerUiState) {
    MeshGradientBackground(albumArt = state.albumArt, palette = state.palette, animate = state.isPlaying)
    // A light left→right veil keeps the lyric column calm without flattening the colours.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.08f), Color.Black.copy(alpha = 0.24f))))
    )
}

@Composable
private fun PlayerLyrics(
    state: PlayerUiState,
    actions: PlayerActions,
    config: LyricDisplayConfig,
    textScale: Float,
    anchorFraction: Float,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(bottom = 120.dp)
) {
    ImmersiveLyricsBlock(
        currentLine = state.currentLine,
        activeLineIndices = state.activeLineIndices,
        allLines = state.lines,
        status = state.lyricStatus,
        translatedLine = state.translatedLine,
        lineTranslations = state.lineTranslations,
        isTranslationEnabled = state.isTranslationEnabled,
        targetTranslationLang = state.targetTranslationLang,
        isPlaying = state.isPlaying,
        positionMs = state.lyricPositionMs,
        config = config,
        onSeek = actions.onSeek,
        onAllowMobileData = actions.onAllowMobileData,
        onDenyMobileData = actions.onDenyMobileData,
        onSearchManually = actions.onSearchManually,
        textScale = textScale,
        anchorFraction = anchorFraction,
        contentPadding = contentPadding,
        modifier = modifier.coachTarget("lyrics")
    )
}

/**
 * Cover pinned near the top at full height budget; title, progress and transport share
 * the space below it evenly so the lower half of the screen is used, not left empty.
 */
@Composable
private fun NowPlayingBlock(state: PlayerUiState, actions: PlayerActions, coverSize: Dp, scale: Float) {
    Column(modifier = Modifier.width(coverSize).fillMaxHeight()) {
        AlbumCover(state.albumArt, state.isPlaying, coverSize)
        Spacer(modifier = Modifier.weight(1f))
        TrackMeta(state.trackInfo, scale)
        Spacer(modifier = Modifier.weight(0.8f))
        LiveProgressBar(state, actions, scale)
        Spacer(modifier = Modifier.weight(0.8f))
        TransportRow(state, actions, scale)
        Spacer(modifier = Modifier.weight(0.6f))
    }
}

/** Own recomposition scope: reading the position here keeps the tick from reaching the parent. */
@Composable
private fun ReadPosition(position: () -> Long, content: @Composable (Long) -> Unit) {
    content(position())
}

@Composable
private fun LiveProgressBar(
    state: PlayerUiState,
    actions: PlayerActions,
    scale: Float,
    idleThickness: Dp = 5.dp,
    dragThickness: Dp = 9.dp,
    timeFontSize: TextUnit = 11.sp
) {
    Box(Modifier.coachTarget("progress")) {
    ReadPosition(state.positionMs) { position ->
        PlayerProgressBar(
            positionMs = position,
            durationMs = state.trackInfo.durationMs,
            onSeek = actions.onSeek,
            scale = scale,
            idleThickness = idleThickness,
            dragThickness = dragThickness,
            timeFontSize = timeFontSize
        )
    }
    }
}

/**
 * Cover that settles back when paused and springs forward when playback resumes.
 * [shrinkOrigin] is the point it shrinks toward.
 */
@Composable
private fun AlbumCover(
    albumArt: Bitmap?,
    isPlaying: Boolean,
    size: Dp,
    shrinkOrigin: TransformOrigin = TransformOrigin.Center,
    cornerRadius: Dp? = null
) {
    val coverScale by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.86f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 220f),
        label = "coverScale"
    )
    val shape = RoundedCornerShape(cornerRadius ?: (size * 0.035f))
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                scaleX = coverScale
                scaleY = coverScale
                transformOrigin = shrinkOrigin
            }
            .shadow(elevation = 24.dp * coverScale, shape = shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center
    ) {
        Crossfade(targetState = albumArt, animationSpec = tween(400), label = "coverCrossfade") { art ->
            if (art != null) {
                Image(
                    bitmap = art.asImageBitmap(),
                    contentDescription = stringResource(R.string.album_art_description),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.High
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.playback_cd_album_art_placeholder),
                    modifier = Modifier.fillMaxSize(0.3f),
                    tint = Color.White.copy(alpha = 0.6f)
                )
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TrackMeta(trackInfo: SpotifyTrackInfo, scale: Float, centered: Boolean = false) {
    val align = if (centered) TextAlign.Center else TextAlign.Start
    // Long titles scroll instead of being cut off.
    // Marquee lays its content out from the left; centre the box first when centred.
    val rowModifier = (if (centered) Modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally) else Modifier)
        .basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2000)
    Text(
        text = trackInfo.title.ifEmpty { stringResource(R.string.playback_title_waiting) },
        fontSize = 16.sp * scale,
        fontWeight = FontWeight.SemiBold,
        color = Color.White,
        maxLines = 1,
        textAlign = align,
        modifier = rowModifier
    )
    val subtitle = listOf(trackInfo.artist, trackInfo.album).filter { it.isNotBlank() }.joinToString(" — ")
    if (subtitle.isNotEmpty()) {
        Text(
            text = subtitle,
            fontSize = 14.sp * scale,
            color = Color.White.copy(alpha = 0.62f),
            maxLines = 1,
                textAlign = align,
            modifier = rowModifier
        )
    }
}

/** Shuffle · previous · play/pause · next · repeat, bare icons spread across the row. */
@Composable
private fun TransportRow(state: PlayerUiState, actions: PlayerActions, scale: Float) {
    TransportButtons(state, actions, scale)
    NextUpLine(state, scale)
}

/** "Next: title · artist" under the controls, when the queue is known. */
@Composable
private fun NextUpLine(state: PlayerUiState, scale: Float = 1f) {
    val nextUp = state.nextUp
    if (!nextUp.isNullOrBlank()) {
        Text(
            text = stringResource(R.string.playback_next_up, nextUp),
            fontSize = 12.sp * scale,
            color = Color.White.copy(alpha = 0.5f),
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp * scale)
        )
    }
}

@Composable
private fun TransportButtons(state: PlayerUiState, actions: PlayerActions, scale: Float) {
    val enabled = state.hasTrack
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp * scale),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // The toggles' touch boxes are wider than their icons: shift them outward so the
        // icons themselves line up with the cover and progress bar edges.
        Box(Modifier.offset(x = -8.dp * scale).coachTarget("shuffle")) {
            ModeToggle(
                icon = Icons.Rounded.Shuffle,
                active = state.playbackOptions.isShuffling,
                contentDescription = stringResource(R.string.playback_cd_shuffle),
                scale = scale,
                onClick = actions.onToggleShuffle
            )
        }
        BareIconButton(onClick = actions.onSkipPrevious, size = 48.dp * scale, enabled = enabled) {
            Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.playback_cd_previous), Modifier.size(36.dp * scale), tint = Color.White)
        }
        Box(Modifier.coachTarget("play")) {
            BareIconButton(onClick = actions.onPlayPause, size = 56.dp * scale, enabled = enabled) {
                PlayPauseGlyph(isPlaying = state.isPlaying, size = 34.dp * scale)
            }
        }
        BareIconButton(onClick = actions.onSkipNext, size = 48.dp * scale, enabled = enabled) {
            Icon(Icons.Rounded.SkipNext, stringResource(R.string.playback_cd_next), Modifier.size(36.dp * scale), tint = Color.White)
        }
        Box(Modifier.offset(x = 8.dp * scale).coachTarget("repeat")) {
            ModeToggle(
                icon = if (state.playbackOptions.repeatMode == RepeatMode.TRACK) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                active = state.playbackOptions.repeatMode != RepeatMode.OFF,
                contentDescription = stringResource(R.string.playback_cd_repeat),
                scale = scale,
                onClick = actions.onCycleRepeat
            )
        }
    }
}

/** A bare icon whose "on" state is full white plus a small dot underneath — no filled circle. */
@Composable
private fun ModeToggle(
    icon: ImageVector,
    active: Boolean,
    contentDescription: String,
    scale: Float,
    onClick: () -> Unit
) {
    BareIconButton(onClick = onClick, size = 36.dp * scale) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(20.dp * scale),
            tint = Color.White.copy(alpha = if (active) 1f else 0.45f)
        )
        if (active) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
                    .size(4.dp * scale)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

/** Top-right controls: translation language picker and the menu. */
@Composable
private fun PlayerChrome(
    state: PlayerUiState,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    /** Beside the title (phone landscape): translate becomes a frosted circle too. */
    inline: Boolean = false
) {
    var pickerOpen by remember { mutableStateOf(false) }
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.coachTarget("translate")) {
            if (inline) {
                CircleIconButton(
                    icon = Icons.Rounded.Translate,
                    contentDescription = stringResource(R.string.settings_translate_lyrics),
                    active = state.isTranslationEnabled,
                    scale = scale,
                    onClick = { pickerOpen = true }
                )
            } else {
                ModeToggle(
                    icon = Icons.Rounded.Translate,
                    active = state.isTranslationEnabled,
                    contentDescription = stringResource(R.string.settings_translate_lyrics),
                    scale = scale * 1.15f,
                    onClick = { pickerOpen = true }
                )
            }
            TranslationPicker(
                expanded = pickerOpen,
                state = state,
                onSelect = {
                    pickerOpen = false
                    actions.onSelectTranslation(it)
                },
                onDismiss = { pickerOpen = false }
            )
        }
        Box(Modifier.coachTarget("menu")) {
            MenuCircleButton(onClick = actions.onOpenMenu, scale = scale)
        }
    }
}

/** Frosted-circle "more" button like Apple Music / Lyricify. */
@Composable
private fun MenuCircleButton(onClick: () -> Unit, scale: Float) {
    CircleIconButton(Icons.Rounded.MoreHoriz, stringResource(R.string.playback_cd_more), true, scale, onClick)
}

/** Frosted circle icon button; an inactive toggle is dimmer. */
@Composable
private fun CircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    scale: Float,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(Color.White.copy(alpha = if (active) 0.16f else 0.08f), label = "circleBg")
    BareIconButton(onClick = onClick, size = 42.dp * scale) {
        Box(
            modifier = Modifier
                .size(34.dp * scale)
                .clip(CircleShape)
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(20.dp * scale),
                tint = Color.White.copy(alpha = if (active) 1f else 0.55f)
            )
        }
    }
}

private val TRANSLATION_TARGETS = listOf(
    "zh" to R.string.settings_translate_target_zh,
    "zh-TW" to R.string.settings_translate_target_tw,
    "en" to R.string.settings_translate_target_en,
    "ja" to R.string.settings_translate_target_ja
)

/** Off + one row per target language; notes when the lyrics are already in the chosen language. */
@Composable
private fun TranslationPicker(
    expanded: Boolean,
    state: PlayerUiState,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    SpotifyLyricProxyTheme(forceDark = true) {
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismiss,
            shape = MaterialTheme.shapes.medium,
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ) {
            val check: @Composable (Boolean) -> Unit = { on ->
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    tint = if (on) MaterialTheme.colorScheme.primary else Color.Transparent,
                    modifier = Modifier.size(18.dp)
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.translation_off), color = MaterialTheme.colorScheme.onSurface) },
                leadingIcon = { check(!state.isTranslationEnabled) },
                onClick = { onSelect(null) }
            )
            TRANSLATION_TARGETS.forEach { (lang, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label), color = MaterialTheme.colorScheme.onSurface) },
                    leadingIcon = { check(state.isTranslationEnabled && state.targetTranslationLang == lang) },
                    onClick = { onSelect(lang) }
                )
            }
            val detected = state.detectedLyricsLang
            val isSameLanguage = remember(detected, state.targetTranslationLang, state.lines) {
                if (detected == null || detected.substringBefore('-') != state.targetTranslationLang.substringBefore('-')) {
                    false
                } else if (detected.substringBefore('-') == "zh" &&
                    (state.targetTranslationLang == "zh" || state.targetTranslationLang == "zh-TW")
                ) {
                    val form = if (state.targetTranslationLang == "zh-TW") "traditional" else "simplified"
                    state.lines.none { it.text.isNotBlank() && convertChineseForm(it.text, form) != it.text }
                } else {
                    true
                }
            }
            if (state.isTranslationEnabled && isSameLanguage && state.translatedLine == null &&
                state.lineTranslations.isEmpty()
            ) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = stringResource(R.string.translation_same_language),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .widthIn(max = 220.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}

/** Fades content out toward the top and bottom edges (fractions of the height). */
private fun Modifier.fadingEdges(top: Float, bottom: Float): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                top to Color.Black,
                (1f - bottom) to Color.Black,
                1f to Color.Transparent
            ),
            blendMode = BlendMode.DstIn
        )
    }

// ---------------------------------------------------------------------------
// Connection, palette and dialog (unchanged)
// ---------------------------------------------------------------------------

@Composable
private fun ConnectActionPanel(
    state: SpotifyConnectionState,
    accent: Color,
    isSpotifyInstalled: Boolean,
    onConnect: () -> Unit,
    onOpenSpotify: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.08f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = connectionHint(state),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.68f),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (state is SpotifyConnectionState.Connecting) {
                LinearWavyProgressIndicator(
                    modifier = Modifier.width(140.dp),
                    color = Color.White
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FilledTonalButton(
                        onClick = onConnect,
                        modifier = Modifier.weight(1f).height(44.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color.White.copy(alpha = 0.16f),
                            contentColor = Color.White
                        )
                    ) {
                        Text(stringResource(R.string.playback_action_reconnect), maxLines = 1)
                    }
                    if (isSpotifyInstalled) {
                        Button(
                            onClick = onOpenSpotify,
                            modifier = Modifier.weight(1f).height(44.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accent,
                                contentColor = readableOn(accent)
                            )
                        ) {
                            Text(stringResource(R.string.playback_action_open_spotify), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

internal data class AlbumPalette(
    val deep: Color,
    val mid: Color,
    val accent: Color
)

private val paletteCache = androidx.collection.LruCache<Int, AlbumPalette>(20)

internal fun albumPalette(bitmap: Bitmap?): AlbumPalette {
    val defaultPalette = AlbumPalette(
        deep = Color(0xFF111827),
        mid = Color(0xFF243B55),
        accent = Color(0xFF6D7DFF)
    )
    if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
        return defaultPalette
    }
    val key = System.identityHashCode(bitmap)
    paletteCache.get(key)?.let { return it }

    var softCopy: Bitmap? = null
    val readable = try {
        if (bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { softCopy = it } ?: return defaultPalette
        } else bitmap
    } catch (_: Exception) {
        return defaultPalette
    }

    return try {
        val stepX = (readable.width / 18).coerceAtLeast(1)
        val stepY = (readable.height / 18).coerceAtLeast(1)
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0L

        var y = 0
        while (y < readable.height) {
            var x = 0
            while (x < readable.width) {
                val pixel = readable.getPixel(x, y)
                r += android.graphics.Color.red(pixel)
                g += android.graphics.Color.green(pixel)
                b += android.graphics.Color.blue(pixel)
                count++
                x += stepX
            }
            y += stepY
        }

        if (count == 0L) return defaultPalette
        val avgR = (r / count).toInt()
        val avgG = (g / count).toInt()
        val avgB = (b / count).toInt()
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV(avgR, avgG, avgB, hsv)
        hsv[1] = hsv[1].coerceAtLeast(0.35f)
        hsv[2] = hsv[2].coerceIn(0.65f, 0.92f)
        val vibrantAccent = Color(android.graphics.Color.HSVToColor(hsv))
        val result = AlbumPalette(
            deep = Color(avgR / 255f * 0.52f, avgG / 255f * 0.52f, avgB / 255f * 0.52f),
            mid = Color(avgR / 255f * 0.72f, avgG / 255f * 0.72f, avgB / 255f * 0.72f),
            accent = vibrantAccent
        )
        paletteCache.put(key, result)
        result
    } catch (_: Exception) {
        defaultPalette
    } finally {
        softCopy?.recycle()
    }
}

@Composable
private fun rememberIsSpotifyInstalled(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember {
        context.packageManager.getLaunchIntentForPackage("com.spotify.music") != null
    }
}

@Composable
private fun connectionHint(state: SpotifyConnectionState): String = when (state) {
    is SpotifyConnectionState.Connecting -> stringResource(R.string.playback_hint_connecting)
    SpotifyConnectionState.SpotifyNotInstalled -> stringResource(R.string.playback_hint_not_installed)
    SpotifyConnectionState.SpotifyNotLoggedIn -> stringResource(R.string.playback_hint_not_logged_in)
    is SpotifyConnectionState.Error -> stringResource(R.string.playback_hint_error, state.message)
    SpotifyConnectionState.Disconnected -> stringResource(R.string.playback_hint_disconnected)
    SpotifyConnectionState.Connected -> ""
}

private fun readableOn(color: Color): Color {
    val luminance = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
    return if (luminance > 0.55f) Color.Black else Color.White
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyricDisplaySettingsSheet(
    onDismiss: () -> Unit
) {
    // Alignment and blur live in the player menu's quick tiles; only what has no
    // other home is here.
    val currentDim by LyricDisplayPreferences.dimLevel

    SpotifyLyricProxyTheme(forceDark = true) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            scrimColor = Color.Black.copy(alpha = 0.18f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = stringResource(R.string.lyric_settings_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.lyric_settings_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                val currentSp = LyricDisplayPreferences.fontSizeCurrent.value
                Column {
                    Text(
                        text = stringResource(R.string.lyric_settings_font_size, "${currentSp.toInt()}sp"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = currentSp,
                        onValueChange = { LyricDisplayPreferences.setFontSizeCurrent(it, persist = false) },
                        onValueChangeFinished = { LyricDisplayPreferences.setFontSizeCurrent(LyricDisplayPreferences.fontSizeCurrent.value, persist = true) },
                        valueRange = 12f..36f,
                        steps = 23
                    )
                }

                Column {
                    Text(
                        text = stringResource(R.string.lyric_settings_dim_level),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val dimLabels = listOf(
                        "low" to stringResource(R.string.lyric_settings_dim_low),
                        "medium" to stringResource(R.string.lyric_settings_dim_medium),
                        "high" to stringResource(R.string.lyric_settings_dim_high)
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        dimLabels.forEachIndexed { index, (value, label) ->
                            SegmentedButton(
                                selected = currentDim == value,
                                onClick = { LyricDisplayPreferences.setDimLevel(value) },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = dimLabels.size),
                                label = { Text(label, maxLines = 1) }
                            )
                        }
                    }
                }

                val lineGap = LyricDisplayPreferences.lineSpacing.value
                Column {
                    Text(
                        text = stringResource(R.string.lyric_settings_line_spacing, "${lineGap.toInt()}dp"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = lineGap,
                        onValueChange = { LyricDisplayPreferences.setLineSpacing(it, persist = false) },
                        onValueChangeFinished = { LyricDisplayPreferences.setLineSpacing(LyricDisplayPreferences.lineSpacing.value, persist = true) },
                        valueRange = 0f..30f,
                        steps = 14
                    )
                }

                val coverScale = LyricDisplayPreferences.coverScale.value
                Column {
                    Text(
                        text = stringResource(R.string.lyric_settings_cover_size),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = coverScale,
                        onValueChange = { LyricDisplayPreferences.setCoverScale(it, persist = false) },
                        onValueChangeFinished = { LyricDisplayPreferences.setCoverScale(LyricDisplayPreferences.coverScale.value, persist = true) },
                        valueRange = 0f..1f
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.lyric_settings_show_next_up),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    MaterialSwitch(
                        checked = LyricDisplayPreferences.showNextUp.value,
                        onCheckedChange = LyricDisplayPreferences::setShowNextUp
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    FilledTonalButton(onClick = onDismiss) {
                        Text(stringResource(R.string.lyric_settings_done))
                    }
                }
            }
        }
    }
}
