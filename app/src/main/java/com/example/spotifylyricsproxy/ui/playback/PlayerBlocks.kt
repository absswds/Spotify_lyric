package com.example.spotifylyricsproxy.ui.playback

import androidx.compose.foundation.basicMarquee
import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.example.spotifylyricsproxy.ui.theme.SpotifyLyricProxyTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.spotify.remote.RepeatMode
import com.example.spotifylyricsproxy.spotify.remote.SpotifyConnectionState
import com.example.spotifylyricsproxy.spotify.remote.SpotifyTrackInfo

// ---------------------------------------------------------------------------
// Building blocks
// ---------------------------------------------------------------------------

@Composable
internal fun PlayerBackground(state: PlayerUiState) {
    MeshGradientBackground(albumArt = state.albumArt, palette = state.palette, animate = state.isPlaying)
    // A light left→right veil keeps the lyric column calm without flattening the colours.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.08f), Color.Black.copy(alpha = 0.24f))))
    )
}

@Composable
internal fun PlayerLyrics(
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
internal fun NowPlayingBlock(state: PlayerUiState, actions: PlayerActions, coverSize: Dp, scale: Float) {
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
internal fun ReadPosition(position: () -> Long, content: @Composable (Long) -> Unit) {
    content(position())
}

@Composable
internal fun LiveProgressBar(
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
internal fun AlbumCover(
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
internal fun TrackMeta(trackInfo: SpotifyTrackInfo, scale: Float, centered: Boolean = false) {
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
internal fun TransportRow(state: PlayerUiState, actions: PlayerActions, scale: Float) {
    TransportButtons(state, actions, scale)
    NextUpLine(state, scale)
}

/** "Next: title · artist" under the controls, when the queue is known. */
@Composable
internal fun NextUpLine(state: PlayerUiState, scale: Float = 1f) {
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
internal fun ModeToggle(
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
internal fun PlayerChrome(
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
internal fun Modifier.fadingEdges(top: Float, bottom: Float): Modifier = this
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

@Composable
internal fun rememberIsSpotifyInstalled(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember {
        context.packageManager.getLaunchIntentForPackage("com.spotify.music") != null
    }
}

@Composable
internal fun connectionHint(state: SpotifyConnectionState): String = when (state) {
    is SpotifyConnectionState.Connecting -> stringResource(R.string.playback_hint_connecting)
    SpotifyConnectionState.SpotifyNotInstalled -> stringResource(R.string.playback_hint_not_installed)
    SpotifyConnectionState.SpotifyNotLoggedIn -> stringResource(R.string.playback_hint_not_logged_in)
    is SpotifyConnectionState.Error -> stringResource(R.string.playback_hint_error, state.message)
    SpotifyConnectionState.Disconnected -> stringResource(R.string.playback_hint_disconnected)
    SpotifyConnectionState.Connected -> ""
}

internal fun readableOn(color: Color): Color {
    val luminance = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
    return if (luminance > 0.55f) Color.Black else Color.White
}
