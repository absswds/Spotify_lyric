package com.example.spotifylyricsproxy.ui.navigation

import android.graphics.Color as AndroidColor
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.spotifylyricsproxy.R
import com.example.spotifylyricsproxy.ui.cache.CacheScreen
import com.example.spotifylyricsproxy.ui.cache.CacheViewModel
import com.example.spotifylyricsproxy.ui.common.CopyrightGate
import com.example.spotifylyricsproxy.ui.common.findComponentActivity
import com.example.spotifylyricsproxy.ui.playback.LyricsCorrectionScreen
import com.example.spotifylyricsproxy.ui.playback.PlaybackScreen
import com.example.spotifylyricsproxy.ui.playback.PlaybackViewModel
import com.example.spotifylyricsproxy.ui.playlist.PlaylistScreen
import com.example.spotifylyricsproxy.ui.playlist.PlaylistViewModel
import com.example.spotifylyricsproxy.ui.precache.PrecacheScreen
import com.example.spotifylyricsproxy.ui.precache.PrecacheViewModel
import com.example.spotifylyricsproxy.ui.settings.SettingsScreen
import com.example.spotifylyricsproxy.ui.theme.ThemePreferences

sealed class NavRoute(val route: String, @StringRes val labelRes: Int) {
    data object Playback : NavRoute("playback", R.string.nav_playback)
    data object Cache : NavRoute("cache", R.string.nav_cache)
    data object Precache : NavRoute("precache", R.string.nav_precache)
    data object Settings : NavRoute("settings", R.string.nav_settings)
    data object Playlist : NavRoute("playlist", R.string.nav_playlist)
    data object LyricsCorrection : NavRoute("lyrics_correction", R.string.nav_correction)
}

@Composable
fun AppNavigation(
    playbackViewModel: PlaybackViewModel,
    cacheViewModel: CacheViewModel,
    precacheViewModel: PrecacheViewModel
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    var showMenu by remember { mutableStateOf(false) }
    var requestLyricSettings by remember { mutableStateOf(false) }
    val isPlayback = currentRoute == null || currentRoute == NavRoute.Playback.route
    val isDarkTheme = ThemePreferences.isDarkTheme()

    SystemBarsForRoute(isPlayback = isPlayback, isDarkTheme = isDarkTheme)

    // Secondary pages are pushed on top of the player so Back always returns to it.
    fun openPage(route: NavRoute) {
        showMenu = false
        navController.navigate(route.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Dark base canvas on player; surface on secondary pages prevents dark flash during predictive back in light mode.
    val rootCanvas = if (isPlayback) Color(0xFF080D16) else MaterialTheme.colorScheme.surface
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(rootCanvas)
    ) {
        NavHost(
            navController = navController,
            startDestination = NavRoute.Playback.route,
            modifier = Modifier.fillMaxSize(),
            enterTransition = {
                slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { (it * 0.14f).toInt() } +
                    fadeIn(tween(240, easing = FastOutSlowInEasing))
            },
            exitTransition = {
                scaleOut(tween(300, easing = FastOutSlowInEasing), targetScale = 0.94f) +
                    fadeOut(tween(220))
            },
            popEnterTransition = {
                scaleIn(tween(300, easing = FastOutSlowInEasing), initialScale = 0.94f) +
                    fadeIn(tween(240, easing = FastOutSlowInEasing))
            },
            popExitTransition = {
                scaleOut(
                    animationSpec = tween(300, easing = FastOutSlowInEasing),
                    targetScale = 0.88f,
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                ) + slideOutHorizontally(tween(300, easing = FastOutSlowInEasing)) { (it * 0.08f).toInt() } +
                    fadeOut(tween(240))
            }
        ) {
            composable(NavRoute.Playback.route) {
                PlaybackScreen(
                    viewModel = playbackViewModel,
                    onOpenDrawer = { showMenu = true },
                    onOpenLyricsCorrection = { navController.navigate(NavRoute.LyricsCorrection.route) },
                    showLyricSettingsFromDrawer = requestLyricSettings,
                    onLyricSettingsShown = { requestLyricSettings = false }
                )
            }
            composable(NavRoute.Cache.route) {
                CopyrightGate(onBack = { navController.popBackStack() }) {
                    CacheScreen(viewModel = cacheViewModel, onBack = { navController.popBackStack() })
                }
            }
            composable(NavRoute.Precache.route) {
                CopyrightGate(onBack = { navController.popBackStack() }) {
                    PrecacheScreen(viewModel = precacheViewModel, onBack = { navController.popBackStack() })
                }
            }
            composable(NavRoute.Settings.route) {
                SettingsScreen(onBack = { navController.popBackStack() })
            }
            composable(NavRoute.Playlist.route) {
                val playlistViewModel: PlaylistViewModel = viewModel()
                PlaylistScreen(
                    viewModel = playlistViewModel,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(NavRoute.LyricsCorrection.route) {
                LyricsCorrectionScreen(
                    viewModel = playbackViewModel,
                    onBack = { navController.popBackStack() }
                )
            }
        }

        // Composed after NavHost so its PredictiveBackHandler sits on top of the LIFO back stack.
        PlayerMenuSheet(
            visible = showMenu,
            viewModel = playbackViewModel,
            onDismiss = { showMenu = false },
            onOpenPage = ::openPage,
            onOpenLyricDisplay = {
                showMenu = false
                requestLyricSettings = true
            }
        )

        // One-time button tour, above the menu so it can walk through it too.
        val tourDone by com.example.spotifylyricsproxy.core.AppSettings.tourDone
        var tourReady by remember { mutableStateOf(false) }
        LaunchedEffect(tourDone) {
            if (!tourDone) {
                kotlinx.coroutines.delay(1200)
                tourReady = true
            } else {
                tourReady = false
            }
        }
        if (tourReady && !tourDone) {
            com.example.spotifylyricsproxy.ui.playback.CoachTour(
                menuOpen = showMenu,
                onOpenMenu = { showMenu = true },
                onDone = {
                    showMenu = false
                    com.example.spotifylyricsproxy.core.AppSettings.finishTour()
                }
            )
        }
    }
}

@Composable
private fun SystemBarsForRoute(isPlayback: Boolean, isDarkTheme: Boolean) {
    val context = LocalContext.current
    LaunchedEffect(isPlayback, isDarkTheme) {
        val activity = context.findComponentActivity() ?: return@LaunchedEffect
        val useDarkBars = isPlayback || isDarkTheme
        val statusBarStyle = if (useDarkBars) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, Color(0x26000000).toArgb())
        }
        val navBarStyle = if (useDarkBars) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, Color(0x26000000).toArgb())
        }
        activity.enableEdgeToEdge(
            statusBarStyle = statusBarStyle,
            navigationBarStyle = navBarStyle
        )
    }
}
