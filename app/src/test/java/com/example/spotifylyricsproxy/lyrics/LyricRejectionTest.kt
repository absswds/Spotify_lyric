package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.database.entity.RejectedLyricMatchEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricRejectionTest {
    private val lrc = "[00:01.00]first line\n[00:05.00]second line"
    private val other = "[00:01.00]another song\n[00:05.00]second line"

    private fun candidate(source: String, id: Long, synced: String? = lrc) =
        LyricCandidate(id = id, source = source, syncedLyrics = synced)

    private fun row(source: String, key: String) =
        RejectedLyricMatchEntity(spotifyTrackId = "t", source = source, sourceLyricId = key)

    private fun allowed(candidates: List<LyricCandidate>, vararg rows: RejectedLyricMatchEntity) =
        LyricMatcher.filterRejected(candidates, LyricRejection.keys(rows.toList()))

    @Test
    fun `an id rejection stays with its source`() {
        val netease = candidate("netease", 7, other)
        val lrclib = candidate("lrclib", 7)
        assertEquals(listOf(lrclib), allowed(listOf(netease, lrclib), row("netease", "netease:7")))
    }

    @Test
    fun `rejecting one candidate without an id keeps the others without an id`() {
        val amll = candidate("amll", 0)
        val kugou = candidate("kugou", 0, other)
        val key = LyricRejection.fingerprint(amll.syncedLyrics)!!
        assertEquals(listOf(kugou), allowed(listOf(amll, kugou), row("amll", key)))
    }

    @Test
    fun `the same text is rejected whichever way it is packaged`() {
        val key = LyricRejection.fingerprint(lrc)!!
        assertEquals(key, LyricRejection.fingerprint(LrcParser.packWithTranslation(lrc, "[00:01.00]翻译")))
        assertEquals(emptyList<LyricCandidate>(), allowed(listOf(candidate("qqmusic", 9)), row("cache", key)))
        assertNotEquals(key, LyricRejection.fingerprint(other))
    }

    @Test
    fun `rows written by older versions still apply to their source`() {
        val kept = candidate("qqmusic", 42, other)
        assertEquals(listOf(kept), allowed(listOf(candidate("lrclib", 42), kept), row("lrclib", "42")))
    }

    @Test
    fun `nothing to recognise without text`() {
        assertNull(LyricRejection.fingerprint(null as String?))
        assertNull(LyricRejection.fingerprint(""))
        assertNull(LyricRejection.idKey("amll", 0))
    }
}
