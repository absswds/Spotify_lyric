package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.model.LrcLine

object LyricSyncEngine {

    fun findCurrentLine(lines: List<LrcLine>, positionMs: Long): LrcLine? {
        if (lines.isEmpty()) return null
        // Binary search for the last line with startMs <= positionMs
        var lo = 0
        var hi = lines.lastIndex
        var result: LrcLine? = null
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].startMs <= positionMs) {
                result = lines[mid]
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return result
    }

    /**
     * Return all line indices currently active at [positionMs], supporting overlapping
     * duets and background vocals (`startMs <= positionMs < endMs`).
     */
    fun findActiveIndices(lines: List<LrcLine>, positionMs: Long): Set<Int> {
        if (lines.isEmpty()) return emptySet()
        var lo = 0
        var hi = lines.lastIndex
        var lastStarted = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].startMs <= positionMs) {
                lastStarted = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (lastStarted < 0) return emptySet()

        val from = (lastStarted - 8).coerceAtLeast(0)
        val to = (lastStarted + 4).coerceAtMost(lines.lastIndex)
        val active = linkedSetOf<Int>()
        for (i in from..to) {
            val line = lines[i]
            val end = line.endMs
            if (line.startMs <= positionMs && end != null && positionMs < end) {
                active.add(i)
            }
        }
        if (lines[lastStarted].endMs == null) {
            val ts = lines[lastStarted].startMs
            for (i in from..to) {
                if (lines[i].startMs == ts) active.add(i)
            }
        }
        if (active.isEmpty()) {
            if (lines[lastStarted].isBackgroundVocal) {
                val mainIdx = (lastStarted - 1 downTo from).firstOrNull { !lines[it].isBackgroundVocal }
                active.add(mainIdx ?: lastStarted)
            } else {
                active.add(lastStarted)
            }
        }
        return active
    }

    fun findPrimaryActiveLine(
        lines: List<LrcLine>,
        activeIndices: Set<Int>,
        positionMs: Long
    ): LrcLine? {
        if (activeIndices.isEmpty()) return findCurrentLine(lines, positionMs)
        val primaryIdx = activeIndices.filter { !lines[it].isBackgroundVocal }.maxOrNull()
            ?: activeIndices.maxOrNull()
        return primaryIdx?.let { lines.getOrNull(it) }
    }

    fun findNextLine(lines: List<LrcLine>, currentLine: LrcLine?): LrcLine? {
        if (lines.isEmpty() || currentLine == null) return lines.firstOrNull()
        val idx = lines.indexOf(currentLine)
        return if (idx >= 0 && idx + 1 < lines.size) lines[idx + 1] else null
    }
}
