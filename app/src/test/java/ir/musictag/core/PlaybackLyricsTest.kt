package ir.musictag.core

import org.junit.Assert.*
import org.junit.Test

class PlaybackLyricsTest {

    @Test
    fun continuationLayout_oneGroupPerEnglishLine() {
        val text = """
            [tr:fa]
            [00:10.00] Take me to church
            مرا به کلیسا ببر
            [00:20.50] I'll worship like a dog
            عبادت می‌کنم مثل یک سگ
        """.trimIndent()
        val g = PlaybackLyrics.groupsFromText(text)
        assertEquals(2, g.size)
        assertEquals("Take me to church", g[0].original)
        assertEquals("مرا به کلیسا ببر", g[0].translation)
        assertEquals(10_000, g[0].startMs)
        assertEquals(20_500, g[0].endMs)
        assertEquals("I'll worship like a dog", g[1].original)
        assertEquals("عبادت می‌کنم مثل یک سگ", g[1].translation)
        assertEquals(20_500, g[1].startMs)
        assertEquals(Int.MAX_VALUE, g[1].endMs)
        // Translation never becomes its own highlight target.
        assertEquals(-1, PlaybackLyrics.indexAt(g, 0))
        assertEquals(-1, PlaybackLyrics.indexAt(g, 9_999))
        assertEquals(0, PlaybackLyrics.indexAt(g, 10_000))
        assertEquals(0, PlaybackLyrics.indexAt(g, 15_000))
        assertEquals(1, PlaybackLyrics.indexAt(g, 20_500))
        assertEquals(1, PlaybackLyrics.indexAt(g, 90_000))
    }

    @Test
    fun duplicateStampLayout_sameTimestampIsOneGroup() {
        val text = """
            [00:10.00] Take me to church
            [00:10.00] مرا به کلیسا ببر
            [00:20.00] I'll worship like a dog
            [00:20.00] عبادت می‌کنم مثل یک سگ
        """.trimIndent()
        val g = PlaybackLyrics.groupsFromText(text)
        assertEquals(2, g.size)
        assertEquals("Take me to church", g[0].original)
        assertEquals("مرا به کلیسا ببر", g[0].translation)
        assertEquals(10_000, g[0].startMs)
        assertEquals(20_000, g[0].endMs)
        assertEquals(0, PlaybackLyrics.indexAt(g, 10_000))
        assertEquals(0, PlaybackLyrics.indexAt(g, 19_999))
        assertEquals(1, PlaybackLyrics.indexAt(g, 20_000))
    }

    @Test
    fun inlineLayout_splitForDisplay_sameHighlight() {
        val text = "[00:10.00] Take me to church / مرا به کلیسا ببر\n[00:20.00] Hello / سلام"
        val g = PlaybackLyrics.groupsFromText(text)
        assertEquals(2, g.size)
        assertEquals("Take me to church", g[0].original)
        assertEquals("مرا به کلیسا ببر", g[0].translation)
        assertEquals(10_000, g[0].startMs)
        assertEquals(0, PlaybackLyrics.indexAt(g, 12_000))
        assertEquals(1, PlaybackLyrics.indexAt(g, 20_000))
    }

    @Test
    fun plainLyrics_static_noHighlight() {
        val text = "Hello there\nسلام\nSecond line"
        val g = PlaybackLyrics.groupsFromText(text)
        assertEquals(2, g.size)
        assertEquals("Hello there", g[0].original)
        assertEquals("سلام", g[0].translation)
        assertEquals(-1, g[0].startMs)
        assertEquals("Second line", g[1].original)
        assertNull(g[1].translation)
        assertEquals(-1, PlaybackLyrics.indexAt(g, 0))
        assertEquals(-1, PlaybackLyrics.indexAt(g, 50_000))
    }

    @Test
    fun stampToMs_fractions() {
        assertEquals(10_000, PlaybackLyrics.stampToMs("[00:10.00]"))
        assertEquals(10_000, PlaybackLyrics.stampToMs("[00:10]"))
        assertEquals(10_500, PlaybackLyrics.stampToMs("[00:10.50]"))
        assertEquals(10_500, PlaybackLyrics.stampToMs("[00:10.5]"))
        assertEquals(70_000, PlaybackLyrics.stampToMs("[01:10.00]"))
        assertEquals(10_123, PlaybackLyrics.stampToMs("[00:10.123]"))
        assertEquals(10_000, PlaybackLyrics.stampToMs("[00:10.00][00:11.00]"))
    }

    @Test
    fun emptyAndMetaOnly() {
        assertTrue(PlaybackLyrics.groupsFromText("").isEmpty())
        assertTrue(PlaybackLyrics.groupsFromText("[tr:fa]\n[ar:Hozier]\n").isEmpty())
        assertEquals(-1, PlaybackLyrics.indexAt(emptyList(), 1000))
    }

    @Test
    fun englishOnlyLrc_noTranslation() {
        val text = "[00:01.00] Hello\n[00:02.00] World"
        val g = PlaybackLyrics.groupsFromText(text)
        assertEquals(2, g.size)
        assertNull(g[0].translation)
        assertNull(g[1].translation)
        assertEquals(0, PlaybackLyrics.indexAt(g, 1500))
    }

    @Test
    fun untimedContinuationAttachedAfterParseStyle() {
        // parseLrc already joins with newline; extract still groups if we pass original LRC.
        val text = "[00:05.00] Sing along\nبا هم بخوان\n[00:08.00] Again\nدوباره"
        val g = PlaybackLyrics.groupsFromText(text)
        assertEquals(2, g.size)
        assertEquals("با هم بخوان", g[0].translation)
        assertEquals(5_000, g[0].startMs)
        assertEquals(8_000, g[0].endMs)
        assertEquals(0, PlaybackLyrics.indexAt(g, 7_000))
        assertEquals(1, PlaybackLyrics.indexAt(g, 8_000))
    }

    @Test
    fun displayIndex_beforeFirstStamp_isNotHighlighted() {
        val text = "[00:10.00] Hello\n[00:20.00] World"
        val g = PlaybackLyrics.groupsFromText(text)
        assertEquals(-1, PlaybackLyrics.indexAt(g, 0))
        assertEquals(-1, PlaybackLyrics.displayIndex(g, 0))
        assertEquals(-1, PlaybackLyrics.displayIndex(g, 9_999))
        assertEquals(0, PlaybackLyrics.displayIndex(g, 10_000))
        assertEquals(1, PlaybackLyrics.displayIndex(g, 20_000))
        val plain = PlaybackLyrics.groupsFromText("Hello\nWorld")
        assertEquals(-1, PlaybackLyrics.displayIndex(plain, 0))
        assertEquals(-1, PlaybackLyrics.displayIndex(emptyList(), 0))
    }

    @Test
    fun centerIndex_beforeFirstStamp_isFirstLine() {
        val text = "[00:10.00] Hello\n[00:20.00] World"
        val g = PlaybackLyrics.groupsFromText(text)
        assertEquals(0, PlaybackLyrics.centerIndex(g, 0))
        assertEquals(0, PlaybackLyrics.centerIndex(g, 9_999))
        assertEquals(0, PlaybackLyrics.centerIndex(g, 10_000))
        assertEquals(1, PlaybackLyrics.centerIndex(g, 20_000))
        assertEquals(-1, PlaybackLyrics.centerIndex(PlaybackLyrics.groupsFromText("Hello\nWorld"), 0))
        assertEquals(-1, PlaybackLyrics.centerIndex(emptyList(), 0))
    }

    @Test
    fun indexAt_stableAcrossPositionTicksOnSameLine() {
        val g = PlaybackLyrics.groupsFromText("[00:10.00] Hello\n[00:20.00] World")
        val intro = (0L..9_999L step 200).map { PlaybackLyrics.indexAt(g, it) }.toSet()
        assertEquals(setOf(-1), intro)
        assertEquals(setOf(0), (0L..9_999L step 200).map { PlaybackLyrics.centerIndex(g, it) }.toSet())
        val first = (10_000L..19_999L step 200).map { PlaybackLyrics.indexAt(g, it) }.toSet()
        assertEquals(setOf(0), first)
        assertEquals(setOf(0), (10_000L..19_999L step 200).map { PlaybackLyrics.centerIndex(g, it) }.toSet())
        val second = (20_000L..25_000L step 200).map { PlaybackLyrics.indexAt(g, it) }.toSet()
        assertEquals(setOf(1), second)
    }

    @Test
    fun indexAt_positiveOffsetHighlightsEarlier() {
        val g = PlaybackLyrics.groupsFromText("[00:10.00] Hello\n[00:20.00] World")
        assertEquals(-1, PlaybackLyrics.indexAt(g, 9_500))
        assertEquals(0, PlaybackLyrics.indexAt(g, 9_500, offsetMs = 500))
        assertEquals(0, PlaybackLyrics.centerIndex(g, 9_500, offsetMs = 500))
        assertEquals(-1, PlaybackLyrics.indexAt(g, 10_000, offsetMs = -500))
        assertEquals(0, PlaybackLyrics.centerIndex(g, 10_000, offsetMs = -500)) // still centers first line
        assertEquals(9_500L, PlaybackLyrics.seekPosition(10_000, 500))
        assertEquals(10_500L, PlaybackLyrics.seekPosition(10_000, -500))
        assertEquals(0L, PlaybackLyrics.seekPosition(200, 500))
        assertEquals(9_500L, PlaybackLyrics.adjustedPosition(9_000, 500))
        // Unsynced lyrics ignore offset.
        val plain = PlaybackLyrics.groupsFromText("Hello\nWorld")
        assertEquals(-1, PlaybackLyrics.indexAt(plain, 5_000, offsetMs = 500))
        assertEquals(-1, PlaybackLyrics.centerIndex(plain, 5_000, offsetMs = 500))
    }
}
