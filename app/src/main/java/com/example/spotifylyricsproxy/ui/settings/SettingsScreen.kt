package com.example.spotifylyricsproxy.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.core.AppSettings
import com.example.spotifylyricsproxy.database.AppDatabase
import com.example.spotifylyricsproxy.spotify.remote.AlbumArtCache
import com.example.spotifylyricsproxy.ui.common.AppTopBar
import com.example.spotifylyricsproxy.ui.common.ExpressiveGroupItem
import com.example.spotifylyricsproxy.ui.common.ExpressiveSectionTitle
import com.example.spotifylyricsproxy.ui.common.MaterialOffsetStepper
import com.example.spotifylyricsproxy.ui.common.MaterialSwitch
import com.example.spotifylyricsproxy.ui.playback.LyricDisplayPreferences
import com.example.spotifylyricsproxy.ui.theme.ThemePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Grouped settings. Every row here is wired to a real preference or action;
 * nothing is displayed that the app does not actually honour.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var showClearConfirm by remember { mutableStateOf(false) }
    var permissionGranted by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            } else true
        )
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> permissionGranted = granted }
    val clearedMessage = stringResource(R.string.settings_clear_cache_done)

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            AppTopBar(
                title = stringResource(R.string.settings_title),
                onBack = onBack,
                scrollBehavior = scrollBehavior
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.surface
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                // Appearance
                ExpressiveSectionTitle(stringResource(R.string.settings_group_theme))
                val supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                val themeCount = if (supportsDynamic) 2 else 1
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ExpressiveGroupItem(index = 0, count = themeCount) {
                        val currentMode by ThemePreferences.themeMode
                        SettingsRow(stringResource(R.string.settings_group_theme), stringResource(R.string.settings_theme_desc))
                        SegmentedChoiceRow(
                            options = listOf(
                                "system" to stringResource(R.string.settings_theme_system),
                                "light" to stringResource(R.string.settings_theme_light),
                                "dark" to stringResource(R.string.settings_theme_dark)
                            ),
                            selected = currentMode,
                            onSelect = ThemePreferences::setThemeMode
                        )
                    }
                    if (supportsDynamic) {
                        ExpressiveGroupItem(index = 1, count = themeCount) {
                            val dynamicEnabled by ThemePreferences.dynamicColor
                            SettingsRow(
                                title = stringResource(R.string.settings_dynamic_color),
                                subtitle = stringResource(R.string.settings_dynamic_color_desc),
                                trailing = {
                                    MaterialSwitch(
                                        checked = dynamicEnabled,
                                        onCheckedChange = ThemePreferences::setDynamicColor
                                    )
                                }
                            )
                        }
                    }
                }

                // Language
                ExpressiveSectionTitle(stringResource(R.string.settings_group_language))
                ExpressiveGroupItem(index = 0, count = 1) {
                    val currentLocale by ThemePreferences.locale
                    SettingsRow(stringResource(R.string.settings_group_language), stringResource(R.string.settings_language_desc))
                    FilterChoiceRow(
                        options = listOf(
                            "system" to stringResource(R.string.settings_language_system),
                            "zh" to stringResource(R.string.settings_language_zh),
                            "zh-TW" to stringResource(R.string.settings_language_tw),
                            "en" to stringResource(R.string.settings_language_en),
                            "ja" to stringResource(R.string.settings_language_ja)
                        ),
                        selected = currentLocale,
                        onSelect = { code -> if (ThemePreferences.setLocale(code)) (context as? Activity)?.recreate() }
                    )
                }

                if (LocalConfiguration.current.locales[0].language == "zh") {
                    ExpressiveSectionTitle(stringResource(R.string.settings_group_chinese))
                    ExpressiveGroupItem(index = 0, count = 1) {
                        val mode by LyricDisplayPreferences.chineseConvertMode
                        SettingsRow(stringResource(R.string.settings_chinese_mode), stringResource(R.string.settings_chinese_mode_desc))
                        ChineseModePreview(mode)
                        SegmentedChoiceRow(
                            options = listOf(
                                "replace" to stringResource(R.string.settings_chinese_replace),
                                "below" to stringResource(R.string.settings_chinese_below)
                            ),
                            selected = mode,
                            onSelect = LyricDisplayPreferences::setChineseConvertMode
                        )
                    }
                }

                // Network
                ExpressiveSectionTitle(stringResource(R.string.settings_group_network))
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ExpressiveGroupItem(
                        index = 0,
                        count = 2,
                        onClick = { com.example.spotifylyricsproxy.spotify.auth.SpotifyAuth.requestLogin() }
                    ) {
                        SettingsRow(
                            title = stringResource(R.string.onboarding_perm_spotify),
                            subtitle = stringResource(R.string.settings_spotify_auth_desc)
                        )
                    }
                    ExpressiveGroupItem(index = 1, count = 2) {
                        val strategy by LyricDisplayPreferences.mobileDataStrategy
                        SettingsRow(stringResource(R.string.settings_mobile_strategy), stringResource(R.string.settings_mobile_strategy_desc))
                        SegmentedChoiceRow(
                            options = listOf(
                                "ask" to stringResource(R.string.settings_mobile_ask),
                                "allow" to stringResource(R.string.settings_mobile_allow),
                                "deny" to stringResource(R.string.settings_mobile_deny)
                            ),
                            selected = strategy,
                            onSelect = LyricDisplayPreferences::setMobileDataStrategy
                        )
                    }
                }

                // Playback
                ExpressiveSectionTitle(stringResource(R.string.settings_group_playback))
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ExpressiveGroupItem(index = 0, count = 3) {
                        val followOther by AppSettings.followOtherDevices
                        SettingsRow(
                            title = stringResource(R.string.settings_follow_other_devices),
                            subtitle = stringResource(R.string.settings_follow_other_devices_desc),
                            trailing = {
                                MaterialSwitch(checked = followOther, onCheckedChange = AppSettings::setFollowOtherDevices)
                            }
                        )
                    }
                    ExpressiveGroupItem(index = 1, count = 3) {
                        val globalOffset by AppSettings.globalOffsetMs
                        SettingsRow(
                            title = stringResource(R.string.settings_global_offset),
                            subtitle = stringResource(R.string.settings_global_offset_desc),
                            trailing = {
                                MaterialOffsetStepper(
                                    offsetMs = globalOffset,
                                    onChange = { AppSettings.setGlobalOffsetMs(globalOffset + it) }
                                )
                            }
                        )
                    }
                    val canRequestNotif = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !permissionGranted
                    ExpressiveGroupItem(
                        index = 2,
                        count = 3,
                        onClick = if (canRequestNotif) {
                            { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                        } else null
                    ) {
                        SettingsRow(
                            title = stringResource(R.string.settings_notification_permission),
                            subtitle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                stringResource(if (permissionGranted) R.string.settings_notification_granted else R.string.settings_notification_denied)
                            } else {
                                stringResource(R.string.settings_notification_legacy)
                            }
                        )
                    }
                }

                // Storage
                ExpressiveSectionTitle(stringResource(R.string.settings_group_storage))
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ExpressiveGroupItem(index = 0, count = 4) {
                        val preferWord by AppSettings.preferWordLyrics
                        SettingsRow(
                            title = stringResource(R.string.settings_prefer_word),
                            subtitle = stringResource(R.string.settings_prefer_word_desc),
                            trailing = {
                                MaterialSwitch(checked = preferWord, onCheckedChange = AppSettings::setPreferWordLyrics)
                            }
                        )
                    }
                    ExpressiveGroupItem(index = 1, count = 4) {
                        val useUnofficial by AppSettings.useUnofficialSources
                        SettingsRow(
                            title = stringResource(R.string.settings_use_unofficial),
                            subtitle = stringResource(R.string.settings_use_unofficial_desc),
                            trailing = {
                                MaterialSwitch(
                                    checked = useUnofficial,
                                    onCheckedChange = AppSettings::setUseUnofficialSources
                                )
                            }
                        )
                    }
                    ExpressiveGroupItem(index = 2, count = 4) {
                        val cacheUnofficial by AppSettings.cacheUnofficial
                        SettingsRow(
                            title = stringResource(R.string.settings_cache_unofficial),
                            subtitle = stringResource(R.string.settings_cache_unofficial_desc),
                            trailing = {
                                MaterialSwitch(
                                    checked = cacheUnofficial == true,
                                    onCheckedChange = AppSettings::setCacheUnofficial
                                )
                            }
                        )
                    }
                    ExpressiveGroupItem(
                        index = 3,
                        count = 4,
                        onClick = { showClearConfirm = true }
                    ) {
                        SettingsRow(
                            title = stringResource(R.string.settings_clear_cache),
                            subtitle = stringResource(R.string.settings_clear_cache_desc),
                            titleColor = MaterialTheme.colorScheme.error
                        )
                    }
                }

                // About
                ExpressiveSectionTitle(stringResource(R.string.settings_group_about))
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ExpressiveGroupItem(
                        index = 0,
                        count = 4,
                        onClick = {
                            AppSettings.replayTour()
                            onBack()
                        }
                    ) {
                        SettingsRow(
                            title = stringResource(R.string.settings_replay_tour),
                            subtitle = stringResource(R.string.settings_replay_tour_desc)
                        )
                    }
                    ExpressiveGroupItem(index = 1, count = 4) {
                        SettingsRow(
                            stringResource(R.string.settings_about_app),
                            stringResource(R.string.settings_about_version_detail, com.example.spotifylyricsproxy.BuildConfig.VERSION_NAME)
                        )
                    }
                    ExpressiveGroupItem(
                        index = 2,
                        count = 4,
                        onClick = { openProjectPage(context) }
                    ) {
                        SettingsRow(
                            title = stringResource(R.string.settings_github),
                            subtitle = stringResource(R.string.settings_github_desc),
                            leading = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_github_mark),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(end = 14.dp).size(22.dp)
                                )
                            },
                            trailing = {
                                Icon(
                                    Icons.AutoMirrored.Rounded.OpenInNew,
                                    null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        )
                    }
                    ExpressiveGroupItem(index = 3, count = 4) {
                        SettingsRow(stringResource(R.string.settings_author), stringResource(R.string.settings_author_detail))
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.settings_clear_cache_confirm_title)) },
            text = { Text(stringResource(R.string.settings_clear_cache_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            AppDatabase.getInstance(context).lyricCacheDao().deleteAll()
                            AlbumArtCache.getInstance(context).clear()
                        }
                        snackbar.showSnackbar(clearedMessage)
                    }
                }) {
                    Text(stringResource(R.string.settings_clear_cache_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text(stringResource(R.string.generic_cancel)) }
            }
        )
    }
}

@Composable
private fun SettingsRow(
    title: String,
    subtitle: String,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leading?.invoke()
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = titleColor)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.widthIn(min = 12.dp))
            trailing()
        }
    }
}

/**
 * Loops "before -> after" so the two modes can be compared: "replace" swaps the
 * lyric line itself to the other script, "below" keeps it and fades in a second line.
 */
@Composable
internal fun ChineseModePreview(
    mode: String,
    lineColor: Color = MaterialTheme.colorScheme.onSurface,
    background: Color = MaterialTheme.colorScheme.surfaceContainerHighest
) {
    var converted by remember { mutableStateOf(false) }
    LaunchedEffect(mode) {
        converted = false
        while (true) {
            delay(1400)
            converted = !converted
        }
    }
    // Lines with many characters that differ between the two scripts.
    val original = listOf("说起来并不寂寞孤单", "你有没有想过这种可能呢", "这样的爱让人难以忘怀")
    val result = listOf("說起來並不寂寞孤單", "你有沒有想過這種可能呢", "這樣的愛讓人難以忘懷")
    val alpha by animateFloatAsState(if (converted) 0.6f else 0f, tween(450), label = "below")
    val offset by animateDpAsState(if (converted) 0.dp else 6.dp, tween(450), label = "belowOffset")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(background)
            .padding(16.dp)
    ) {
        original.indices.forEach { i ->
            val current = i == 1
            val size = if (current) 20.sp else 17.sp
            val color = lineColor.copy(alpha = if (current) 1f else 0.45f)
            if (mode == "replace") {
                Crossfade(targetState = converted, animationSpec = tween(450), label = "replace") { c ->
                    Text(if (c) result[i] else original[i], fontSize = size, fontWeight = FontWeight.Bold, color = color)
                }
            } else {
                Text(original[i], fontSize = size, fontWeight = FontWeight.Bold, color = color)
                Text(
                    result[i],
                    fontSize = 14.sp,
                    color = lineColor.copy(alpha = alpha * (if (current) 1f else 0.6f)),
                    modifier = Modifier.offset(y = offset).height(20.dp)
                )
            }
            if (i < original.lastIndex) Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SegmentedChoiceRow(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit
) {
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
    ) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
        }
    }
}

@Composable
private fun FilterChoiceRow(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(value) },
                label = { Text(label) },
                leadingIcon = if (isSelected) {
                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else null
            )
        }
    }
}

private fun openProjectPage(context: android.content.Context) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(PROJECT_URL))
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        // No browser/activity can handle the URL; keep the settings screen usable.
    }
}

private const val PROJECT_URL = "https://github.com/absswds/Spotify_lyric"
