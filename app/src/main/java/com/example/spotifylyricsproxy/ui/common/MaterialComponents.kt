package com.example.spotifylyricsproxy.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.ui.theme.AppTheme
import com.example.spotifylyricsproxy.ui.theme.tabular
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTopBar(
    title: String,
    onBack: () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    useMedium: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val colors = TopAppBarDefaults.topAppBarColors(
        containerColor = MaterialTheme.colorScheme.surface,
        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
    )
    val navIcon: @Composable () -> Unit = {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.correction_back)
            )
        }
    }
    if (useMedium) {
        MediumTopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = navIcon,
            actions = actions,
            colors = colors,
            scrollBehavior = scrollBehavior
        )
    } else {
        TopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = navIcon,
            actions = actions,
            colors = colors,
            scrollBehavior = scrollBehavior
        )
    }
}

@Composable
fun ExpressiveSectionTitle(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp)
    )
}

fun expressiveGroupShape(
    index: Int,
    count: Int,
    outer: Dp = 20.dp,
    inner: Dp = 4.dp
): RoundedCornerShape {
    if (count <= 1) return RoundedCornerShape(outer)
    return when (index) {
        0 -> RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        count - 1 -> RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
        else -> RoundedCornerShape(inner)
    }
}

@Composable
fun ExpressiveGroupItem(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = expressiveGroupShape(index = index, count = count)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Column(content = content)
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Column(content = content)
        }
    }
}

@Composable
fun MaterialOffsetStepper(
    offsetMs: Long,
    onChange: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Surface(
            onClick = {
                Haptics.tick(view)
                onChange(-100)
            },
            modifier = Modifier.size(32.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Remove, contentDescription = "-0.1s", modifier = Modifier.size(16.dp))
            }
        }
        Text(
            text = String.format(Locale.US, "%+.1f s", offsetMs / 1000f).replace("+0.0", "0.0"),
            style = MaterialTheme.typography.labelLarge.tabular(),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 48.dp)
        )
        Surface(
            onClick = {
                Haptics.tick(view)
                onChange(100)
            },
            modifier = Modifier.size(32.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Add, contentDescription = "+0.1s", modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
fun sourceDisplayLabel(source: String): String? = when (source) {
    "" -> null
    "cache" -> stringResource(R.string.lyric_source_cache)
    "lrclib" -> stringResource(R.string.lyric_source_lrclib)
    "netease" -> stringResource(R.string.lyric_source_netease)
    "qqmusic" -> stringResource(R.string.lyric_source_qqmusic)
    "kugou" -> stringResource(R.string.lyric_source_kugou)
    "amll" -> "AMLL"
    "manual" -> stringResource(R.string.lyric_source_manual)
    else -> source
}

@Composable
fun SourceBadge(
    source: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer
) {
    val label = sourceDisplayLabel(source) ?: return
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val icon = when (source) {
                "cache" -> Icons.Rounded.Storage
                "lrclib" -> Icons.Rounded.Public
                "manual" -> Icons.Rounded.Edit
                else -> Icons.Rounded.Lyrics
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(12.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1
            )
        }
    }
}

@Composable
fun lyricCacheStatusColor(status: String): Color = when (status) {
    "success" -> AppTheme.extendedColors.success
    "plain_only" -> AppTheme.extendedColors.warning
    "failed" -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun lyricCacheStatusLabel(status: String): String = when (status) {
    "success" -> stringResource(R.string.cache_filter_synced)
    "plain_only" -> stringResource(R.string.cache_filter_plain)
    "not_found" -> stringResource(R.string.cache_filter_not_found)
    "failed" -> stringResource(R.string.cache_filter_failed)
    else -> status
}

@Composable
fun StatusBadge(
    status: String,
    modifier: Modifier = Modifier
) {
    val (bg, fg) = when (status) {
        "success" -> AppTheme.extendedColors.successContainer to AppTheme.extendedColors.onSuccessContainer
        "plain_only" -> AppTheme.extendedColors.warningContainer to AppTheme.extendedColors.onWarningContainer
        "failed" -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = bg,
        contentColor = fg
    ) {
        Text(
            text = lyricCacheStatusLabel(status),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1
        )
    }
}

@Composable
fun MaterialSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        thumbContent = if (checked) {
            {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize)
                )
            }
        } else null
    )
}

/**
 * Material 3 Expressive indeterminate wavy progress bar.
 */
@Composable
fun LinearWavyProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    strokeWidth: Dp = 4.dp,
    amplitude: Dp = 3.dp,
    wavelength: Dp = 32.dp
) {
    val transition = rememberInfiniteTransition(label = "wavyLinearIndet")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "wavyPhase"
    )
    val path = remember { Path() }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(amplitude * 2 + strokeWidth + 2.dp)
    ) {
        val strokePx = strokeWidth.toPx()
        val ampPx = amplitude.toPx()
        val wavePx = wavelength.toPx().coerceAtLeast(1f)
        val pad = strokePx / 2f
        val startX = pad
        val endX = (size.width - pad).coerceAtLeast(startX)
        val centerY = size.height / 2f
        val step = 3f
        path.reset()
        var x = startX
        var first = true
        while (x <= endX) {
            val y = centerY + ampPx * sin((x / wavePx) * (2f * PI).toFloat() - phase)
            if (first) {
                path.moveTo(x, y)
                first = false
            } else {
                path.lineTo(x, y)
            }
            x += step
        }
        val endY = centerY + ampPx * sin((endX / wavePx) * (2f * PI).toFloat() - phase)
        path.lineTo(endX, endY)
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * Material 3 Expressive determinate wavy progress bar with a trailing track and stop dot.
 */
@Composable
fun LinearWavyProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    strokeWidth: Dp = 4.dp,
    amplitude: Dp = 3.dp,
    wavelength: Dp = 32.dp
) {
    val transition = rememberInfiniteTransition(label = "wavyLinearDet")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "wavyDetPhase"
    )
    val path = remember { Path() }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(amplitude * 2 + strokeWidth + 2.dp)
    ) {
        val p = progress().coerceIn(0f, 1f)
        val strokePx = strokeWidth.toPx()
        val pad = strokePx / 2f
        val totalStart = pad
        val totalEnd = (size.width - pad).coerceAtLeast(totalStart)
        val totalLen = (totalEnd - totalStart).coerceAtLeast(1f)
        val centerY = size.height / 2f
        val gapPx = 6.dp.toPx()
        val activeEnd = totalStart + totalLen * p

        val trackStart = if (p > 0.01f) (activeEnd + gapPx).coerceAtMost(totalEnd) else totalStart
        if (trackStart < totalEnd) {
            drawLine(
                color = trackColor,
                start = Offset(trackStart, centerY),
                end = Offset(totalEnd, centerY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }
        if (p < 0.98f) {
            drawCircle(
                color = color,
                radius = strokePx / 2f,
                center = Offset(totalEnd, centerY)
            )
        }
        if (p > 0.01f) {
            val ampFactor = when {
                p < 0.05f -> p / 0.05f
                p > 0.96f -> ((1f - p) / 0.04f).coerceIn(0f, 1f)
                else -> 1f
            }
            val ampPx = amplitude.toPx() * ampFactor
            val wavePx = wavelength.toPx().coerceAtLeast(1f)
            val step = 3f
            path.reset()
            var x = totalStart
            var first = true
            while (x <= activeEnd) {
                val y = centerY + ampPx * sin((x / wavePx) * (2f * PI).toFloat() - phase)
                if (first) {
                    path.moveTo(x, y)
                    first = false
                } else {
                    path.lineTo(x, y)
                }
                x += step
            }
            val endY = centerY + ampPx * sin((activeEnd / wavePx) * (2f * PI).toFloat() - phase)
            path.lineTo(activeEnd, endY)
            drawPath(
                path = path,
                color = color,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

/**
 * Compact circular wavy loader for icon slots and action buttons.
 */
@Composable
fun CircularWavyProgressIndicator(
    modifier: Modifier = Modifier.size(32.dp),
    color: Color = MaterialTheme.colorScheme.primary,
    strokeWidth: Dp = 3.dp,
    lobes: Int = 6
) {
    val transition = rememberInfiniteTransition(label = "wavyCircular")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "wavyRot"
    )
    val path = remember { Path() }
    Canvas(modifier = modifier) {
        val strokePx = strokeWidth.toPx()
        val ampPx = (strokePx * 0.42f).coerceAtLeast(1.dp.toPx())
        val baseR = (size.minDimension / 2f - strokePx / 2f - ampPx).coerceAtLeast(2f)
        val cx = size.width / 2f
        val cy = size.height / 2f
        val sweep = (260f / 180f) * PI.toFloat()
        val steps = 48
        path.reset()
        for (i in 0..steps) {
            val theta = rotation + (i.toFloat() / steps) * sweep
            val r = baseR + ampPx * sin(lobes * (theta - rotation))
            val x = cx + r * cos(theta)
            val y = cy + r * sin(theta)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}
