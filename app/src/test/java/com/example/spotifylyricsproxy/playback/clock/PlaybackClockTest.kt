package com.example.spotifylyricsproxy.playback.clock

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackClockTest {

    @Test
    fun `clampPosition handles negative and zero duration safely`() {
        assertEquals(5_000L, PlaybackClock.clampPosition(5_000L, -1L))
        assertEquals(5_000L, PlaybackClock.clampPosition(5_000L, 0L))
        assertEquals(0L, PlaybackClock.clampPosition(-500L, -1L))
        assertEquals(180_000L, PlaybackClock.clampPosition(200_000L, 180_000L))
    }
}
