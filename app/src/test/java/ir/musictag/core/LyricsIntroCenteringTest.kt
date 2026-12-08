package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.52: before the first LRC timestamp the first line must be centred (shown as upcoming), not pushed above the viewport. */
class LyricsIntroCenteringTest {
    private val lrc = """
        [00:10.00] As I was going over
        وقتی که داشتم می‌رفتم
        [00:20.00] The Cork and Kerry mountains
        از کوه‌های کورک و کری
        [00:30.00] I saw Captain Farrell
    """.trimIndent()

    @Test fun introCentresFirstLineAndHighlightsNothing() {
        val g = PlaybackLyrics.groupsFromText(lrc)
        assertTrue(g[0].timed)
        for (pos in listOf(0L, 1_000L, 5_000L, 9_999L)) {
            assertEquals(-1, PlaybackLyrics.indexAt(g, pos))          // nothing highlighted
            assertEquals(0, PlaybackLyrics.centerIndex(g, pos))       // but line 0 is the centring target
        }
        assertEquals(0, PlaybackLyrics.indexAt(g, 10_000L))
        assertEquals(0, PlaybackLyrics.centerIndex(g, 10_000L))
    }

    @Test fun seekBackToZeroAndOffsetResetKeepFirstLineCentred() {
        val g = PlaybackLyrics.groupsFromText(lrc)
        // playing mid-song then seeking back to 0
        assertEquals(2, PlaybackLyrics.centerIndex(g, 31_000L))
        assertEquals(0, PlaybackLyrics.centerIndex(g, 0L))
        // offset +2 s at position 9 s -> line 0 active; offset reset to 0 -> intro again, still centred on line 0
        assertEquals(0, PlaybackLyrics.centerIndex(g, 9_000L, offsetMs = 2_000))
        assertEquals(0, PlaybackLyrics.centerIndex(g, 9_000L, offsetMs = 0))
        assertEquals(-1, PlaybackLyrics.indexAt(g, 9_000L, offsetMs = 0))
    }

    @Test fun centredFirstLineWithTranslationIsFullyInsideViewport() {
        val viewport = 1200
        val firstLineWithTranslation = 260 // original + translation + padding
        val origin = NowPlayingLayout.originToCenterItem(viewport, 0, firstLineWithTranslation)
        val top = origin
        val bottom = origin + firstLineWithTranslation
        assertTrue("top $top", top >= 0)
        assertTrue("bottom $bottom", bottom <= viewport)
        assertEquals(viewport / 2, (top + bottom) / 2)
        // a zero origin (no positioning) would put the first line at the top; centring never does that for line 0
        assertTrue(origin > 0)
    }

    @Test fun untimedLeadingLinesCentreTheFirstTimedLine() {
        val g = PlaybackLyrics.groupsFromText("Intro text\n[00:10.00] First sung line\n[00:20.00] Second")
        val c = PlaybackLyrics.centerIndex(g, 0L)
        assertTrue(c >= 0)
        assertTrue(g[c].timed)
    }
}
