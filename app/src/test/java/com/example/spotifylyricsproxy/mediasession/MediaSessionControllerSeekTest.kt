package com.example.spotifylyricsproxy.mediasession

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSessionControllerSeekTest {

    @Test
    fun steadyPlaybackIsNotAJump() {
        assertFalse(
            MediaSessionController.positionJumped(
                lastPos = 10_000L,
                lastAt = 1_000L,
                lastPlaying = true,
                now = 6_000L,
                newPos = 15_000L
            )
        )
    }

    @Test
    fun forwardSeek30sIsAJump() {
        assertTrue(
            MediaSessionController.positionJumped(
                lastPos = 10_000L,
                lastAt = 1_000L,
                lastPlaying = true,
                now = 2_000L,
                newPos = 41_000L
            )
        )
    }

    @Test
    fun backwardSeekIsAJump() {
        assertTrue(
            MediaSessionController.positionJumped(
                lastPos = 60_000L,
                lastAt = 1_000L,
                lastPlaying = true,
                now = 2_000L,
                newPos = 20_000L
            )
        )
    }

    @Test
    fun pausedWithSamePositionIsNotAJump() {
        assertFalse(
            MediaSessionController.positionJumped(
                lastPos = 30_000L,
                lastAt = 1_000L,
                lastPlaying = false,
                now = 60_000L,
                newPos = 30_000L
            )
        )
    }

    @Test
    fun pausedThenPositionChangedBy5sIsAJump() {
        assertTrue(
            MediaSessionController.positionJumped(
                lastPos = 30_000L,
                lastAt = 1_000L,
                lastPlaying = false,
                now = 2_000L,
                newPos = 35_000L
            )
        )
    }

    @Test
    fun driftOf1sIsNotAJump() {
        assertFalse(
            MediaSessionController.positionJumped(
                lastPos = 10_000L,
                lastAt = 1_000L,
                lastPlaying = true,
                now = 6_000L,
                newPos = 16_000L
            )
        )
        assertFalse(
            MediaSessionController.positionJumped(
                lastPos = 10_000L,
                lastAt = 1_000L,
                lastPlaying = true,
                now = 6_000L,
                newPos = 14_000L
            )
        )
    }
}
