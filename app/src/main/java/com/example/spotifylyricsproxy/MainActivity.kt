package com.example.spotifylyricsproxy

import androidx.compose.animation.togetherWith
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import com.example.spotifylyricsproxy.spotify.auth.SpotifyAuth
import com.example.spotifylyricsproxy.ui.navigation.AppNavigation
import com.example.spotifylyricsproxy.ui.onboarding.OnboardingScreen
import com.example.spotifylyricsproxy.ui.cache.CacheViewModel
import com.example.spotifylyricsproxy.ui.playback.LyricDisplayPreferences
import com.example.spotifylyricsproxy.ui.playback.PlaybackViewModel
import com.example.spotifylyricsproxy.ui.precache.PrecacheViewModel
import com.example.spotifylyricsproxy.ui.theme.LocaleHelper
import com.example.spotifylyricsproxy.ui.theme.SpotifyLyricProxyTheme
import com.example.spotifylyricsproxy.ui.theme.ThemePreferences
import com.spotify.sdk.android.auth.AuthorizationClient

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        val wrapped = LocaleHelper.wrap(newBase)
        super.attachBaseContext(wrapped)
    }

    private val playbackViewModel: PlaybackViewModel by viewModels()
    private val cacheViewModel: CacheViewModel by viewModels()
    private val precacheViewModel: PrecacheViewModel by viewModels()

    private val authStarter: (com.spotify.sdk.android.auth.AuthorizationRequest) -> Unit = { request ->
        AuthorizationClient.openLoginActivity(this@MainActivity, AUTH_REQ_CODE, request)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        ThemePreferences.init(this)
        LyricDisplayPreferences.init(this)
        com.example.spotifylyricsproxy.core.AppSettings.init(this)
        // Permissions are offered (all optional) by the first-launch guide instead of
        // being forced on every start.

        // The session is persisted: a signed-in user needs no new authorization after a restart.
        if (SpotifyAuth.session.hasAuthorizedBefore()) playbackViewModel.onSignedIn()

        SpotifyAuth.loginLauncher = authStarter

        // Resume lifecycle hook for gentle auto-reconnect
        lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                playbackViewModel.onResume()
            } else if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                playbackViewModel.onPause()
            }
        })

        setContent {
            SpotifyLyricProxyTheme {
                val onboardingDone by com.example.spotifylyricsproxy.core.AppSettings.onboardingDone
                // One continuous shot from the guide into the player: the guide zooms
                // past the camera while the player settles in behind it.
                androidx.compose.animation.AnimatedContent(
                    targetState = onboardingDone,
                    transitionSpec = {
                        (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(700, delayMillis = 150)) +
                            androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(900), initialScale = 0.9f)) togetherWith
                            (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(500)) +
                                androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(600), targetScale = 1.18f))
                    },
                    label = "onboardingToPlayer"
                ) { done ->
                    if (done) {
                        AppNavigation(
                            playbackViewModel = playbackViewModel,
                            cacheViewModel = cacheViewModel,
                            precacheViewModel = precacheViewModel
                        )
                    } else {
                        val isDark = ThemePreferences.isDarkTheme()
                        LaunchedEffect(isDark) {
                            val barStyle = if (isDark) {
                                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                            } else {
                                SystemBarStyle.light(
                                    android.graphics.Color.TRANSPARENT,
                                    androidx.compose.ui.graphics.Color(0x26000000).toArgb()
                                )
                            }
                            enableEdgeToEdge(
                                statusBarStyle = barStyle,
                                navigationBarStyle = barStyle
                            )
                        }
                        OnboardingScreen(onFinish = com.example.spotifylyricsproxy.core.AppSettings::finishOnboarding)
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != AUTH_REQ_CODE) return
        if (SpotifyAuth.onLoginResult(AuthorizationClient.getResponse(resultCode, data))) {
            playbackViewModel.onSignedIn()
            precacheViewModel.loadPlaylists()
        }
    }

    override fun onDestroy() {
        if (SpotifyAuth.loginLauncher === authStarter) {
            SpotifyAuth.loginLauncher = null
        }
        super.onDestroy()
    }

    companion object {
        private const val AUTH_REQ_CODE = 0x10
    }
}
