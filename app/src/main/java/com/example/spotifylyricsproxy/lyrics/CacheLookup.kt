package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.ChineseConverter
import kotlin.math.abs

private val SPOTIFY_TRACK_ID_REGEX = Regex("^[A-Za-z0-9]{22}$")
private val ARTIST_SPLIT_REGEX = Regex(""",|、|&| feat| ft\.""")
private const val MAX_DURATION_DIFF_MS = 3_000L

/** Returns true when [id] is a bare 22-character alphanumeric Spotify track ID. */
fun isSpotifyTrackId(id: String): Boolean = SPOTIFY_TRACK_ID_REGEX.matches(id)

/**
 * Checks whether a cached row matches the currently playing track by title, duration,
 * and artist when the primary track ID lookup misses.
 */
fun cacheMatchesTrack(
    entityTitle: String,
    entityArtist: String,
    entityDurationMs: Long,
    title: String,
    artist: String,
    durationMs: Long
): Boolean {
    val normEntityTitle = ChineseConverter.toTraditional(entityTitle.trim())
    val normTitle = ChineseConverter.toTraditional(title.trim())
    if (normEntityTitle.isEmpty() || normTitle.isEmpty() || !normEntityTitle.equals(normTitle, ignoreCase = true)) {
        return false
    }

    if (entityDurationMs > 0L && durationMs > 0L && abs(entityDurationMs - durationMs) > MAX_DURATION_DIFF_MS) {
        return false
    }

    val normEntityArtist = ChineseConverter.toTraditional(entityArtist.trim()).lowercase()
    val normArtist = ChineseConverter.toTraditional(artist.trim()).lowercase()
    if (normEntityArtist.isEmpty() || normArtist.isEmpty()) {
        return false
    }

    if (normEntityArtist.contains(normArtist) || normArtist.contains(normEntityArtist)) {
        return true
    }

    val firstEntityArtist = normEntityArtist.split(ARTIST_SPLIT_REGEX, limit = 2).first().trim()
    val firstArtist = normArtist.split(ARTIST_SPLIT_REGEX, limit = 2).first().trim()
    return firstEntityArtist.isNotEmpty() && firstEntityArtist == firstArtist
}
