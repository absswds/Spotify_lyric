package com.example.spotifylyricsproxy.ui.playback

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.spotify.remote.RepeatMode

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
internal fun PhonePortraitLayout(state: PlayerUiState, actions: PlayerActions) {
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
internal fun PhoneLandscapeLayout(state: PlayerUiState, actions: PlayerActions) {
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
internal fun SplitPlayerLayout(state: PlayerUiState, actions: PlayerActions, scale: Float) {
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
internal fun TabletPortraitLayout(state: PlayerUiState, actions: PlayerActions) {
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
