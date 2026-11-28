package com.example.spotifylyricsproxy.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf

/**
 * App-wide settings that are read outside the UI (lyric sync in the repository/service).
 * Snapshot state so Compose screens observe changes directly.
 */
object AppSettings {
    private const val PREFS_NAME = "app_settings"
    private const val KEY_GLOBAL_OFFSET = "global_offset_ms"
    private const val KEY_ONBOARDING_DONE = "onboarding_done"
    private const val KEY_TOUR_DONE = "tour_done"
    private const val KEY_CACHE_UNOFFICIAL = "cache_unofficial_sources"
    private const val KEY_USE_UNOFFICIAL = "use_unofficial_sources"
    private const val KEY_FOLLOW_OTHER = "follow_other_devices"
    private const val KEY_PREFER_WORD = "prefer_word_lyrics"

    /** Clamp for the global offset stepper: ±5 s. */
    const val GLOBAL_OFFSET_LIMIT_MS = 5_000L

    @Volatile
    private var prefs: SharedPreferences? = null

    /** Positive = lyrics later. Added to every song's own offset. */
    val globalOffsetMs: MutableLongState = mutableLongStateOf(0L)

    /** False until the first-launch guide has been finished or skipped. */
    val onboardingDone = mutableStateOf(true)

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            globalOffsetMs.longValue = p.getLong(KEY_GLOBAL_OFFSET, 0L)
            onboardingDone.value = p.getBoolean(KEY_ONBOARDING_DONE, false)
            tourDone.value = p.getBoolean(KEY_TOUR_DONE, false)
            followOtherDevices.value = p.getBoolean(KEY_FOLLOW_OTHER, true)
            useUnofficialSources.value = p.getBoolean(KEY_USE_UNOFFICIAL, true)
            preferWordLyrics.value = p.getBoolean(KEY_PREFER_WORD, true)
            cacheUnofficial.value = p.getBoolean(KEY_CACHE_UNOFFICIAL, true)
            prefs = p
        }
    }

    /** False until the player's button tour has been shown once. */
    val tourDone = mutableStateOf(true)

    fun finishTour() {
        prefs?.edit()?.putBoolean(KEY_TOUR_DONE, true)?.apply()
        tourDone.value = true
    }

    fun replayTour() {
        prefs?.edit()?.putBoolean(KEY_TOUR_DONE, false)?.apply()
        tourDone.value = false
    }

    fun finishOnboarding() {
        prefs?.edit()?.putBoolean(KEY_ONBOARDING_DONE, true)?.apply()
        onboardingDone.value = true
    }

    /** A song's own offset for one lyric source; sources are timed differently. */
    fun sourceOffsetMs(trackId: String, source: String): Long? =
        prefs?.takeIf { it.contains("offset|$trackId|$source") }?.getLong("offset|$trackId|$source", 0L)

    fun setSourceOffsetMs(trackId: String, source: String, value: Long) {
        prefs?.edit()?.putLong("offset|$trackId|$source", value)?.apply()
    }

    /** Whether unofficial lyric sources may be cached locally; on by default unless the user declines. */
    val cacheUnofficial = mutableStateOf<Boolean?>(true)

    /** Follow (and control) playback on other Spotify Connect devices through the Web API. */
    val followOtherDevices = mutableStateOf(true)

    fun setFollowOtherDevices(value: Boolean) {
        prefs?.edit()?.putBoolean(KEY_FOLLOW_OTHER, value)?.apply()
        followOtherDevices.value = value
    }

    /** Whether NetEase, QQ Music and Kugou are queried: on by default (the guide explains them). */
    val useUnofficialSources = mutableStateOf(true)

    /** Prefer word-timed lyrics when picking a source; false prefers line-timed ones. */
    val preferWordLyrics = mutableStateOf(true)

    fun setPreferWordLyrics(value: Boolean) {
        prefs?.edit()?.putBoolean(KEY_PREFER_WORD, value)?.apply()
        preferWordLyrics.value = value
    }

    fun setUseUnofficialSources(value: Boolean) {
        prefs?.edit()?.putBoolean(KEY_USE_UNOFFICIAL, value)?.apply()
        useUnofficialSources.value = value
        // Declining also withdraws the permission to keep their lyrics on the device.
        if (!value) setCacheUnofficial(false)
    }

    fun setCacheUnofficial(value: Boolean) {
        prefs?.edit()?.putBoolean(KEY_CACHE_UNOFFICIAL, value)?.apply()
        cacheUnofficial.value = value
    }

    fun setGlobalOffsetMs(value: Long) {
        val clamped = value.coerceIn(-GLOBAL_OFFSET_LIMIT_MS, GLOBAL_OFFSET_LIMIT_MS)
        prefs?.edit()?.putLong(KEY_GLOBAL_OFFSET, clamped)?.apply()
        globalOffsetMs.longValue = clamped
    }
}
