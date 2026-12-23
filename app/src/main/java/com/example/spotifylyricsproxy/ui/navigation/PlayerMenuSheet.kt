package com.example.spotifylyricsproxy.ui.navigation

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FormatAlignCenter
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.ui.common.ExpressiveGroupItem
import com.example.spotifylyricsproxy.ui.common.ExpressiveSectionTitle
import com.example.spotifylyricsproxy.ui.common.Haptics
import com.example.spotifylyricsproxy.ui.common.MaterialOffsetStepper
import com.example.spotifylyricsproxy.ui.common.SourceBadge
import com.example.spotifylyricsproxy.ui.playback.LyricDisplayPreferences
import com.example.spotifylyricsproxy.ui.playback.PlaybackViewModel
import com.example.spotifylyricsproxy.ui.playback.coachTarget
import com.example.spotifylyricsproxy.ui.theme.AppTheme
import com.example.spotifylyricsproxy.ui.theme.ExpressiveShapes
import com.example.spotifylyricsproxy.ui.theme.SpotifyLyricProxyTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Material 3 modal side sheet opened from the player's more button: now-playing summary,
 * quick lyric toggles, per-song timing, and entry points to every secondary page.
 * Supports both progress-tracked Predictive Back and direct horizontal drag-to-dismiss.
 */
@Composable
fun PlayerMenuSheet(
    visible: Boolean,
    viewModel: PlaybackViewModel,
    onDismiss: () -> Unit,
    onOpenPage: (NavRoute) -> Unit,
    onOpenLyricDisplay: () -> Unit
) {
    val sheetWidth = if (LocalConfiguration.current.smallestScreenWidthDp >= 600) 400.dp else 330.dp
    val sheetWidthPx = with(LocalDensity.current) { sheetWidth.toPx() }
    val backProgress = remember { Animatable(0f) }
    val dragOffsetPx = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    LaunchedEffect(visible) {
        if (visible) {
            backProgress.snapTo(0f)
            dragOffsetPx.snapTo(0f)
        }
    }

    PredictiveBackHandler(enabled = visible) { progress ->
        var thresholdHapticFired = false
        try {
            progress.collect { event ->
                backProgress.snapTo(event.progress.coerceIn(0f, 1f))
                if (!thresholdHapticFired && event.progress >= 0.15f) {
                    thresholdHapticFired = true
                    Haptics.gestureThreshold(view)
                }
            }
            Haptics.confirm(view)
            onDismiss()
        } catch (e: CancellationException) {
            scope.launch { backProgress.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 420f)) }
            throw e
        }
    }

    val dragProgress = (dragOffsetPx.value / sheetWidthPx).coerceIn(0f, 1f)
    val combinedDismissProgress = maxOf(backProgress.value, dragProgress)

    SpotifyLyricProxyTheme(forceDark = true) {
        AnimatedVisibility(visible = visible, enter = fadeIn(tween(220)), exit = fadeOut(tween(200))) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f * (1f - combinedDismissProgress)))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            )
        }

        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(spring(dampingRatio = 0.82f, stiffness = 380f)) { it } + fadeIn(tween(160)),
            exit = slideOutHorizontally(tween(220)) { it } + fadeOut(tween(180))
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                Surface(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(sheetWidth)
                        .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
                        .padding(10.dp)
                        .graphicsLayer {
                            val p = backProgress.value
                            val scale = 1f - 0.06f * p
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(1f, 0.5f)
                            translationX = dragOffsetPx.value + p * sheetWidthPx * 0.32f
                            alpha = 1f - 0.25f * p
                        }
                        .draggable(
                            orientation = Orientation.Horizontal,
                            state = rememberDraggableState { delta ->
                                scope.launch {
                                    dragOffsetPx.snapTo((dragOffsetPx.value + delta).coerceAtLeast(0f))
                                }
                            },
                            onDragStopped = { velocity ->
                                if (dragOffsetPx.value > sheetWidthPx * 0.28f || velocity > 900f) {
                                    Haptics.confirm(view)
                                    onDismiss()
                                } else {
                                    scope.launch {
                                        dragOffsetPx.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 420f))
                                    }
                                }
                            }
                        ),
                    shape = ExpressiveShapes.LargeIncreased,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp)
                    ) {
                        MenuContent(viewModel, onOpenPage, onOpenLyricDisplay)
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.MenuContent(
    viewModel: PlaybackViewModel,
    onOpenPage: (NavRoute) -> Unit,
    onOpenLyricDisplay: () -> Unit
) {
    val track by viewModel.currentTrack.collectAsStateWithLifecycle()
    val albumArt by viewModel.albumArt.collectAsStateWithLifecycle()
    val source by viewModel.lyricSource.collectAsStateWithLifecycle()
    val offsetMs by viewModel.currentOffsetMs.collectAsStateWithLifecycle()
    val alignment by LyricDisplayPreferences.alignment
    val blurEnabled by LyricDisplayPreferences.blurEnabled
    val wordByWord by LyricDisplayPreferences.wordByWord
    val lyricLines by viewModel.parsedLyrics.collectAsStateWithLifecycle()
    val hasWordTiming = remember(lyricLines) { lyricLines.any { it.words.isNotEmpty() } }

    // Now playing card
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                albumArt?.let {
                    Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp)
            ) {
                Text(
                    text = track.title.ifEmpty { stringResource(R.string.playback_title_waiting) },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (track.artist.isNotBlank()) {
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val otherDevice by viewModel.otherDevicePlaying.collectAsStateWithLifecycle()
                if (otherDevice) {
                    Text(
                        text = stringResource(R.string.menu_other_device_sync),
                        style = MaterialTheme.typography.labelSmall,
                        color = AppTheme.extendedColors.success,
                        maxLines = 1
                    )
                }
            }
            if (source.isNotBlank()) {
                SourceBadge(source = source)
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Quick toggles
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.coachTarget("menu_quick")) {
        val alignStart = alignment == "start"
        QuickTile(
            icon = if (alignStart) Icons.AutoMirrored.Rounded.FormatAlignLeft else Icons.Rounded.FormatAlignCenter,
            label = stringResource(if (alignStart) R.string.lyric_settings_align_left else R.string.lyric_settings_align_center),
            active = true
        ) {
            LyricDisplayPreferences.setAlignment(if (alignStart) "center" else "start")
        }
        QuickTile(Icons.Rounded.BlurOn, stringResource(R.string.menu_quick_blur), blurEnabled) {
            LyricDisplayPreferences.setBlurEnabled(!blurEnabled)
        }
        if (hasWordTiming) {
            QuickTile(Icons.Rounded.TextFields, stringResource(R.string.menu_quick_word_by_word), wordByWord) {
                LyricDisplayPreferences.setWordByWord(!wordByWord)
            }
        }
    }

    ExpressiveSectionTitle(stringResource(R.string.menu_group_lyrics))
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        ExpressiveGroupItem(
            index = 0,
            count = 3,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.coachTarget("menu_research"),
            onClick = { onOpenPage(NavRoute.LyricsCorrection) }
        ) {
            MenuRow(Icons.Rounded.Search, stringResource(R.string.correction_research), stringResource(R.string.menu_research_desc), showChevron = true)
        }
        ExpressiveGroupItem(
            index = 1,
            count = 3,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.coachTarget("menu_offset")
        ) {
            MenuRow(
                icon = Icons.Rounded.Timer,
                title = stringResource(R.string.menu_offset_title),
                subtitle = stringResource(R.string.menu_offset_desc),
                trailing = { MaterialOffsetStepper(offsetMs = offsetMs, onChange = { viewModel.adjustOffset(it) }) }
            )
        }
        ExpressiveGroupItem(
            index = 2,
            count = 3,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.coachTarget("menu_display"),
            onClick = onOpenLyricDisplay
        ) {
            MenuRow(Icons.Rounded.TextFields, stringResource(R.string.nav_lyric_display), stringResource(R.string.menu_display_desc), showChevron = true)
        }
    }

    ExpressiveSectionTitle(stringResource(R.string.menu_group_library))
    Column(
        modifier = Modifier.coachTarget("menu_library"),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        ExpressiveGroupItem(
            index = 0,
            count = 3,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            onClick = { onOpenPage(NavRoute.Playlist) }
        ) {
            MenuRow(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.nav_playlist), stringResource(R.string.menu_playlists_desc), showChevron = true)
        }
        ExpressiveGroupItem(
            index = 1,
            count = 3,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            onClick = { onOpenPage(NavRoute.Precache) }
        ) {
            MenuRow(Icons.Rounded.CloudDownload, stringResource(R.string.nav_precache), stringResource(R.string.menu_precache_desc), showChevron = true)
        }
        ExpressiveGroupItem(
            index = 2,
            count = 3,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            onClick = { onOpenPage(NavRoute.Cache) }
        ) {
            MenuRow(Icons.Rounded.Storage, stringResource(R.string.nav_cache), stringResource(R.string.menu_cache_desc), showChevron = true)
        }
    }

    Spacer(modifier = Modifier.height(14.dp))
    ExpressiveGroupItem(
        index = 0,
        count = 1,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.coachTarget("menu_settings"),
        onClick = { onOpenPage(NavRoute.Settings) }
    ) {
        MenuRow(Icons.Rounded.Settings, stringResource(R.string.nav_settings), stringResource(R.string.menu_settings_desc), showChevron = true)
    }
}

@Composable
private fun RowScope.QuickTile(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, spring(dampingRatio = 0.55f), label = "tileScale")
    val view = LocalView.current
    Surface(
        onClick = {
            Haptics.tick(view)
            onClick()
        },
        modifier = Modifier
            .weight(1f)
            .graphicsLayer { scaleX = scale; scaleY = scale },
        shape = MaterialTheme.shapes.large,
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        interactionSource = interaction
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, null, Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    showChevron: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.size(34.dp),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(18.dp))
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        when {
            trailing != null -> trailing()
            showChevron -> Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
