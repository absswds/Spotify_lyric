package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.core.ChineseConverter
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.database.dao.LyricCacheDao
import com.example.spotifylyricsproxy.database.dao.RejectedLyricMatchDao
import com.example.spotifylyricsproxy.database.dao.TrackPlayHistoryDao
import com.example.spotifylyricsproxy.database.entity.CacheListEntry
import com.example.spotifylyricsproxy.database.entity.LyricCacheEntity
import com.example.spotifylyricsproxy.database.entity.RejectedLyricMatchEntity
import com.example.spotifylyricsproxy.database.entity.TrackPlayHistoryEntity
import com.example.spotifylyricsproxy.lyrics.lrclib.LyricsSearchRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeCacheDao : LyricCacheDao {
    val rows = LinkedHashMap<String, LyricCacheEntity>()
    override suspend fun getByTrackId(trackId: String) = rows[trackId]
    override suspend fun getByTitle(title: String) = rows.values.filter { it.title.equals(title, ignoreCase = true) }
    override suspend fun upsert(entity: LyricCacheEntity) { rows[entity.spotifyTrackId] = entity }
    override suspend fun delete(trackId: String) { rows.remove(trackId) }
    override suspend fun deleteBySource(source: String) { rows.values.removeAll { it.source == source } }
    override suspend fun deleteAll() = rows.clear()
    override suspend fun count() = rows.size
    override fun observeList(): Flow<List<CacheListEntry>> = emptyFlow()
}

private class FakeHistoryDao : TrackPlayHistoryDao {
    override suspend fun getByTrackId(trackId: String): TrackPlayHistoryEntity? = null
    override suspend fun upsert(entity: TrackPlayHistoryEntity) = Unit
    override suspend fun incrementPlayCount(trackId: String, now: Long) = Unit
}

private class FakeRejectedDao : RejectedLyricMatchDao {
    val rows = mutableListOf<RejectedLyricMatchEntity>()
    override suspend fun getByTrackId(trackId: String) = rows.filter { it.spotifyTrackId == trackId }
    override suspend fun insert(entity: RejectedLyricMatchEntity) {
        if (rows.none { it.spotifyTrackId == entity.spotifyTrackId && it.sourceLyricId == entity.sourceLyricId }) rows += entity
    }
    override suspend fun remove(trackId: String, sourceLyricId: String) {
        rows.removeAll { it.spotifyTrackId == trackId && it.sourceLyricId == sourceLyricId }
    }
}

private class FakePrefs : LyricPrefs {
    override var preferWords = false
    override var useUnofficialSources = true
    override var cacheUnofficial: Boolean? = true
    override val globalOffsetMs = 0L
    override fun sourceOffsetMs(trackId: String, source: String): Long? = null
    override fun setSourceOffsetMs(trackId: String, source: String, value: Long) = Unit
}

private class FakeSource(override val name: String, var found: List<LyricCandidate>) : LyricsSource {
    var searches = 0
    override suspend fun search(request: LyricsSearchRequest): List<LyricCandidate> {
        searches++
        return found
    }
}

class LyricsRepositoryTest {
    private val track = "4uLU6hMCjMI75M1A2tKUQC"
    private val cacheDao = FakeCacheDao()
    private val rejectedDao = FakeRejectedDao()
    private val prefs = FakePrefs()

    private fun candidate(source: String, id: Long, text: String, artist: String = "Singer") = LyricCandidate(
        id = id, source = source, trackName = "Song", artistName = artist, durationMs = 200_000,
        syncedLyrics = "[00:01.00]$text one\n[00:05.00]$text two"
    )

    private val lrclib = FakeSource("lrclib", listOf(candidate("lrclib", 1, "wrong")))
    private val netease = FakeSource("netease", listOf(candidate("netease", 2, "right")))

    private fun repository() = LyricsRepository(
        LyricsCacheStore(cacheDao, FakeHistoryDao(), rejectedDao, prefs, Dispatchers.Unconfined),
        LyricsSearcher(prefs, listOf(lrclib), listOf(netease)) { System.nanoTime() / 1_000_000 },
        prefs,
        Dispatchers.Unconfined
    )

    private suspend fun LyricsRepository.play(online: Boolean = true) =
        fetchLyrics(track, "Song", "Singer", durationMs = 200_000, allowOnline = online)

    private fun LyricsRepository.firstLine() = parsedLyrics.value.firstOrNull()?.text

    @Before
    fun setUp() {
        ChineseConverter.jvmOverride = { text, _ -> text }
    }

    @After
    fun tearDown() {
        ChineseConverter.jvmOverride = null
    }

    @Test
    fun `the best candidate is shown and cached`() = runBlocking {
        val repo = repository()
        repo.play()
        assertEquals("wrong one", repo.firstLine())
        assertEquals("lrclib", cacheDao.rows[track]?.source)
    }

    @Test
    fun `marked wrong lyrics are replaced and stay away`() = runBlocking {
        val repo = repository()
        repo.play()
        repo.rejectCurrentMatch()
        assertEquals("right one", repo.firstLine())
        assertEquals("netease", cacheDao.rows[track]?.source)

        val later = repository()
        later.play()
        assertEquals("right one", later.firstLine())
        later.reSearch()
        assertEquals("right one", later.firstLine())
    }

    @Test
    fun `marking the only result wrong leaves nothing and no cache`() = runBlocking {
        netease.found = emptyList()
        val repo = repository()
        repo.play()
        repo.rejectCurrentMatch()
        assertNull(repo.firstLine())
        assertNull(cacheDao.rows[track])
        assertTrue(repo.lyricStatus.value is LyricStatus.LowConfidence)

        val later = repository()
        later.play()
        assertNull(later.firstLine())
    }

    @Test
    fun `picking a rejected candidate by hand brings it back`() = runBlocking {
        val repo = repository()
        repo.play()
        repo.rejectCurrentMatch()
        repo.selectCandidate(repo.candidates.value.indexOfFirst { it.source == "lrclib" })
        assertEquals("wrong one", repo.firstLine())
        assertTrue(rejectedDao.rows.isEmpty())

        val later = repository()
        later.play()
        assertEquals("wrong one", later.firstLine())
    }

    @Test
    fun `a hand picked version is final`() = runBlocking {
        val repo = repository()
        repo.play()
        repo.selectCandidate(repo.candidates.value.indexOfFirst { it.source == "netease" })
        val searches = lrclib.searches

        val later = repository()
        later.play()
        assertEquals("right one", later.firstLine())
        assertEquals(searches, lrclib.searches)
    }

    @Test
    fun `imported lyrics are shown without searching, even after being marked wrong before`() = runBlocking {
        val repo = repository()
        val imported = "[00:01.00]wrong one\n[00:05.00]wrong two"
        repo.play()
        repo.rejectCurrentMatch()
        repo.saveManualLyrics(track, "Song", "Singer", durationMs = 200_000, lrcText = imported)

        val searches = lrclib.searches
        val later = repository()
        later.play()
        assertEquals("wrong one", later.firstLine())
        assertEquals(searches, lrclib.searches)
    }

    @Test
    fun `another singer's song is neither shown nor cached`() = runBlocking {
        lrclib.found = listOf(candidate("lrclib", 1, "cover", artist = "Somebody Else"))
        netease.found = emptyList()
        val repo = repository()
        repo.play()
        assertNull(repo.firstLine())
        assertNull(cacheDao.rows[track])
    }

    @Test
    fun `without permission to go online only the cache answers`() = runBlocking {
        val repo = repository()
        repo.play(online = false)
        assertEquals(LyricStatus.MobileDataRestricted, repo.lyricStatus.value)
        assertEquals(0, lrclib.searches)
    }

    @Test
    fun `precache stores once and then reuses the row`() = runBlocking {
        val repo = repository()
        assertTrue(repo.precacheTrack(track, "Song", "Singer", 200_000))
        val searches = lrclib.searches
        assertTrue(repo.precacheTrack(track, "Song", "Singer", 200_000))
        assertEquals(searches, lrclib.searches)
        assertNull("precache never changes the screen", repo.firstLine())
    }

    @Test
    fun `declining to cache unofficial lyrics keeps them out of the database`() = runBlocking {
        prefs.cacheUnofficial = false
        lrclib.found = emptyList()
        val repo = repository()
        repo.play()
        assertEquals("right one", repo.firstLine())
        assertNull(cacheDao.rows[track])
    }
}
