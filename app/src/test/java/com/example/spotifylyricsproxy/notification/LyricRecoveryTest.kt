package com.example.spotifylyricsproxy.notification

import com.example.spotifylyricsproxy.lyrics.LyricStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricRecoveryTest {
    private fun needs(
        status: LyricStatus,
        hasLines: Boolean = true,
        source: String = "lrclib",
        online: Boolean = true,
        searched: Boolean = false
    ) = needsLyricRecovery(status, hasLines, source, online, searched)

    @Test
    fun `failures and empty screens are fetched again`() {
        assertTrue(needs(LyricStatus.NotFound, hasLines = false, searched = true))
        assertTrue(needs(LyricStatus.Error("x"), searched = true))
        assertTrue(needs(LyricStatus.LowConfidence(10), hasLines = false, searched = true))
        assertFalse(needs(LyricStatus.Searching, hasLines = false))
    }

    @Test
    fun `line lyrics from lrclib are looked up online only once`() {
        assertTrue(needs(LyricStatus.Synced(90)))
        assertFalse(needs(LyricStatus.Synced(90), searched = true))
        assertFalse(needs(LyricStatus.Synced(90), online = false))
        assertFalse(needs(LyricStatus.Synced(90), source = "netease"))
    }
}
