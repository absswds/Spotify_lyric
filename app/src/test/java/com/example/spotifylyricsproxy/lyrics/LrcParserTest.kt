package com.example.spotifylyricsproxy.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {

    @Test
    fun `parse standard LRC with 2-digit milliseconds`() {
        val lrc = """
            [00:15.20]First line
            [00:30.50]Second line
            [01:00.00]Third line
        """.trimIndent()

        val result = LrcParser.parse(lrc)

        assertEquals(3, result.size)
        assertEquals(15200L, result[0].startMs)
        assertEquals("First line", result[0].text)
        assertEquals(30500L, result[1].startMs)
        assertEquals(60000L, result[2].startMs) // 1*60000 + 0*1000 + 0 = 60000
        assertEquals("Third line", result[2].text)
    }

    @Test
    fun `parse LRC with 3-digit milliseconds`() {
        val lrc = """
            [00:36.200]Line A
            [01:02.100]Line B
        """.trimIndent()

        val result = LrcParser.parse(lrc)

        assertEquals(2, result.size)
        assertEquals(36200L, result[0].startMs)
        assertEquals(62100L, result[1].startMs) // 1*60000 + 2*1000 + 100 = 62100
    }

    @Test
    fun `lines are sorted by startMs`() {
        val lrc = """
            [01:00.00]Third
            [00:30.00]Second
            [00:10.00]First
        """.trimIndent()

        val result = LrcParser.parse(lrc)

        assertEquals(3, result.size)
        assertEquals(10000L, result[0].startMs)
        assertEquals(30000L, result[1].startMs)
        assertEquals(60000L, result[2].startMs)
    }

    @Test
    fun `ignore metadata lines without timestamps`() {
        val lrc = """
            [ti:Title]
            [ar:Artist]
            [00:10.00]Actual line
        """.trimIndent()

        val result = LrcParser.parse(lrc)

        assertEquals(1, result.size)
        assertEquals("Actual line", result[0].text)
    }

    @Test
    fun `empty input returns empty list`() {
        val result = LrcParser.parse("")
        assertTrue(result.isEmpty())
    }

    @Test
    fun `hasSyncedLyrics detects valid LRC`() {
        assertTrue(LrcParser.hasSyncedLyrics("[00:10.00]Hello"))
        assertFalse(LrcParser.hasSyncedLyrics("Plain lyrics without timestamps"))
        assertFalse(LrcParser.hasSyncedLyrics(""))
    }

    @Test
    fun `3-digit millis under 100 are not multiplied by 10`() {
        val lrc = "[00:10.050]Fifty ms\n[00:12.009]Nine ms"
        val result = LrcParser.parse(lrc)
        assertEquals(2, result.size)
        assertEquals(10_050L, result[0].startMs)
        assertEquals(12_009L, result[1].startMs)
    }

    @Test
    fun `multi-timestamp lines expand into multiple entries`() {
        val lrc = "[00:10.00][01:20.50]Chorus line"
        val result = LrcParser.parse(lrc)
        assertEquals(2, result.size)
        assertEquals(10_000L, result[0].startMs)
        assertEquals("Chorus line", result[0].text)
        assertEquals(80_500L, result[1].startMs)
        assertEquals("Chorus line", result[1].text)
    }

    @Test
    fun `UTF-8 BOM is stripped before detecting TTML or LRC`() {
        val lrc = "\uFEFF[00:05.00]First BOM line"
        val result = LrcParser.parse(lrc)
        assertEquals(1, result.size)
        assertEquals("First BOM line", result[0].text)
    }

    @Test
    fun `line-timed TTML with inline translation does not pollute main text`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="00:01.000" end="00:04.000">Hello world<span ttm:role="x-translation">你好世界</span></p>
              </div></body>
            </tt>
        """.trimIndent()
        val result = LrcParser.parse(ttml)
        assertEquals(1, result.size)
        assertEquals("Hello world", result[0].text)
        assertEquals("你好世界", result[0].translation)
    }

    @Test
    fun `packWithTranslation round-trips LRC and YRC and filters placeholder slashes`() {
        val yrc = "[1000,2000](1000,1000,0)Hello (2000,1000,0)world\n[4000,2000](4000,2000,0)Goodbye"
        val tlyric = "[00:01.00]你好世界\n[00:04.00]//"
        val packed = LrcParser.packWithTranslation(yrc, tlyric)
        val parsed = LrcParser.parse(packed)
        assertEquals(2, parsed.size)
        assertEquals("你好世界", parsed[0].translation)
        assertEquals(null, parsed[1].translation)
        assertEquals(packed, LrcParser.packWithTranslation(packed, tlyric))
    }

    @Test
    fun `mergeTranslation enforces minCoverage threshold`() {
        val lrc = "[00:10.00]Line 1\n[00:20.00]Line 2\n[00:30.00]Line 3\n[00:40.00]Line 4"
        val lines = LrcParser.parse(lrc)
        val partialTrans = "[00:10.00]第一行"
        val rejected = LrcParser.mergeTranslation(lines, partialTrans, minCoverage = 0.5f)
        assertTrue(rejected.all { it.translation == null })

        val fullTrans = "[00:10.00]第一行\n[00:20.00]第二行"
        val accepted = LrcParser.mergeTranslation(lines, fullTrans, minCoverage = 0.5f)
        assertEquals("第一行", accepted[0].translation)
        assertEquals("第二行", accepted[1].translation)
    }
}
