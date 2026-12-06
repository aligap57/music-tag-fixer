package ir.musictag.core

import org.junit.Assert.*
import org.junit.Test

class NowPlayingLayoutTest {

    @Test
    fun centerScrollOffset_centersItemInViewport() {
        // 1000px viewport, 200px item → item top should sit at 400; scrollOffset is -400.
        assertEquals(-400, NowPlayingLayout.centerScrollOffset(1000, 200))
        assertEquals(-500, NowPlayingLayout.centerScrollOffset(1000, 0))
        // Item taller than the viewport: offset is positive (start above the top).
        assertEquals(100, NowPlayingLayout.centerScrollOffset(800, 1000))
    }

    @Test
    fun centerScrollDelta_zeroWhenAlreadyCentered() {
        val viewport = 1000
        val size = 200
        val centeredTop = (viewport - size) / 2
        assertEquals(0, NowPlayingLayout.centerScrollDelta(viewport, centeredTop, size))
        assertEquals(100, NowPlayingLayout.centerScrollDelta(viewport, centeredTop + 100, size))
        assertEquals(-50, NowPlayingLayout.centerScrollDelta(viewport, centeredTop - 50, size))
    }

    @Test
    fun shouldAutoFollow_pausesUntilDeadline() {
        assertTrue(NowPlayingLayout.shouldAutoFollow(0, 1_000))
        assertFalse(NowPlayingLayout.shouldAutoFollow(5_000, 4_999))
        assertTrue(NowPlayingLayout.shouldAutoFollow(5_000, 5_000))
        assertTrue(NowPlayingLayout.shouldAutoFollow(5_000, 8_000))
        assertEquals(3_000L, NowPlayingLayout.USER_SCROLL_PAUSE_MS)
        assertEquals(350, NowPlayingLayout.ANIM_MS)
    }

    @Test
    fun verticalContentPadding_letsFirstItemCenter() {
        val viewport = 1000
        val pad = NowPlayingLayout.verticalContentPaddingPx(viewport)
        assertEquals(500, pad)
        // At scroll 0, the first item's top is at [pad]. The delta to center a 200px item
        // is pad - (viewport - size)/2 = 100, not a huge jump and never off-screen.
        val size = 200
        val delta = NowPlayingLayout.centerScrollDelta(viewport, itemOffsetPx = pad, itemSizePx = size)
        assertEquals(size / 2, delta)
        assertEquals(0, NowPlayingLayout.centerScrollDelta(viewport, pad - size / 2, size))
        // If padding were computed from a taller full-screen height (1800) while the
        // lyrics viewport is 1000, the first item would start at 900 — near the bottom.
        val wrongPad = NowPlayingLayout.verticalContentPaddingPx(1800)
        assertEquals(900, wrongPad)
        assertEquals(500, NowPlayingLayout.centerScrollDelta(viewport, wrongPad, size))
    }
    @Test
    fun originToCenterItem_putsItemCenterOnViewportCenter() {
        val viewport = 1000
        val before = 2400  // mid-song: lots of lines above
        val size = 200
        val origin = NowPlayingLayout.originToCenterItem(viewport, before, size)
        val itemTop = origin + before
        val itemCenter = itemTop + size / 2
        assertEquals((viewport / 2), itemCenter)
        // A mid-song line must not be pinned to the bottom of the viewport.
        assertTrue(itemTop < viewport / 2)
        assertTrue(itemTop + size > viewport / 2)
    }
    @Test
    fun shouldSnapScroll_onlyWhenJumpExceedsViewport() {
        val viewport = 1000
        assertFalse(NowPlayingLayout.shouldSnapScroll(0, viewport))
        assertFalse(NowPlayingLayout.shouldSnapScroll(200, viewport)) // one line
        assertFalse(NowPlayingLayout.shouldSnapScroll(1000, viewport))
        assertTrue(NowPlayingLayout.shouldSnapScroll(1001, viewport))
        assertTrue(NowPlayingLayout.shouldSnapScroll(-1500, viewport))
        assertFalse(NowPlayingLayout.shouldSnapScroll(500, 0))
        assertEquals(700, NowPlayingLayout.SCROLL_ANIM_MS)
        assertEquals(24, NowPlayingLayout.ORIGINAL_SP)
        assertEquals(17, NowPlayingLayout.TRANSLATION_SP)
        assertEquals(0.35f, NowPlayingLayout.UPCOMING_ALPHA, 0.0001f)
        assertEquals(16, NowPlayingLayout.FONT_MIN_SP)
        assertEquals(36, NowPlayingLayout.FONT_MAX_SP)
        assertEquals(2, NowPlayingLayout.FONT_STEP_SP)
        assertEquals(24, NowPlayingLayout.clampOriginalSp(24))
        assertEquals(16, NowPlayingLayout.clampOriginalSp(15))
        assertEquals(36, NowPlayingLayout.clampOriginalSp(40))
        assertEquals(18, NowPlayingLayout.growFont(16))
        assertEquals(16, NowPlayingLayout.shrinkFont(16))
        assertEquals(36, NowPlayingLayout.growFont(36))
        assertEquals(34, NowPlayingLayout.shrinkFont(36))
        assertEquals(17f, NowPlayingLayout.translationSp(24), 0.0001f)
        assertEquals(16f * 17f / 24f, NowPlayingLayout.translationSp(16), 0.0001f)
        assertEquals(36f * 17f / 24f, NowPlayingLayout.translationSp(36), 0.0001f)
    }

    @Test
    fun unsyncedScroll_isTopAlignedAndClamped() {
        val viewport = 1000
        val pad = 24
        // Short text fits: no scroll, origin stays 0 (top), not the centered-first-line origin.
        assertEquals(0, NowPlayingLayout.unsyncedMinScroll(500, viewport, pad))
        assertEquals(400, NowPlayingLayout.originToCenterItem(viewport, 0, 200)) // old centered first line
        assertEquals(0f, NowPlayingLayout.clampUnsyncedScroll(0f, 500, viewport, pad))
        assertEquals(0f, NowPlayingLayout.clampUnsyncedScroll(80f, 500, viewport, pad))
        // Long text: can scroll until the last line plus padding is in the viewport.
        assertEquals(viewport - pad - 2000, NowPlayingLayout.unsyncedMinScroll(2000, viewport, pad)) // -1024
        assertEquals(-1024f, NowPlayingLayout.clampUnsyncedScroll(-5000f, 2000, viewport, pad))
        assertEquals(-400f, NowPlayingLayout.clampUnsyncedScroll(-400f, 2000, viewport, pad))
        assertEquals(0f, NowPlayingLayout.clampUnsyncedScroll(50f, 2000, viewport, pad))
        // Font-size change keeps the same relative position (halfway).
        val halfway = NowPlayingLayout.scaleUnsyncedScroll(-512f, 2000, 3000, viewport, pad)
        val newMin = NowPlayingLayout.unsyncedMinScroll(3000, viewport, pad).toFloat()
        assertEquals(0.5f, halfway / newMin, 0.001f)
        // Content key is stable for a copied list and changes with the text.
        val a = listOf(
            LyricLineGroup(-1, Int.MAX_VALUE, "Hello", null),
            LyricLineGroup(-1, Int.MAX_VALUE, "World", "سلام"),
        )
        val b = a.map { it.copy() }
        assertEquals(NowPlayingLayout.lyricsContentKey(a), NowPlayingLayout.lyricsContentKey(b))
        assertNotEquals(
            NowPlayingLayout.lyricsContentKey(a),
            NowPlayingLayout.lyricsContentKey(a + LyricLineGroup(-1, Int.MAX_VALUE, "More", null)),
        )
        assertTrue(NowPlayingLayout.isUnsynced(a))
        assertFalse(NowPlayingLayout.isUnsynced(listOf(LyricLineGroup(0, 1000, "Hello", null))))
        assertFalse(NowPlayingLayout.isUnsynced(emptyList()))
        assertEquals(24, NowPlayingLayout.UNSYNCED_BOTTOM_PAD_DP)
    }

    @Test
    fun lyricsOffset_clampsAndFormats() {
        assertEquals(0, NowPlayingLayout.clampOffsetMs(0))
        assertEquals(500, NowPlayingLayout.clampOffsetMs(480))
        assertEquals(-200, NowPlayingLayout.clampOffsetMs(-249))
        assertEquals(-100, NowPlayingLayout.clampOffsetMs(-150))
        assertEquals(-120_000, NowPlayingLayout.clampOffsetMs(-200_000))
        assertEquals(120_000, NowPlayingLayout.clampOffsetMs(200_000))
        assertEquals(500, NowPlayingLayout.nudgeOffset(0, NowPlayingLayout.OFFSET_TAP_MS))
        assertEquals(-500, NowPlayingLayout.nudgeOffset(0, -NowPlayingLayout.OFFSET_TAP_MS))
        assertEquals(-120_000, NowPlayingLayout.nudgeOffset(-120_000, -NowPlayingLayout.OFFSET_TAP_MS))
        assertEquals(120_000, NowPlayingLayout.nudgeOffset(120_000, NowPlayingLayout.OFFSET_TAP_MS))
        assertFalse(NowPlayingLayout.canNudgeOffsetDown(-120_000))
        assertFalse(NowPlayingLayout.canNudgeOffsetUp(120_000))
        assertEquals("0s", NowPlayingLayout.formatOffset(0))
        assertEquals("+0.5s", NowPlayingLayout.formatOffset(500))
        assertEquals("-0.5s", NowPlayingLayout.formatOffset(-500))
        assertEquals("+120.0s", NowPlayingLayout.formatOffset(120_000))
        assertEquals("-0.1s", NowPlayingLayout.formatOffset(-100))
    }

    @Test
    fun syncedScroll_reachesFirstAndLastLineWithoutLeavingTheScreen() {
        val viewport = 1000
        val firstH = 100
        val lastH = 120
        val contentH = 5000
        val range = NowPlayingLayout.syncedScrollRange(viewport, firstH, lastH, contentH)
        val max = range.last
        val min = range.first
        // First line is centred at the top of the range; last line at the bottom.
        assertEquals(viewport / 2, max + firstH / 2)
        assertEquals(viewport / 2, min + (contentH - lastH) + lastH / 2)
        // Extremes never go past those pins, so the text cannot leave the screen.
        assertEquals(max.toFloat(), NowPlayingLayout.clampSyncedScroll(10_000f, viewport, firstH, lastH, contentH))
        assertEquals(min.toFloat(), NowPlayingLayout.clampSyncedScroll(-100_000f, viewport, firstH, lastH, contentH))
        // From a mid-song followed line, a long drag reaches both ends.
        val origin = NowPlayingLayout.originToCenterItem(viewport, 2000, 100).toFloat()
        val up = NowPlayingLayout.clampUserLyricDrag(100_000f, origin, viewport, firstH, lastH, contentH)
        val down = NowPlayingLayout.clampUserLyricDrag(-100_000f, origin, viewport, firstH, lastH, contentH)
        assertEquals(max - origin, up, 0.1f)
        assertEquals(min - origin, down, 0.1f)
        assertTrue(up > 0f)
        assertTrue(down < 0f)
        // A single short line stays centred and cannot be dragged off.
        val one = NowPlayingLayout.syncedScrollRange(viewport, 200, 200, 200)
        assertEquals(400, one.first)
        assertEquals(400, one.last)
        assertEquals(0f, NowPlayingLayout.clampUserLyricDrag(800f, 400f, viewport, 200, 200, 200))
        // Empty / unknown size: stay at 0.
        assertEquals(0..0, NowPlayingLayout.syncedScrollRange(0, 100, 100, 100))
        assertEquals(0..0, NowPlayingLayout.syncedScrollRange(viewport, 100, 100, 0))
    }
}


class BoxBlurTest {

    @Test
    fun blurSpreadsBrightPixelToNeighbors() {
        val w = 9
        val h = 9
        val pix = IntArray(w * h) { 0xFF000000.toInt() }
        val mid = 4 * w + 4
        pix[mid] = 0xFFFFFFFF.toInt() // white at the center
        BoxBlur.blur(pix, w, h, radius = 1, passes = 1)
        fun lum(p: Int) = ((p ushr 16) and 0xFF) + ((p ushr 8) and 0xFF) + (p and 0xFF)
        val center = lum(pix[mid])
        val neighbor = lum(pix[mid + 1])
        val corner = lum(pix[0])
        assertTrue("center should stay among the brightest, was $center", center >= neighbor && center > 40)
        assertTrue("neighbor should receive some light, was $neighbor", neighbor > 10)
        assertTrue("far corner stays darker than the center ($corner vs $center)", corner < center)
        // Luminance is redistributed, not destroyed (allow a little rounding).
        val total = pix.sumOf { lum(it).toLong() }
        assertTrue("energy should be roughly conserved, total=$total", total in 700L..850L)
    }

    @Test
    fun blurNoOpOnBadInput() {
        val pix = intArrayOf(0xFFFFFFFF.toInt())
        BoxBlur.blur(pix, 1, 1, radius = 0)
        assertEquals(0xFFFFFFFF.toInt(), pix[0])
        BoxBlur.blur(pix, 0, 1, radius = 2)
        assertEquals(0xFFFFFFFF.toInt(), pix[0])
    }
}
