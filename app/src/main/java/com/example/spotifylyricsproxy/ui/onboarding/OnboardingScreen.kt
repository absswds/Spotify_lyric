package com.example.spotifylyricsproxy.ui.onboarding

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.PeopleAlt
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.core.AppSettings
import com.example.spotifylyricsproxy.notification.NotificationPermissionPolicy
import com.example.spotifylyricsproxy.ui.common.MaterialSwitch
import com.example.spotifylyricsproxy.ui.playback.LyricDisplayPreferences
import com.example.spotifylyricsproxy.ui.settings.ChineseModePreview
import com.example.spotifylyricsproxy.ui.theme.ThemePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val PROJECT_URL = "https://github.com/absswds/Spotify_lyric"
private const val SPOTIFY_PACKAGE = "com.spotify.music"

/**
 * First-launch guide: follows the system light/dark Material You theme, explains what
 * the app does, where the source lives, and optional permissions. Everything can be skipped.
 */
@Composable
fun OnboardingScreen(onFinish: () -> Unit) {
    val chinese = LocalConfiguration.current.locales[0].language == "zh"
    val pages = buildList {
        add("welcome")
        if (chinese) add("chinese")
        add("sources")
        add("lyricMode")
        add("cache")
        add("permissions")
    }
    val pageCount = pages.size
    val pager = rememberPagerState { pageCount }
    val scope = rememberCoroutineScope()
    val backProgress = remember { Animatable(0f) }
    PredictiveBackHandler(enabled = pager.currentPage > 0) { progress ->
        try {
            progress.collect { event ->
                backProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            backProgress.snapTo(0f)
            pager.animateScrollToPage((pager.currentPage - 1).coerceAtLeast(0))
        } catch (e: CancellationException) {
            scope.launch { backProgress.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 420f)) }
            throw e
        }
    }
    val aurora = rememberInfiniteTransition(label = "aurora")
    val auroraPhase = aurora.animateFloat(
        0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(14_000, easing = LinearEasing)), label = "auroraPhase"
    )
    val isDark = ThemePreferences.isDarkTheme()
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .drawBehind { drawAuroraBlobs(auroraPhase.value, primary, secondary, tertiary, isDark) }
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = 1f - 0.04f * backProgress.value
                    scaleX = s
                    scaleY = s
                }
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onFinish) {
                    Text(stringResource(R.string.onboarding_skip))
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val offset = kotlin.math.abs(pager.currentPage - page + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                            alpha = 1f - offset * 0.6f
                            val scale = 1f - offset * 0.08f
                            scaleX = scale
                            scaleY = scale
                        },
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 28.dp)
                    ) {
                        val visible = pager.settledPage == page
                        when (pages[page]) {
                            "welcome" -> WelcomePage(visible)
                            "chinese" -> ChineseModePage()
                            "sources" -> SourcesPage()
                            "lyricMode" -> LyricModePage()
                            "cache" -> CacheConsentPage()
                            else -> PermissionsPage(visible)
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PagerDots(count = pageCount, current = pager.currentPage)
                Spacer(modifier = Modifier.weight(1f))
                val last = pager.currentPage == pageCount - 1
                Button(
                    onClick = {
                        if (last) onFinish() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                    }
                ) {
                    Text(stringResource(if (last) R.string.onboarding_start else R.string.onboarding_next))
                }
            }
        }
    }
}

@Composable
private fun ChineseModePage() {
    val mode by LyricDisplayPreferences.chineseConvertMode
    Spacer(modifier = Modifier.height(24.dp))
    Text(
        text = stringResource(R.string.settings_chinese_mode),
        style = MaterialTheme.typography.headlineMedium,
        color = MaterialTheme.colorScheme.onSurface
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = stringResource(R.string.settings_chinese_mode_desc),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(12.dp))
    ChineseModePreview(mode)
    Spacer(modifier = Modifier.height(12.dp))
    listOf(
        "replace" to R.string.settings_chinese_replace,
        "below" to R.string.settings_chinese_below
    ).forEach { (value, label) ->
        val selected = mode == value
        Surface(
            onClick = { LyricDisplayPreferences.setChineseConvertMode(value) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
            shape = MaterialTheme.shapes.large,
            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(label),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                RadioButton(selected = selected, onClick = { LyricDisplayPreferences.setChineseConvertMode(value) })
            }
        }
    }
}

/** Slowly drifting Material You colour glows behind the guide. */
private fun DrawScope.drawAuroraBlobs(t: Float, primary: Color, secondary: Color, tertiary: Color, isDark: Boolean) {
    val alpha = if (isDark) 0.20f else 0.14f
    val glows = listOf(
        Triple(primary, 0.25f, 0f),
        Triple(tertiary, 0.75f, 2.1f),
        Triple(secondary, 0.5f, 4.2f)
    )
    glows.forEach { (color, x, phase) ->
        val center = Offset(
            size.width * (x + 0.18f * kotlin.math.sin(t + phase)),
            size.height * (0.35f + 0.22f * kotlin.math.cos(t * 0.8f + phase))
        )
        val radius = size.minDimension * 0.75f
        drawCircle(
            brush = Brush.radialGradient(listOf(color.copy(alpha = alpha), Color.Transparent), center, radius),
            radius = radius,
            center = center
        )
    }
}

/** Fades and lifts a block in, [index] steps after the page shows. */
@Composable
private fun Modifier.staggerIn(visible: Boolean, index: Int): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(visible) {
        if (visible) {
            progress.animateTo(1f, tween(560, delayMillis = 90 * index, easing = FastOutSlowInEasing))
        } else {
            progress.snapTo(0f)
        }
    }
    return graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 28.dp.toPx()
    }
}

/**
 * A mock media-card capsule cycling through demo lines, showing the app's core idea
 * before any explanation: lyrics follow the song outside the app.
 */
@Composable
private fun LiveCapsuleDemo() {
    val lines = stringArrayResource(R.array.onboarding_demo_lines)
    var index by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2200)
            index = (index + 1) % lines.size
        }
    }
    val pulse = rememberInfiniteTransition(label = "capsule")
    val glow by pulse.animateFloat(0.35f, 0.8f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "glow")
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = glow * 0.6f))
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 18.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Lyrics, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(17.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
            AnimatedContent(
                targetState = index,
                transitionSpec = {
                    (slideInVertically(tween(420)) { it } + fadeIn(tween(420))) togetherWith
                        (slideOutVertically(tween(420)) { -it } + fadeOut(tween(300)))
                },
                label = "capsuleLine"
            ) { i ->
                Text(lines[i], style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun WelcomePage(visible: Boolean) {
    val context = LocalContext.current
    Spacer(modifier = Modifier.height(24.dp))
    Box(modifier = Modifier.staggerIn(visible, 0)) { LiveCapsuleDemo() }
    Spacer(modifier = Modifier.height(24.dp))
    Text(
        text = stringResource(R.string.app_name),
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 32.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.staggerIn(visible, 1)
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = stringResource(R.string.onboarding_tagline),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.staggerIn(visible, 2)
    )
    Spacer(modifier = Modifier.height(28.dp))
    listOf(
        Icons.Rounded.Sync to R.string.onboarding_feature_sync,
        Icons.Rounded.MusicNote to R.string.onboarding_feature_words,
        Icons.Rounded.PeopleAlt to R.string.onboarding_feature_duet,
        Icons.Rounded.Translate to R.string.onboarding_feature_translate,
        Icons.Rounded.OfflinePin to R.string.onboarding_feature_offline
    ).forEachIndexed { i, (icon, text) ->
        Box(modifier = Modifier.staggerIn(visible, 3 + i)) { Feature(icon, text) }
    }
    Spacer(modifier = Modifier.height(20.dp))
    Surface(
        onClick = { openUrl(context, PROJECT_URL) },
        modifier = Modifier.staggerIn(visible, 8),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Code, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(stringResource(R.string.onboarding_source), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(PROJECT_URL.removePrefix("https://"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
    Spacer(modifier = Modifier.height(24.dp))
}

@Composable
private fun Feature(icon: ImageVector, text: Int) {
    Row(modifier = Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(20.dp))
        }
        Spacer(modifier = Modifier.width(14.dp))
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** What the extra lyric sources are and the terms of using them; on unless turned off here. */
@Composable
private fun SourcesPage() {
    val useUnofficial by AppSettings.useUnofficialSources
    Spacer(modifier = Modifier.height(24.dp))
    Text(stringResource(R.string.unofficial_consent_title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
    Spacer(modifier = Modifier.height(6.dp))
    Text(stringResource(R.string.unofficial_consent_message), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(modifier = Modifier.height(16.dp))
    Surface(
        onClick = { AppSettings.setUseUnofficialSources(!useUnofficial) },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.unofficial_consent_allow),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            MaterialSwitch(checked = useUnofficial, onCheckedChange = AppSettings::setUseUnofficialSources)
        }
    }
    Spacer(modifier = Modifier.height(24.dp))
}

@Composable
private fun LyricModePage() {
    val preferWord by AppSettings.preferWordLyrics
    Spacer(modifier = Modifier.height(24.dp))
    Text(stringResource(R.string.lyric_mode_title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
    Spacer(modifier = Modifier.height(6.dp))
    Text(stringResource(R.string.lyric_mode_desc), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(modifier = Modifier.height(16.dp))
    val demo = listOf(stringResource(R.string.lyric_mode_demo_1), stringResource(R.string.lyric_mode_demo_2))
    listOf(true to R.string.lyric_mode_word, false to R.string.lyric_mode_line).forEach { (value, label) ->
        val selected = preferWord == value
        val borderColor by animateColorAsState(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, label = "modeBorder")
        Surface(
            onClick = { AppSettings.setPreferWordLyrics(value) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            shape = MaterialTheme.shapes.large,
            color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainerLow,
            border = if (selected) BorderStroke(2.dp, borderColor) else null
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    if (selected) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                LyricModeDemo(wordByWord = value, lines = demo)
            }
        }
    }
    Spacer(modifier = Modifier.height(24.dp))
}

/**
 * Two demo lines sung in a loop. Word mode lights each word as it is reached; line mode
 * lights the whole line at once. Tokens are separated by "|" in the string resources.
 */
@Composable
private fun LyricModeDemo(wordByWord: Boolean, lines: List<String>) {
    val tokens = remember(lines) { lines.map { it.split('|') } }
    val t by rememberInfiniteTransition(label = "lyricDemo").animateFloat(
        0f, tokens.size.toFloat(),
        infiniteRepeatable(tween(2800 * tokens.size, easing = LinearEasing)),
        label = "lyricDemoT"
    )
    val current = t.toInt().coerceAtMost(tokens.size - 1)
    val progress = ((t - current) / 0.8f).coerceIn(0f, 1f)
    val ink = MaterialTheme.colorScheme.onSurface
    tokens.forEachIndexed { i, words ->
        val isCurrent = i == current
        val text = buildAnnotatedString {
            words.forEachIndexed { w, word ->
                val lit = when {
                    !isCurrent -> 0f
                    !wordByWord -> 1f
                    else -> (progress * words.size - w).coerceIn(0f, 1f)
                }
                withStyle(SpanStyle(color = ink.copy(alpha = 0.32f + 0.68f * lit))) { append(word) }
            }
        }
        Text(
            text = text,
            fontSize = if (isCurrent) 20.sp else 17.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 28.sp,
            modifier = Modifier.padding(vertical = 2.dp)
        )
    }
}

@Composable
private fun CacheConsentPage() {
    val allowed by AppSettings.cacheUnofficial
    Spacer(modifier = Modifier.height(24.dp))
    Text(stringResource(R.string.cache_consent_title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
    Spacer(modifier = Modifier.height(6.dp))
    Text(stringResource(R.string.cache_consent_message), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(modifier = Modifier.height(16.dp))
    ChoiceRows(
        selected = allowed,
        options = listOf(true to R.string.cache_consent_allow, false to R.string.cache_consent_deny),
        onPick = AppSettings::setCacheUnofficial
    )
}

@Composable
private fun ChoiceRows(selected: Boolean?, options: List<Pair<Boolean, Int>>, onPick: (Boolean) -> Unit) {
    options.forEach { (value, label) ->
        val isSelected = selected == value
        Surface(
            onClick = { onPick(value) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
            shape = MaterialTheme.shapes.large,
            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(label),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                RadioButton(selected = isSelected, onClick = { onPick(value) })
            }
        }
    }
}

@Composable
private fun PermissionsPage(visible: Boolean) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }

    val notificationsGranted = remember(refresh) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val listenerGranted = remember(refresh) { NotificationPermissionPolicy.hasNotificationListenerAccess(context) }

    Spacer(modifier = Modifier.height(24.dp))
    Text(stringResource(R.string.onboarding_permissions_title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
    Spacer(modifier = Modifier.height(6.dp))
    Text(stringResource(R.string.onboarding_permissions_desc), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(modifier = Modifier.height(20.dp))

    val signedIn = remember(refresh) { com.example.spotifylyricsproxy.spotify.auth.SpotifyAuth.session.hasAuthorizedBefore() }
    PermissionCard(
        modifier = Modifier.staggerIn(visible, 0),
        icon = Icons.Rounded.MusicNote,
        title = R.string.onboarding_perm_spotify,
        desc = R.string.onboarding_perm_spotify_desc,
        granted = signedIn
    ) {
        com.example.spotifylyricsproxy.spotify.auth.SpotifyAuth.requestLogin()
    }
    PermissionCard(
        modifier = Modifier.staggerIn(visible, 1),
        icon = Icons.Rounded.Notifications,
        title = R.string.onboarding_perm_notify,
        desc = R.string.onboarding_perm_notify_desc,
        granted = notificationsGranted
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    PermissionCard(
        modifier = Modifier.staggerIn(visible, 2),
        icon = Icons.Rounded.OfflinePin,
        title = R.string.onboarding_perm_listener,
        desc = R.string.onboarding_perm_listener_desc,
        granted = listenerGranted
    ) {
        NotificationPermissionPolicy.promptNotificationListenerAccess(context)
    }
    PermissionCard(
        modifier = Modifier.staggerIn(visible, 3),
        icon = Icons.Rounded.Wifi,
        title = R.string.onboarding_perm_autostart,
        desc = R.string.onboarding_perm_autostart_desc,
        granted = null
    ) {
        openAutoStartSettings(context)
    }
    Spacer(modifier = Modifier.height(24.dp))
}

/** [granted] null means the state can't be read; the card always offers its action. */
@Composable
private fun PermissionCard(modifier: Modifier = Modifier, icon: ImageVector, title: Int, desc: Int, granted: Boolean?, onClick: () -> Unit) {
    val bg by animateColorAsState(
        if (granted == true) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        label = "permTint"
    )
    val fg = if (granted == true) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        enabled = granted != true,
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape = MaterialTheme.shapes.large,
        color = bg,
        contentColor = fg
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    stringResource(desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (granted == true) fg.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            if (granted == true) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = stringResource(R.string.onboarding_granted),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
            } else {
                Text(
                    text = stringResource(if (granted == null) R.string.onboarding_open_settings else R.string.onboarding_allow),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.End
                )
            }
        }
    }
}

@Composable
private fun PagerDots(count: Int, current: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            val width by animateDpAsState(if (i == current) 22.dp else 8.dp, spring(dampingRatio = 0.7f), label = "dot")
            Box(
                modifier = Modifier
                    .size(width = width, height = 8.dp)
                    .clip(CircleShape)
                    .background(
                        if (i == current) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant
                    )
            )
        }
    }
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
    }
}

private val AUTO_START_SCREENS = listOf(
    "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
    "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
    "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
    "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
    "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
    "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity"
)

private fun openAutoStartSettings(context: Context) {
    for ((pkg, cls) in AUTO_START_SCREENS) {
        try {
            context.startActivity(
                Intent().setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        } catch (_: Exception) {
        }
    }
    openAppDetails(context, SPOTIFY_PACKAGE)
}

private fun openAppDetails(context: Context, packageName: String) {
    try {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
    }
}
