package com.example.spotifylyricsproxy.lyrics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrecachePolicyTest {

    private val lineLrc = "[00:10.00]Line one\n[00:14.00]Line two"
    private val wordYrc = "[10000,3000](10000,1500,0)Line (11500,1500,0)one\n" +
        "[14000,3000](14000,1500,0)Line (15500,1500,0)two"
    private val wordTtml = """
        <tt xmlns="http://www.w3.org/ns/ttml">
          <body><div>
            <p begin="00:10.000" end="00:13.000"><span begin="00:10.000" end="00:11.500">Line </span><span begin="00:11.500" end="00:13.000">one</span></p>
          </div></body>
        </tt>
    """.trimIndent()
    private val lineOnlyTtml = """
        <tt xmlns="http://www.w3.org/ns/ttml">
          <body><div>
            <p begin="00:10.000" end="00:13.000">Line one</p>
          </div></body>
        </tt>
    """.trimIndent()

    @Test
    fun `cacheMatchesPreference rejects null blank or unparseable lyrics`() {
        for (preferWords in listOf(true, false)) {
            assertFalse(cacheMatchesPreference(null, preferWords))
            assertFalse(cacheMatchesPreference("", preferWords))
            assertFalse(cacheMatchesPreference("   \n  ", preferWords))
            assertFalse(cacheMatchesPreference("Plain untimed lyrics", preferWords))
        }
    }

    @Test
    fun `cacheMatchesPreference matches word and line formats accurately`() {
        assertFalse(cacheMatchesPreference(lineLrc, preferWords = true))
        assertTrue(cacheMatchesPreference(lineLrc, preferWords = false))

        assertTrue(cacheMatchesPreference(wordYrc, preferWords = true))
        assertFalse(cacheMatchesPreference(wordYrc, preferWords = false))

        assertTrue(cacheMatchesPreference(wordTtml, preferWords = true))
        assertFalse(cacheMatchesPreference(wordTtml, preferWords = false))

        assertFalse(cacheMatchesPreference(lineOnlyTtml, preferWords = true))
        assertTrue(cacheMatchesPreference(lineOnlyTtml, preferWords = false))
    }

    @Test
    fun `isStage1PrecacheSource partitions sources by word preference`() {
        assertTrue(isStage1PrecacheSource("amll", preferWords = true))
        assertTrue(isStage1PrecacheSource("netease", preferWords = true))
        assertTrue(isStage1PrecacheSource("qqmusic", preferWords = true))
        assertTrue(isStage1PrecacheSource("kugou", preferWords = true))
        assertFalse(isStage1PrecacheSource("lrclib", preferWords = true))

        assertTrue(isStage1PrecacheSource("lrclib", preferWords = false))
        assertTrue(isStage1PrecacheSource("netease", preferWords = false))
        assertFalse(isStage1PrecacheSource("amll", preferWords = false))
        assertFalse(isStage1PrecacheSource("qqmusic", preferWords = false))
        assertFalse(isStage1PrecacheSource("kugou", preferWords = false))
    }
}
