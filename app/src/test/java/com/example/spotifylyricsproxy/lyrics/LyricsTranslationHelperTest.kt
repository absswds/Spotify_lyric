package com.example.spotifylyricsproxy.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTranslationHelperTest {

    @Test
    fun `isNonTranslatable filters vocalizations and symbols but keeps real lines`() {
        assertTrue(LyricsTranslationHelper.isNonTranslatable(""))
        assertTrue(LyricsTranslationHelper.isNonTranslatable("   "))
        assertTrue(LyricsTranslationHelper.isNonTranslatable("♪ ♫ ~ ..."))
        assertTrue(LyricsTranslationHelper.isNonTranslatable("Ooh, yeah!"))
        assertTrue(LyricsTranslationHelper.isNonTranslatable("La la la"))
        assertTrue(LyricsTranslationHelper.isNonTranslatable("Uh-huh, oh-oh"))
        assertTrue(LyricsTranslationHelper.isNonTranslatable("啦啦啦"))

        assertFalse(LyricsTranslationHelper.isNonTranslatable("Yeah, I love you"))
        assertFalse(LyricsTranslationHelper.isNonTranslatable("Oh my god, what a night"))
        assertFalse(LyricsTranslationHelper.isNonTranslatable("君の声が聞こえる"))
        assertTrue(LyricsTranslationHelper.isNonTranslatable("OP: Warner Chappell"))
        assertTrue(LyricsTranslationHelper.isNonTranslatable("词：李荣浩"))
        assertTrue(LyricsTranslationHelper.isNonTranslatable("Produced by: Timbaland"))
    }

    @Test
    fun `detectSongDominantScript ignores stray kana in Chinese song`() {
        val chineseWithStrayNo = "昨天的爱已回不来\n我们的爱の故事\n这样的夜晚让人难忘\n今夜月色真美"
        assertEquals("zh", LyricsTranslationHelper.detectSongDominantScript(chineseWithStrayNo))
        assertEquals("zh", LyricsTranslationHelper.detectScriptLang("我们的爱の故事", "zh"))

        assertEquals("ja", LyricsTranslationHelper.detectSongDominantScript("君の声が聞こえる\n夢の中で会えたら"))
        assertEquals("ko", LyricsTranslationHelper.detectSongDominantScript("사랑해요 정말로\n보고 싶어요"))
    }

    @Test
    fun `normalizeDetectedLang drops und and romanized tags and normalizes zh`() {
        assertNull(LyricsTranslationHelper.normalizeDetectedLang(null))
        assertNull(LyricsTranslationHelper.normalizeDetectedLang(""))
        assertNull(LyricsTranslationHelper.normalizeDetectedLang("und"))
        assertNull(LyricsTranslationHelper.normalizeDetectedLang("ja-Latn"))
        assertNull(LyricsTranslationHelper.normalizeDetectedLang("zh-Latn"))
        assertEquals("zh", LyricsTranslationHelper.normalizeDetectedLang("zh-CN"))
        assertEquals("zh", LyricsTranslationHelper.normalizeDetectedLang("zh-Hant"))
        assertEquals("en", LyricsTranslationHelper.normalizeDetectedLang("en-US"))
        assertEquals("ja", LyricsTranslationHelper.normalizeDetectedLang("ja"))
    }

    @Test
    fun `detectScriptLang separates Japanese Korean Chinese and defers Latin`() {
        assertEquals("ja", LyricsTranslationHelper.detectScriptLang("君の声が聞こえる", null))
        assertEquals("ko", LyricsTranslationHelper.detectScriptLang("사랑해요", null))
        assertEquals("zh", LyricsTranslationHelper.detectScriptLang("夜空中最亮的星", null))
        assertEquals("ja", LyricsTranslationHelper.detectScriptLang("東京", songDominantLang = "ja"))
        assertNull(LyricsTranslationHelper.detectScriptLang("I wanna hold your hand", null))
        assertNull(LyricsTranslationHelper.detectScriptLang("Yeah, 東京", null))
    }

    @Test
    fun `preprocessForTranslation normalizes all caps and expands English slang`() {
        val allCaps = LyricsTranslationHelper.preprocessForTranslation("I'M GONNA LOVE YOU", "en")
        assertEquals("I'm going to love you", allCaps)

        val slang = LyricsTranslationHelper.preprocessForTranslation("Imma tryna tell u ’cause I’m nothin'", "en")
        assertEquals("I'm going to trying to tell u because I'm nothing", slang)
    }

    @Test
    fun `postprocessTranslation removes CJK spaces and suppresses identical outputs`() {
        assertEquals(
            "你好，世界！",
            LyricsTranslationHelper.postprocessTranslation("Hello, world!", "你好 ， 世界 ！", "zh")
        )
        assertNull(
            LyricsTranslationHelper.postprocessTranslation("Hello!", "hello!", "en")
        )
        assertNull(
            LyricsTranslationHelper.postprocessTranslation("Baby", "   ", "zh")
        )
    }

    @Test
    fun `parseGoogleTranslateResponse and alignBatchLines handle multi-segment responses`() {
        val json = """[[["你好\n","Hello\n",null,null,1],["世界","world",null,null,1]],null,"en"]"""
        val parsed = LyricsTranslationHelper.parseGoogleTranslateResponse(json)
        assertEquals("你好\n世界", parsed)
        assertEquals(listOf("你好", "世界"), LyricsTranslationHelper.alignBatchLines(2, parsed!!))
        assertNull(LyricsTranslationHelper.alignBatchLines(3, parsed))
    }

    @Test
    fun `splitIntoBatches respects maxItems and maxChars`() {
        val items = (0 until 5).map { it to "1234567890" }
        val byItems = LyricsTranslationHelper.splitIntoBatches(items, maxItems = 2, maxChars = 1000)
        assertEquals(3, byItems.size)
        assertEquals(2, byItems[0].size)
        assertEquals(2, byItems[1].size)
        assertEquals(1, byItems[2].size)

        val byChars = LyricsTranslationHelper.splitIntoBatches(items, maxItems = 10, maxChars = 22)
        assertEquals(3, byChars.size)
    }
}
