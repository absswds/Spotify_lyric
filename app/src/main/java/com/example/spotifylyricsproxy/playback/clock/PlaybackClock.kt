package com.example.spotifylyricsproxy.playback.clock

import android.os.SystemClock
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull

class PlaybackClock {
    @Volatile private var basePositionMs: Long = 0
    @Volatile private var baseElapsedRealtime: Long = 0
    @Volatile private var isPaused: Boolean = true
    @Volatile private var durationMs: Long = 0

    private val wakeSignal = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    fun update(positionMs: Long, paused: Boolean, duration: Long) {
        val wasPaused = isPaused
        basePositionMs = positionMs.coerceAtLeast(0L)
        baseElapsedRealtime = SystemClock.elapsedRealtime()
        isPaused = paused
        durationMs = duration
        if (wasPaused != paused) {
            wakeSignal.tryEmit(Unit)
        }
    }

    fun estimatedPositionMs(): Long {
        if (isPaused) return clampPosition(basePositionMs, durationMs)
        val elapsed = (SystemClock.elapsedRealtime() - baseElapsedRealtime).coerceAtLeast(0L)
        val estimated = basePositionMs + elapsed
        return clampPosition(estimated, durationMs)
    }

    fun tick(intervalMs: Long = 300): Flow<Long> = flow {
        while (true) {
            if (!isPaused) {
                emit(estimatedPositionMs())
                withTimeoutOrNull(intervalMs) { wakeSignal.first() }
            } else {
                emit(clampPosition(basePositionMs, durationMs))
                withTimeoutOrNull(if (intervalMs < 2000) 2000 else intervalMs) { wakeSignal.first() }
            }
        }
    }

    companion object {
        /** Clamps playback position safely when duration is unknown (< 0) or unset (0). */
        internal fun clampPosition(positionMs: Long, durationMs: Long): Long =
            if (durationMs > 0L) positionMs.coerceIn(0L, durationMs)
            else positionMs.coerceAtLeast(0L)
    }
}
