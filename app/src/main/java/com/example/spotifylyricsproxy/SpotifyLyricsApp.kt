package com.example.spotifylyricsproxy

import android.app.Application
import android.content.Context
import com.example.spotifylyricsproxy.core.AppSettings
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyTokenStore
import com.example.spotifylyricsproxy.ui.playback.LyricDisplayPreferences
import com.example.spotifylyricsproxy.ui.theme.LocaleHelper
import com.example.spotifylyricsproxy.ui.theme.ThemePreferences

class SpotifyLyricsApp : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LocaleHelper.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        ThemePreferences.init(this)
        LyricDisplayPreferences.init(this)
        AppSettings.init(this)
        SpotifyTokenStore.init(this)
    }
}
