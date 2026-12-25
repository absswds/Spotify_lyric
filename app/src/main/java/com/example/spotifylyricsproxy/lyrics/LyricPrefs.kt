package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.AppSettings

/** The settings the lyric pipeline reads; an interface so tests can set them. */
interface LyricPrefs {
    val preferWords: Boolean
    val useUnofficialSources: Boolean
    /** False only when the user declined caching unofficial lyrics. */
    val cacheUnofficial: Boolean?
    val globalOffsetMs: Long
    fun sourceOffsetMs(trackId: String, source: String): Long?
    fun setSourceOffsetMs(trackId: String, source: String, value: Long)
}

object AppLyricPrefs : LyricPrefs {
    override val preferWords get() = AppSettings.preferWordLyrics.value
    override val useUnofficialSources get() = AppSettings.useUnofficialSources.value
    override val cacheUnofficial get() = AppSettings.cacheUnofficial.value
    override val globalOffsetMs get() = AppSettings.globalOffsetMs.value
    override fun sourceOffsetMs(trackId: String, source: String) = AppSettings.sourceOffsetMs(trackId, source)
    override fun setSourceOffsetMs(trackId: String, source: String, value: Long) =
        AppSettings.setSourceOffsetMs(trackId, source, value)
}
