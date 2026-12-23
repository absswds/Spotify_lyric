package com.example.spotifylyricsproxy.notification

import com.example.spotifylyricsproxy.lyrics.LyricStatus

/**
 * Whether reopening the app should fetch the current track's lyrics again: after a failure,
 * when nothing is shown, or once to look online for something better than line-only LRCLIB.
 */
internal fun needsLyricRecovery(
    status: LyricStatus,
    hasLines: Boolean,
    source: String,
    onlineAllowed: Boolean,
    searchedOnline: Boolean
): Boolean = when {
    status is LyricStatus.Searching -> false
    status is LyricStatus.Error || status is LyricStatus.NotFound ||
        status is LyricStatus.MobileDataRestricted || status is LyricStatus.Idle -> true
    !hasLines -> true
    else -> source == "lrclib" && onlineAllowed && !searchedOnline
}
