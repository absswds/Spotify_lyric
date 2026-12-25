package com.example.spotifylyricsproxy.ui.playback

import androidx.compose.ui.platform.LocalView
import com.example.spotifylyricsproxy.ui.common.Haptics
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import com.example.spotifylyricsproxy.ui.theme.tabular
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.key
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.spotify.remote.SpotifyConnectionState
import com.example.spotifylyricsproxy.spotify.remote.SpotifyTrackInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Buttons: bare icons, no circle; press feedback is scale + fade
// ---------------------------------------------------------------------------

@Composable
internal fun BareIconButton(
    onClick: () -> Unit,
    size: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.82f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
        label = "bareIconScale"
    )
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = when {
                    !enabled -> 0.3f
                    pressed -> 0.7f
                    else -> 1f
                }
            }
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = false, color = Color.White),
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
internal fun PlayPauseGlyph(isPlaying: Boolean, size: Dp, color: Color = Color.White) {
    if (isPlaying) {
        Icon(
            imageVector = Icons.Rounded.Pause,
            contentDescription = stringResource(R.string.playback_cd_play),
            modifier = Modifier.size(size * 1.15f),
            tint = color
        )
    } else {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = stringResource(R.string.playback_cd_play),
            modifier = Modifier.size(size * 1.2f),
            tint = color
        )
    }
}

/**
 * Track header with title/artist on left and compact transport controls on right.
 */
@Composable
fun ImmersiveTrackHeader(
    trackInfo: SpotifyTrackInfo,
    connectionState: SpotifyConnectionState,
    isPlaying: Boolean,
    isConnected: Boolean,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = trackInfo.title.ifEmpty { stringResource(R.string.playback_title_waiting) },
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2000)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (trackInfo.artist.isNotEmpty()) {
                    listOf(trackInfo.artist, trackInfo.album)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                } else {
                    if (connectionState is SpotifyConnectionState.Connected)
                        stringResource(R.string.playback_subtitle_waiting)
                    else
                        stringResource(R.string.playback_subtitle_connect_prompt)
                },
                fontSize = 16.sp,
                color = Color.White.copy(alpha = 0.6f),
                maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2000)
            )
        }

        Row(
            modifier = Modifier.coachTarget("play"),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BareIconButton(onClick = onSkipPrevious, size = 44.dp, enabled = isConnected) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = stringResource(R.string.playback_cd_previous),
                    modifier = Modifier.size(30.dp),
                    tint = Color.White
                )
            }
            BareIconButton(onClick = onPlayPause, size = 48.dp, enabled = isConnected) {
                PlayPauseGlyph(isPlaying = isPlaying, size = 28.dp)
            }
            BareIconButton(onClick = onSkipNext, size = 44.dp, enabled = isConnected) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = stringResource(R.string.playback_cd_next),
                    modifier = Modifier.size(30.dp),
                    tint = Color.White
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Seek controls
// ---------------------------------------------------------------------------

/**
 * Portrait scrubber: one permanent Canvas node that expands into a capsule while scrubbing.
 * The whole row accepts touches; the idle line is too thin to aim at.
 */
@Composable
fun ImmersiveSeekControl(
    estimatedPositionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    if (durationMs <= 0) return

    val playbackProgress = (estimatedPositionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubProgress by remember { mutableFloatStateOf(playbackProgress) }
    var dragStartProgress by remember { mutableFloatStateOf(0f) }
    var dragDistancePx by remember { mutableFloatStateOf(0f) }
    var collapseJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val expansion by animateFloatAsState(
        targetValue = if (isScrubbing) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 380f),
        label = "scrubberExpand"
    )

    fun collapseAfter(ms: Long) {
        collapseJob?.cancel()
        collapseJob = scope.launch {
            delay(ms)
            isScrubbing = false
        }
    }
    LaunchedEffect(playbackProgress) {
        if (!isScrubbing) scrubProgress = playbackProgress
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .requiredHeight(48.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            collapseJob?.cancel()
                            isScrubbing = true
                            dragStartProgress = scrubProgress
                            dragDistancePx = 0f
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            dragDistancePx += dragAmount
                            val w = size.width.coerceAtLeast(1)
                            scrubProgress = (dragStartProgress + dragDistancePx / w).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            Haptics.confirm(view)
                            onSeek((scrubProgress * durationMs).toLong())
                            collapseAfter(650)
                        },
                        onDragCancel = { collapseAfter(650) }
                    )
                }
                .pointerInput(durationMs) {
                    detectTapGestures {
                        // Tap expands only; the playhead is preserved and no seek is sent.
                        isScrubbing = true
                        collapseAfter(1200)
                    }
                }
        ) {
            val idleWidth = 92.dp.toPx()
            val fullWidth = size.width
            val shellWidth = idleWidth + (fullWidth - idleWidth) * expansion
            val shellLeft = (fullWidth - shellWidth) / 2f
            val shellHeight = 28.dp.toPx() + 16.dp.toPx() * expansion
            val shellTop = (size.height - shellHeight) / 2f

            if (expansion > 0.01f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = (0.17f * expansion).coerceIn(0f, 1f)),
                    topLeft = Offset(shellLeft, shellTop),
                    size = Size(shellWidth, shellHeight),
                    cornerRadius = CornerRadius(shellHeight / 2f)
                )
            }

            val sideSpace = 96.dp.toPx() * expansion
            val trackLeft = shellLeft + sideSpace / 2f
            val trackWidth = (shellWidth - sideSpace).coerceAtLeast(1f)
            val trackHeight = 3.dp.toPx() + 1.dp.toPx() * expansion
            val trackTop = (size.height - trackHeight) / 2f
            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = Offset(trackLeft, trackTop),
                size = Size(trackWidth, trackHeight),
                cornerRadius = CornerRadius(trackHeight / 2f)
            )
            drawRoundRect(
                color = Color.White.copy(alpha = 0.88f),
                topLeft = Offset(trackLeft, trackTop),
                size = Size(trackWidth * scrubProgress, trackHeight),
                cornerRadius = CornerRadius(trackHeight / 2f)
            )
        }

        if (expansion > 0.01f) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .alpha(expansion.coerceIn(0f, 1f)),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formatMs((scrubProgress * durationMs).toLong()),
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = Color.White.copy(alpha = 0.72f)
                )
                Text(
                    text = formatMs(durationMs),
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = Color.White.copy(alpha = 0.72f)
                )
            }
        }
    }
}

/**
 * Material 3 styled progress bar: a hairline that swells while held, elapsed / remaining below.
 * Tap anywhere to jump, or drag; the seek is sent on release.
 */
@Composable
internal fun PlayerProgressBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    idleThickness: Dp = 5.dp,
    dragThickness: Dp = 9.dp,
    timeFontSize: TextUnit = 11.sp
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val view = LocalView.current
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val fraction = dragFraction ?: (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    val thickness by animateDpAsState(
        targetValue = if (dragFraction != null) dragThickness * scale else idleThickness * scale,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "progressThickness"
    )
    val canvasHeight = maxOf(24.dp * scale, dragThickness * scale + 14.dp)

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(canvasHeight)
                .pointerInput(durationMs) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        var f = (down.position.x / width).coerceIn(0f, 1f)
                        dragFraction = f
                        down.consume()
                        var completedNormally = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                completedNormally = !change.isConsumed
                                break
                            }
                            if (change.isConsumed) break
                            f = (change.position.x / width).coerceIn(0f, 1f)
                            dragFraction = f
                            change.consume()
                        }
                        if (completedNormally && durationMs > 0) {
                            Haptics.confirm(view)
                            onSeek((f * durationMs).toLong())
                        }
                        dragFraction = null
                    }
                }
        ) {
            val h = thickness.toPx()
            val top = (size.height - h) / 2f
            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = Offset(0f, top),
                size = Size(size.width, h),
                cornerRadius = CornerRadius(h / 2f)
            )
            drawRoundRect(
                color = Color.White.copy(alpha = if (dragFraction != null) 1f else 0.78f),
                topLeft = Offset(0f, top),
                size = Size(size.width * fraction, h),
                cornerRadius = CornerRadius(h / 2f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val shownMs = (fraction * durationMs).toLong()
            val timeColor = Color.White.copy(alpha = if (dragFraction != null) 0.9f else 0.5f)
            BouncyTime(formatMs(shownMs), timeFontSize * scale, timeColor)
            BouncyTime("-" + formatMs((durationMs - shownMs).coerceAtLeast(0L)), timeFontSize * scale, timeColor)
        }
    }
}

internal fun formatMs(ms: Long): String {
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

/**
 * Time label whose changing digits roll, after Lyricify: the old digit slides up and
 * out while blurring and fading, the new one rises from below and sharpens into place.
 * Tabular figures keep the width steady.
 */
@Composable
private fun BouncyTime(text: String, fontSize: TextUnit, color: Color) {
    val style = TextStyle(fontSize = fontSize, color = color, fontFeatureSettings = "tnum")
    Row {
        // Key by position from the right so "9:59" -> "10:00" keeps the seconds aligned.
        text.forEachIndexed { i, ch ->
            key(text.length - i) {
                AnimatedContent(
                    targetState = ch,
                    transitionSpec = {
                        val ease = tween<IntOffset>(380, easing = FastOutSlowInEasing)
                        (slideInVertically(ease) { it / 2 } + fadeIn(tween(300)))
                            .togetherWith(slideOutVertically(ease) { -it / 2 } + fadeOut(tween(260)))
                            .using(SizeTransform(clip = false))
                    },
                    label = "timeDigit"
                ) { c ->
                    val blur by transition.animateDp(
                        transitionSpec = { tween(380) },
                        label = "digitBlur"
                    ) { state -> if (state == EnterExitState.Visible) 0.dp else 2.5.dp }
                    Text(
                        c.toString(),
                        style = style,
                        modifier = if (blur > 0.dp) Modifier.blur(blur, BlurredEdgeTreatment.Unbounded) else Modifier
                    )
                }
            }
        }
    }
}
