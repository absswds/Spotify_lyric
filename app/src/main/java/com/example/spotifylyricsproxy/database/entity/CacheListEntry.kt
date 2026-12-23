package com.example.spotifylyricsproxy.database.entity

import androidx.room.ColumnInfo

/** What the cache list shows: everything but the lyric text, which is loaded on tap. */
data class CacheListEntry(
    @ColumnInfo(name = "spotify_track_id") val spotifyTrackId: String,
    val title: String = "",
    val artist: String = "",
    val source: String = "lrclib",
    @ColumnInfo(name = "fetch_status") val fetchStatus: String = "success",
    @ColumnInfo(name = "has_lyrics") val hasLyrics: Boolean = false
)
