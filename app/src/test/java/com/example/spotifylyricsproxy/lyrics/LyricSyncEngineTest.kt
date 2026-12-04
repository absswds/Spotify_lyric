package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.model.LrcLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricSyncEngineTest {

    @Test
    fun `findActiveIndices returns all overlapping duet lines`() {
        val lines = listOf(
            LrcLine(startMs = 10_000L, text = "Singer A", endMs = 15_000L, isSecondaryVoice = false),
            LrcLine(startMs = 12_000L, text = "Singer B", endMs = 16_000L, isSecondaryVoice = true),
            LrcLine(startMs = 17_000L, text = "Next", endMs = 20_000L)
        )
        assertEquals(emptySet<Int>(), LyricSyncEngine.findActiveIndices(lines, 9_000L))
        assertEquals(setOf(0), LyricSyncEngine.findActiveIndices(lines, 10_500L))
        assertEquals(setOf(0, 1), LyricSyncEngine.findActiveIndices(lines, 13_000L))
        assertEquals(setOf(1), LyricSyncEngine.findActiveIndices(lines, 15_500L))
        // Brief gap after line 1 ends: retains lastStarted (1)
        assertEquals(setOf(1), LyricSyncEngine.findActiveIndices(lines, 16_500L))
        assertEquals(setOf(2), LyricSyncEngine.findActiveIndices(lines, 17_500L))
    }

    @Test
    fun `findPrimaryActiveLine prefers non-background vocal over overlapping x-bg`() {
        val lines = listOf(
            LrcLine(startMs = 10_000L, text = "Main", endMs = 14_000L, isBackgroundVocal = false),
            LrcLine(startMs = 11_000L, text = "(Harmony)", endMs = 14_000L, isBackgroundVocal = true)
        )
        val active = LyricSyncEngine.findActiveIndices(lines, 12_000L)
        assertEquals(setOf(0, 1), active)
        assertEquals(lines[0], LyricSyncEngine.findPrimaryActiveLine(lines, active, 12_000L))
    }

    @Test
    fun `plain LRC without endMs highlights all lines sharing exact startMs`() {
        val lines = listOf(
            LrcLine(startMs = 10_000L, text = "Left", endMs = null, isSecondaryVoice = false),
            LrcLine(startMs = 10_000L, text = "Right", endMs = null, isSecondaryVoice = true),
            LrcLine(startMs = 15_000L, text = "After", endMs = null)
        )
        val active = LyricSyncEngine.findActiveIndices(lines, 11_000L)
        assertEquals(setOf(0, 1), active)
        assertTrue(LyricSyncEngine.findActiveIndices(lines, 15_500L) == setOf(2))
    }
}
