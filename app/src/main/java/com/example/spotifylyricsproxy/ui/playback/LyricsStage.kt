package com.example.spotifylyricsproxy.ui.playback

import androidx.compose.ui.platform.LocalView
import com.example.spotifylyricsproxy.core.ChineseConverter
import com.example.spotifylyricsproxy.ui.common.Haptics
import com.example.spotifylyricsproxy.ui.common.LinearWavyProgressIndicator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.shape.CircleShape
import com.example.spotifylyricsproxy.ui.theme.DarkExtendedColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.key
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.lyrics.LyricStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.geometry.Rect
import com.example.spotifylyricsproxy.core.model.LyricWord
import kotlin.math.abs
import androidx.compose.runtime.rememberUpdatedState
import kotlin.math.sin

/**
 * Convert Chinese text between simplified and traditional forms based on [targetForm].
 * - "traditional": converts simplified→traditional
 * - "simplified": converts traditional→simplified
 * - anything else: no-op
 */
internal fun convertChineseForm(text: String, targetForm: String): String = when (targetForm) {
    "traditional" -> ChineseConverter.toTraditional(text)
    "simplified" -> ChineseConverter.toSimplified(text)
    else -> text
}

// ---------------------------------------------------------------------------
// Lyrics
// ---------------------------------------------------------------------------

private const val USER_SCROLL_HOLD_MS = 3000L

/**
 * Position for the sweep, sampled from the continuous playback clock once per frame.
 * Re-anchoring on the 300 ms ticks made the sweep hitch backwards a few frames every
 * tick; reading the clock directly keeps it strictly linear.
 */
@Composable
private fun rememberSmoothPosition(isPlaying: Boolean, clock: () -> Long): () -> Long {
    val live = rememberUpdatedState(clock)
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isPlaying) {
        while (isPlaying) frame = withFrameMillis { it }
    }
    return remember {
        {
            frame // read so every frame invalidates the draw that calls this
            live.value()
        }
    }
}

/**
 * Lyrics list with Apple-Music-style behaviour:
 * - the current line springs up and a soft-edged glow sweeps across it as it is sung
 *   (timed over the line's duration by rendered width), and the list follows it
 *   with a soft spring scroll;
 * - other lines fade and blur more the further they are from the current one;
 * - dragging the list pauses following; it resumes after [USER_SCROLL_HOLD_MS]
 *   or immediately via the "back to current line" pill.
 */
@Composable
fun ImmersiveLyricsBlock(
    currentLine: LrcLine?,
    allLines: List<LrcLine>,
    status: LyricStatus,
    translatedLine: String?,
    isTranslationEnabled: Boolean,
    isPlaying: Boolean,
    /** Live lyric-time clock, read once per frame by the sweep (never in composition). */
    positionMs: () -> Long,
    config: LyricDisplayConfig,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    activeLineIndices: Set<Int> = emptySet(),
    lineTranslations: Map<Int, String> = emptyMap(),
    targetTranslationLang: String = "zh",
    onAllowMobileData: () -> Unit = {},
    onDenyMobileData: () -> Unit = {},
    onSearchManually: (() -> Unit)? = null,
    textScale: Float = 1f,
    anchorFraction: Float = 0.28f,
    contentPadding: PaddingValues = PaddingValues(bottom = 24.dp)
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        when (status) {
            is LyricStatus.Idle -> {
                LyricsStatusMessage(stringResource(R.string.playback_lyrics_searching), textScale)
            }
            is LyricStatus.Searching -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LinearWavyProgressIndicator(
                        modifier = Modifier.width(120.dp),
                        color = Color.White.copy(alpha = 0.85f)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    LyricsStatusMessage(stringResource(R.string.playback_lyrics_searching), textScale)
                }
            }
            is LyricStatus.Synced, is LyricStatus.LowConfidence -> {
                if (allLines.isEmpty()) {
                    LyricsStatusMessage(stringResource(R.string.playback_lyrics_not_found), textScale, onSearchManually)
                } else {
                    Column {
                        if (status is LyricStatus.LowConfidence) {
                            Text(
                                text = stringResource(R.string.playback_lyrics_low_confidence),
                                fontSize = 13.sp * textScale,
                                color = DarkExtendedColors.warning,
                                modifier = Modifier
                                    .padding(bottom = 8.dp)
                                    .then(if (onSearchManually != null) Modifier.clickable(onClick = onSearchManually) else Modifier)
                            )
                        }
                        SyncedLyricsList(
                            lines = allLines,
                            currentLine = currentLine,
                            activeLineIndices = activeLineIndices,
                            translatedLine = translatedLine,
                            lineTranslations = lineTranslations,
                            isTranslationEnabled = isTranslationEnabled,
                            targetTranslationLang = targetTranslationLang,
                            isPlaying = isPlaying,
                            positionMs = positionMs,
                            config = config,
                            onSeek = onSeek,
                            textScale = textScale,
                            anchorFraction = anchorFraction,
                            contentPadding = contentPadding
                        )
                    }
                }
            }
            is LyricStatus.MobileDataRestricted -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.mobile_data_restricted),
                        fontSize = 16.sp * textScale,
                        color = Color.White.copy(alpha = 0.6f)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = onAllowMobileData) { Text(stringResource(R.string.mobile_data_allow), color = Color.White) }
                        TextButton(onClick = onDenyMobileData) { Text(stringResource(R.string.mobile_data_deny), color = Color.White.copy(alpha = 0.7f)) }
                    }
                }
            }
            is LyricStatus.PlainOnly, is LyricStatus.NotFound, is LyricStatus.ParseError -> {
                LyricsStatusMessage(stringResource(R.string.playback_lyrics_not_found), textScale, onSearchManually)
            }
            is LyricStatus.Error -> {
                LyricsStatusMessage(stringResource(R.string.playback_lyrics_load_error), textScale, onSearchManually)
            }
        }
    }
}

/**
 * Focused single-line lyric stage for phone landscape (StandBy / desk-card style):
 * renders the active lyric line centered with live word sweep, optional translation,
 * and intro countdown dots without reading per-frame position during composition.
 */
@Composable
internal fun SingleLineLyricStage(
    currentLine: LrcLine?,
    allLines: List<LrcLine>,
    status: LyricStatus,
    translatedLine: String?,
    isTranslationEnabled: Boolean,
    isPlaying: Boolean,
    positionMs: () -> Long,
    config: LyricDisplayConfig,
    fallbackTitle: String,
    onAllowMobileData: () -> Unit,
    onDenyMobileData: () -> Unit,
    onSearchManually: () -> Unit,
    modifier: Modifier = Modifier,
    activeLineIndices: Set<Int> = emptySet()
) {
    val smoothPosition = rememberSmoothPosition(isPlaying, positionMs)
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        when {
            status is LyricStatus.MobileDataRestricted -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.mobile_data_restricted),
                        fontSize = 14.sp,
                        color = Color.White.copy(alpha = 0.7f),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = onAllowMobileData) { Text(stringResource(R.string.mobile_data_allow), color = Color.White) }
                        TextButton(onClick = onDenyMobileData) { Text(stringResource(R.string.mobile_data_deny), color = Color.White.copy(alpha = 0.7f)) }
                    }
                }
            }
            currentLine != null && (status is LyricStatus.Synced || status is LyricStatus.LowConfidence) -> {
                val fontSize = (config.currentLineSp.value * 1.45f).coerceIn(28f, 40f).sp
                val lineStyle = TextStyle(
                    fontSize = fontSize,
                    lineHeight = fontSize * 1.25f,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    letterSpacing = (-0.2).sp
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    AnimatedContent(
                        targetState = currentLine,
                        transitionSpec = {
                            (fadeIn(tween(260)) + slideInVertically(tween(280)) { it / 4 }) togetherWith
                                (fadeOut(tween(180)) + slideOutVertically(tween(220)) { -it / 4 })
                        },
                        label = "deskLyricLine"
                    ) { line ->
                        val timedWords = if (LyricDisplayPreferences.wordByWord.value) line.words else emptyList()
                        val rawText = if (timedWords.isEmpty()) line.text else timedWords.joinToString("") { it.text }
                        val displayText = remember(rawText, config.chineseForm) { convertChineseForm(rawText, config.chineseForm) }
                        val wordRanges = remember(timedWords) { wordCharRanges(timedWords) }
                        if (wordRanges.isNotEmpty() && displayText.length == rawText.length) {
                            SweepText(
                                text = displayText,
                                style = lineStyle,
                                charReveal = { revealedChars(timedWords, wordRanges, smoothPosition()) },
                                wordRanges = wordRanges
                            )
                        } else {
                            Text(
                                text = displayText,
                                style = lineStyle.copy(color = Color.White),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    if (isTranslationEnabled && !translatedLine.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = translatedLine,
                            fontSize = 16.sp,
                            lineHeight = 22.sp,
                            color = Color.White.copy(alpha = 0.72f),
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    val secondaryActive = remember(activeLineIndices, allLines, currentLine) {
                        if (activeLineIndices.size <= 1) null
                        else activeLineIndices.sorted()
                            .mapNotNull { allLines.getOrNull(it) }
                            .firstOrNull { it !== currentLine }
                    }
                    if (secondaryActive != null) {
                        val secDisplay = remember(secondaryActive.text, config.chineseForm) {
                            convertChineseForm(secondaryActive.text, config.chineseForm)
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = secDisplay,
                            fontSize = 20.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.82f),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (status is LyricStatus.LowConfidence) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.playback_lyrics_low_confidence),
                            fontSize = 13.sp,
                            color = DarkExtendedColors.warning,
                            modifier = Modifier.clickable(onClick = onSearchManually)
                        )
                    }
                }
            }
            status is LyricStatus.Synced && allLines.isNotEmpty() && allLines.first().startMs >= INTRO_DOTS_MIN_MS -> {
                IntroCountdownDots(
                    startMs = 0L,
                    endMs = allLines.first().startMs,
                    positionMs = smoothPosition,
                    textScale = 1.1f,
                    alignEnd = false,
                    center = true
                )
            }
            status is LyricStatus.Searching -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LinearWavyProgressIndicator(
                        modifier = Modifier.width(120.dp),
                        color = Color.White.copy(alpha = 0.85f)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.playback_lyrics_searching),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.65f),
                        textAlign = TextAlign.Center
                    )
                }
            }
            status is LyricStatus.NotFound || status is LyricStatus.PlainOnly || status is LyricStatus.ParseError || status is LyricStatus.Error -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable(onClick = onSearchManually)
                ) {
                    Text(
                        text = fallbackTitle.ifEmpty { stringResource(R.string.playback_lyrics_not_found) },
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.correction_research),
                        fontSize = 13.sp,
                        color = Color.White.copy(alpha = 0.6f)
                    )
                }
            }
            else -> {
                Text(
                    text = fallbackTitle.ifEmpty { stringResource(R.string.playback_title_waiting) },
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SyncedLyricsList(
    lines: List<LrcLine>,
    currentLine: LrcLine?,
    activeLineIndices: Set<Int>,
    translatedLine: String?,
    lineTranslations: Map<Int, String>,
    isTranslationEnabled: Boolean,
    targetTranslationLang: String,
    isPlaying: Boolean,
    positionMs: () -> Long,
    config: LyricDisplayConfig,
    onSeek: (Long) -> Unit,
    textScale: Float,
    anchorFraction: Float,
    contentPadding: PaddingValues
) {
    val listState = remember(lines) { LazyListState() }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val currentIndex = currentLine?.let { lines.indexOf(it) } ?: -1
    val effectiveActive = remember(activeLineIndices, currentIndex) {
        if (activeLineIndices.isNotEmpty()) activeLineIndices
        else if (currentIndex >= 0) setOf(currentIndex)
        else emptySet()
    }
    val focusIndex = effectiveActive.minOrNull() ?: currentIndex
    val maxActiveIndex = effectiveActive.maxOrNull() ?: currentIndex
    val smoothPosition = rememberSmoothPosition(isPlaying, positionMs)
    var lastUserScrollAt by remember(lines) { mutableLongStateOf(0L) }
    var browsing by remember(lines) { mutableStateOf(false) }

    // Only real finger drags count as "user browsing"; our own animated scrolls do not.
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                browsing = true
                lastUserScrollAt = android.os.SystemClock.uptimeMillis()
            } else if (interaction is DragInteraction.Stop || interaction is DragInteraction.Cancel) {
                lastUserScrollAt = android.os.SystemClock.uptimeMillis()
            }
        }
    }

    suspend fun followCurrent(immediate: Boolean) {
        if (focusIndex < 0) return
        val anchorPx = (listState.layoutInfo.viewportSize.height * anchorFraction).toInt()
        val visible = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == focusIndex }
        if (visible != null && !immediate) {
            listState.animateScrollBy(
                value = (visible.offset - anchorPx).toFloat(),
                animationSpec = spring(dampingRatio = 0.72f, stiffness = 110f)
            )
        } else {
            listState.scrollToItem(focusIndex, -anchorPx)
        }
    }

    LaunchedEffect(focusIndex, lastUserScrollAt, browsing) {
        if (browsing) {
            val wait = USER_SCROLL_HOLD_MS - (android.os.SystemClock.uptimeMillis() - lastUserScrollAt)
            if (wait > 0) delay(wait)
            while (listState.isScrollInProgress) {
                delay(120)
            }
            browsing = false
        }
        followCurrent(immediate = listState.layoutInfo.visibleItemsInfo.isEmpty())
    }

    Box {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(config.lineSpacing * textScale)
        ) {
            itemsIndexed(lines, key = { index, line -> "${line.startMs}_$index" }) { index, line ->
                val isCurrent = index in effectiveActive
                val distance = if (effectiveActive.isEmpty()) 2 else effectiveActive.minOf { abs(index - it) }
                val isPast = effectiveActive.isNotEmpty() && index < focusIndex
                val effectiveScale = if (line.isBackgroundVocal) textScale * 0.78f else textScale
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (index == 0 && line.startMs >= INTRO_DOTS_MIN_MS) {
                        AnimatedVisibility(
                            visible = effectiveActive.isEmpty(),
                            enter = fadeIn(tween(300)) + expandVertically(),
                            exit = fadeOut(tween(250)) + shrinkVertically(tween(450))
                        ) {
                            IntroCountdownDots(
                                startMs = 0L,
                                endMs = line.startMs,
                                positionMs = smoothPosition,
                                textScale = textScale,
                                alignEnd = config.textAlign == TextAlign.End || config.textAlign == TextAlign.Right,
                                center = config.textAlign == TextAlign.Center
                            )
                        }
                    }
                    // Chorus/group lines center; duets split left/right; background vocals sit opposite their singer.
                    val lineConfig = when {
                        line.isGroupVocal && !line.isBackgroundVocal -> config.copy(textAlign = TextAlign.Center)
                        config.textAlign != TextAlign.Center && (line.isSecondaryVoice xor line.isBackgroundVocal) ->
                            config.copy(
                                textAlign = if (config.textAlign == TextAlign.End || config.textAlign == TextAlign.Right) {
                                    TextAlign.Start
                                } else {
                                    TextAlign.End
                                }
                            )
                        else -> config
                    }
                    // Word-by-word only with real word timing; line-only lyrics light up whole
                    // (an estimate from text length never lines up with the singing).
                    val timedWords = if (LyricDisplayPreferences.wordByWord.value) line.words else emptyList()
                    val wordRanges = remember(timedWords) { wordCharRanges(timedWords) }
                    LyricLine(
                        text = if (timedWords.isEmpty()) line.text else timedWords.joinToString("") { it.text },
                        isCurrent = isCurrent,
                        distance = distance,
                        isPast = isPast,
                        browsing = browsing,
                        charReveal = { revealedChars(timedWords, wordRanges, smoothPosition()) },
                        wordRanges = wordRanges,
                        config = lineConfig,
                        textScale = effectiveScale,
                        isBackgroundVocal = line.isBackgroundVocal,
                        onClick = {
                            Haptics.tick(view)
                            browsing = false
                            onSeek(line.startMs)
                        }
                    )
                    val shippedAllowed = targetTranslationLang == "zh" || targetTranslationLang == "zh-TW"
                    val lineTranslation = lineTranslations[index]
                        ?: if (isCurrent && index == currentIndex) {
                            translatedLine
                        } else if (shippedAllowed) {
                            line.translation?.let {
                                val form = if (targetTranslationLang == "zh-TW") "traditional" else "simplified"
                                convertChineseForm(it, form)
                            }
                        } else {
                            null
                        }
                    if (isTranslationEnabled && !lineTranslation.isNullOrBlank()) {
                        val tAlpha by animateFloatAsState(
                            if (isCurrent) 0.7f else 0.28f, tween(450), label = "translationAlpha"
                        )
                        Text(
                            text = lineTranslation,
                            fontSize = 16.sp * effectiveScale,
                            lineHeight = 23.sp * effectiveScale,
                            color = Color.White.copy(alpha = tAlpha),
                            textAlign = lineConfig.textAlign,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 2.dp)
                        )
                    }
                    // Interlude: the same dots between two lines far apart.
                    val next = lines.getOrNull(index + 1)
                    val gapStart = if (line.text.isBlank()) line.startMs
                        else line.endMs ?: line.words.lastOrNull()?.endMs
                    if (index == maxActiveIndex && next != null && gapStart != null &&
                        next.startMs - gapStart >= INTERLUDE_DOTS_MIN_MS
                    ) {
                        var inGap by remember { mutableStateOf(false) }
                        LaunchedEffect(gapStart) {
                            while (true) {
                                inGap = smoothPosition() >= gapStart + 300
                                delay(200)
                            }
                        }
                        AnimatedVisibility(
                            visible = inGap,
                            enter = fadeIn(tween(300)) + expandVertically(),
                            exit = fadeOut(tween(250)) + shrinkVertically(tween(450))
                        ) {
                            IntroCountdownDots(
                                startMs = gapStart,
                                endMs = next.startMs,
                                positionMs = smoothPosition,
                                textScale = textScale,
                                alignEnd = lineConfig.textAlign == TextAlign.End || lineConfig.textAlign == TextAlign.Right,
                                center = lineConfig.textAlign == TextAlign.Center
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = browsing && focusIndex >= 0,
            enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.9f, animationSpec = spring(dampingRatio = 0.6f)),
            exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.9f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp)
        ) {
            Surface(
                onClick = {
                    browsing = false
                    scope.launch { followCurrent(immediate = false) }
                },
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.2f),
                contentColor = Color.White
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(
                        text = stringResource(R.string.playback_cd_jump_to_current),
                        fontSize = 13.sp * textScale,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricsStatusMessage(text: String, textScale: Float, onSearchManually: (() -> Unit)? = null) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = text,
            fontSize = 18.sp * textScale,
            color = Color.White.copy(alpha = 0.6f)
        )
        if (onSearchManually != null) {
            Spacer(modifier = Modifier.height(14.dp))
            Surface(
                onClick = onSearchManually,
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.18f),
                contentColor = Color.White
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(
                        text = stringResource(R.string.correction_research),
                        fontSize = 14.sp * textScale,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

private const val INTRO_DOTS_MIN_MS = 3_000L
private const val INTERLUDE_DOTS_MIN_MS = 6_000L

/**
 * Intro countdown after Lyricify / Apple Music: three dots that light up one by one
 * as the first line approaches, breathing gently, then swell and vanish just before
 * it starts. Position is read in the draw phase only.
 */
@Composable
private fun IntroCountdownDots(
    startMs: Long,
    endMs: Long,
    positionMs: () -> Long,
    textScale: Float,
    alignEnd: Boolean,
    center: Boolean
) {
    val dot = 10.dp * textScale
    val gap = 8.dp * textScale
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 14.dp * textScale)
            .height(dot * 1.6f)
    ) {
        val now = positionMs().coerceIn(startMs, endMs)
        val progress = ((now - startMs).toFloat() / (endMs - startMs)).coerceIn(0f, 1f)
        // Last 400 ms: swell then collapse.
        val outro = ((endMs - now) / 400f).coerceIn(0f, 1f)
        val pop = if (outro < 1f) (1f + 0.25f * kotlin.math.sin(outro * Math.PI.toFloat())) * outro else 1f
        val breathe = 1f + 0.1f * kotlin.math.sin(now / 1000f * 2f * Math.PI.toFloat() / 3.2f)
        val r = dot.toPx() / 2f * breathe * pop
        val step = dot.toPx() + gap.toPx()
        val groupWidth = step * 2 + dot.toPx()
        val startX = when {
            center -> (size.width - groupWidth) / 2
            alignEnd -> size.width - groupWidth
            else -> 0f
        } + dot.toPx() / 2
        for (i in 0 until 3) {
            // Each dot fills over its own third of the wait.
            val fill = ((progress * 3f) - i).coerceIn(0f, 1f)
            drawCircle(
                color = Color.White.copy(alpha = (0.25f + 0.75f * fill) * outro.coerceAtLeast(0.001f)),
                radius = r,
                center = Offset(startX + step * i, size.height / 2)
            )
        }
    }
}

/**
 * One lyric line. Every line is laid out at the current-line size so nothing reflows;
 * non-current lines are shrunk with a graphics-layer scale, dimmed and blurred by distance,
 * and the change of current line animates as one smooth spring.
 */
@Composable
internal fun LyricLine(
    text: String,
    isCurrent: Boolean,
    distance: Int,
    isPast: Boolean,
    browsing: Boolean,
    /** How many characters are sung (fractional), read in the draw phase only. */
    charReveal: () -> Float,
    /** Character range of each word, so sung words can lift as a unit; empty = no word timing. */
    wordRanges: List<IntRange>,
    config: LyricDisplayConfig,
    textScale: Float,
    isBackgroundVocal: Boolean = false,
    onClick: () -> Unit
) {
    val displayText = remember(text, config.chineseForm) { convertChineseForm(text, config.chineseForm) }
    val restScale = (config.otherLineSp.value / config.currentLineSp.value).coerceIn(0.6f, 1f)
    val scale by animateFloatAsState(
        targetValue = if (isCurrent) 1f else restScale,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 140f),
        label = "lyricScale"
    )
    val baseAlpha = when {
        isCurrent && isBackgroundVocal -> 0.85f
        isCurrent -> 1f
        isPast -> config.pastLineAlpha
        else -> config.futureLineAlpha
    }
    val falloff = if (isCurrent) 1f else (1f - 0.12f * (distance - 1)).coerceAtLeast(0.45f)
    val alpha by animateFloatAsState(
        targetValue = if (browsing && !isCurrent) maxOf(baseAlpha, 0.5f) else baseAlpha * falloff,
        animationSpec = tween(600, easing = FastOutSlowInEasing),
        label = "lyricAlpha"
    )
    val blurTarget = if (!config.blurEnabled || isCurrent || browsing) 0.dp else (0.4.dp * distance).coerceAtMost(1.5.dp)
    val blur by animateDpAsState(blurTarget, tween(450), label = "lyricBlur")
    val originX = when (config.textAlign) {
        TextAlign.Start, TextAlign.Left -> 0f
        TextAlign.End, TextAlign.Right -> 1f
        else -> 0.5f
    }
    val fontSize: TextUnit = config.currentLineSp * textScale
    val style = TextStyle(
        fontSize = fontSize,
        lineHeight = fontSize * 1.3f,
        fontWeight = config.currentLineWeight,
        textAlign = config.textAlign,
        letterSpacing = (-0.2).sp
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            // No clip here: the current line is scaled up and its lifted descenders
            // would be cut off. Without a clip the ripple would be square, so none.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            // Blur renders into a layer clipped to its bounds: apply it outside the
            // padding so descenders (g, y) that reach past the text box aren't cut.
            .then(if (blur > 0.dp) Modifier.blur(blur, BlurredEdgeTreatment.Unbounded) else Modifier)
            .padding(horizontal = 10.dp, vertical = 6.dp * textScale)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(originX, 0.5f)
            }
            // ModulateAlpha instead of .alpha(): no offscreen layer, so nothing is
            // clipped to the line's bounds (lowered descenders stay whole).
            .graphicsLayer {
                this.alpha = alpha
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
    ) {
        if (isCurrent) {
            // Chinese-form conversion keeps one char per char; if it ever doesn't, the word
            // offsets no longer apply and the line is simply shown lit.
            if (wordRanges.isNotEmpty() && displayText.length == text.length) {
                SweepText(displayText, style, charReveal, wordRanges)
            } else {
                Text(text = displayText, style = style.copy(color = Color.White), modifier = Modifier.fillMaxWidth())
            }
        } else {
            Text(text = displayText, style = style.copy(color = Color.White), modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * Word-by-word highlight with depth, after Apple Music: every word sits slightly low and
 * dim until it is sung, then eases upward while a soft-edged glow sweeps across it. The
 * dim and lit copies lift together, so sung and unsung words read as two layers.
 * [charReveal] is read in the draw phase only; nothing recomposes per frame.
 */
@Composable
private fun SweepText(
    text: String,
    style: TextStyle,
    charReveal: () -> Float,
    wordRanges: List<IntRange>
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val fontPx = with(LocalDensity.current) { style.fontSize.toPx() }
    val softEdge = fontPx * 0.9f
    val lift = fontPx * 0.10f
    // Clip box per character: its own width, and its own row's height so a wrapped
    // line never draws the neighbouring row's glyphs (the "ghost" under line one).
    // Only the outer edges get extra room for the lift.
    val boxes = remember(layout, text, lift, fontPx) {
        layout?.takeIf { it.layoutInput.text.length == text.length }?.let { l ->
            fun split(row: Int) = rowSplit(l, row, fontPx)
            List(text.length) { i ->
                if (text[i].isWhitespace()) return@List Rect.Zero
                val row = l.getLineForOffset(i)
                val b = l.getBoundingBox(i)
                Rect(
                    maxOf(b.left, l.getLineLeft(row)),
                    if (row == 0) l.getLineTop(0) - lift * 3f else split(row - 1),
                    minOf(b.right, l.getLineRight(row)),
                    if (row == l.lineCount - 1) l.getLineBottom(row) + lift * 3f else split(row)
                )
            }
        }
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = text,
            style = style.copy(color = Color.White.copy(alpha = 0.45f)),
            onTextLayout = { layout = it },
            modifier = Modifier
                .fillMaxWidth()
                .drawWithContent {
                    val b = boxes
                    if (b == null) drawContent()
                    else drawLiftedWords(b, wordRanges, charReveal(), lift) { drawContent() }
                }
        )
        Text(
            text = text,
            style = style.copy(color = Color.White),
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    val l = layout
                    val b = boxes
                    if (l == null || b == null) return@drawWithContent
                    val sung = charReveal()
                    drawLiftedWords(b, wordRanges, sung, lift) { drawContent() }
                    drawCharReveal(l, sung, softEdge, lift, fontPx)
                }
        )
    }
}

/**
 * Draws [glyphs] once per character, clipped to that character and shifted by its word's
 * lift: unsung words sit low, and a word eases upward as it is sung and stays up.
 */
private inline fun DrawScope.drawLiftedWords(
    boxes: List<Rect>,
    wordRanges: List<IntRange>,
    sung: Float,
    maxLift: Float,
    glyphs: () -> Unit
) {
    for (range in wordRanges) {
        val len = (range.last - range.first + 1).coerceAtLeast(1)
        val f = ((sung - range.first) / len).coerceIn(0f, 1f)
        val eased = 1f - (1f - f) * (1f - f) * (1f - f)
        val dy = maxLift - maxLift * 2f * eased
        for (i in range) {
            val box = boxes.getOrNull(i) ?: continue
            if (box.width <= 0f) continue
            clipRect(box.left, box.top, box.right, box.bottom) {
                translate(top = dy) { glyphs() }
            }
        }
    }
}

/** Character range [start, end) of each word inside the joined line text. */
private fun wordCharRanges(words: List<LyricWord>): List<IntRange> {
    var offset = 0
    return words.map { w ->
        val range = offset until offset + w.text.length
        offset += w.text.length
        range
    }
}

/** Sung characters at [positionMs]: whole words before it, plus a fraction of the active word. */
private fun revealedChars(words: List<LyricWord>, ranges: List<IntRange>, positionMs: Long): Float {
    var revealed = 0f
    for ((i, w) in words.withIndex()) {
        if (positionMs < w.startMs) break
        val r = ranges[i]
        // Count only the visible part of the word (trailing space is instant).
        val visible = w.text.trimEnd().length.coerceAtLeast(1)
        val f = if (w.endMs > w.startMs) ((positionMs - w.startMs).toFloat() / (w.endMs - w.startMs)).coerceIn(0f, 1f) else 1f
        revealed = if (f >= 1f) (r.last + 1).toFloat() else r.first + visible * f
    }
    return revealed
}

/** Erase the unsung part of each row, with the soft edge sitting at the exact sung position. */
/**
 * Boundary between [row] and the next one: halfway between this row's descenders (g, y, p)
 * and the next row's tallest marks (apostrophes, caps). A fixed depth below the baseline cut
 * the top off the next row's apostrophes and drew it with the wrong word's lift.
 */
private fun rowSplit(l: TextLayoutResult, row: Int, fontPx: Float): Float {
    val descent = l.getLineBaseline(row) + fontPx * 0.22f
    val nextTop = l.getLineBaseline(row + 1) - fontPx * 0.74f
    return (descent + nextTop) / 2f
}

private fun DrawScope.drawCharReveal(l: TextLayoutResult, sung: Float, softEdge: Float, lift: Float, fontPx: Float) {
    for (row in 0 until l.lineCount) {
        val start = l.getLineStart(row)
        val end = l.getLineEnd(row, visibleEnd = true)
        if (sung >= end) continue
        val left = l.getLineLeft(row)
        val right = l.getLineRight(row)
        val bandTop = if (row == 0) l.getLineTop(0) - lift * 3f else rowSplit(l, row - 1, fontPx)
        val bandBottom = if (row == l.lineCount - 1) l.getLineBottom(row) + lift * 3f else rowSplit(l, row, fontPx)
        val x = if (sung <= start) {
            left - softEdge
        } else {
            // Both edges from the character's own box: at a wrap, offset i + 1 is the next
            // row's first character, whose position sits at that row's start, which pulled
            // the sweep back to the beginning of this row while its last character was sung.
            val i = sung.toInt()
            val box = l.getBoundingBox(i)
            box.left + (box.right - box.left) * (sung - i)
        }
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, Color.Black),
                startX = x - softEdge / 2,
                endX = x + softEdge / 2
            ),
            // Same row bands as the lift clip, so erasing an unsung row never
            // eats the descenders of the row above it.
            topLeft = Offset(left - softEdge, bandTop),
            size = Size(right - left + softEdge * 2, bandBottom - bandTop),
            blendMode = BlendMode.DstOut
        )
    }
}
