package com.example.spotifylyricsproxy.ui.cache

import com.example.spotifylyricsproxy.database.entity.LyricCacheEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class CacheSummaryTest {

    @Test
    fun summarizeCacheEntries_countsAllStatusesAndSources() {
        val entries = listOf(
            cache("1", "success", source = "kugou"),
            cache("2", "plain_only", source = "lrclib"),
            cache("3", "not_found", source = "lrclib"),
            cache("4", "failed", source = "netease"),
            cache("5", "success", source = "amll"),
            cache("6", "success", source = "kugou")
        )

        val summary = summarizeCacheEntries(entries)

        assertEquals(6, summary.total)
        assertEquals(3, summary.success)
        assertEquals(1, summary.plainOnly)
        assertEquals(1, summary.notFound)
        assertEquals(1, summary.failed)
        assertEquals(mapOf("kugou" to 2, "lrclib" to 1, "amll" to 1), summary.bySource)
    }

    private fun cache(id: String, status: String, source: String = "lrclib") =
        LyricCacheEntity(
            spotifyTrackId = id,
            title = "Song $id",
            artist = "Artist",
            fetchStatus = status,
            source = source
        )
}
