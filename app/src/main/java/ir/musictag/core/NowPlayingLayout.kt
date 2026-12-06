package ir.musictag.core

import kotlin.math.roundToInt

/** Pure helpers for the Now Playing lyrics list (centering and auto-follow). */
object NowPlayingLayout {
    const val ANIM_MS = 350
    const val SCROLL_ANIM_MS = 700
    const val USER_SCROLL_PAUSE_MS = 3_000L
    const val ORIGINAL_SP = 24
    const val TRANSLATION_SP = 17
    const val FONT_MIN_SP = 16
    const val FONT_MAX_SP = 36
    const val FONT_STEP_SP = 2

    /** English (original) size, snapped to [FONT_STEP_SP] between [FONT_MIN_SP] and [FONT_MAX_SP]. */
    fun clampOriginalSp(sp: Int): Int {
        val stepped = FONT_MIN_SP + ((sp - FONT_MIN_SP).toFloat() / FONT_STEP_SP).roundToInt() * FONT_STEP_SP
        return stepped.coerceIn(FONT_MIN_SP, FONT_MAX_SP)
    }

    /** Persian translation size: 17 sp when the original is 24 sp, scaled in proportion. */
    fun translationSp(originalSp: Int): Float =
        clampOriginalSp(originalSp) * (TRANSLATION_SP.toFloat() / ORIGINAL_SP)

    fun canShrinkFont(originalSp: Int): Boolean = clampOriginalSp(originalSp) > FONT_MIN_SP
    fun canGrowFont(originalSp: Int): Boolean = clampOriginalSp(originalSp) < FONT_MAX_SP
    fun shrinkFont(originalSp: Int): Int = clampOriginalSp(originalSp - FONT_STEP_SP)
    fun growFont(originalSp: Int): Int = clampOriginalSp(originalSp + FONT_STEP_SP)

    /** Global lyrics sync offset: positive means lyrics appear earlier than the player clock. */
    const val OFFSET_MIN_MS = -120_000
    const val OFFSET_MAX_MS = 120_000
    const val OFFSET_STEP_MS = 100
    /** One tap of +/−, and each repeat while the button is held. */
    const val OFFSET_TAP_MS = 500

    fun clampOffsetMs(ms: Int): Int {
        val stepped = (ms.toFloat() / OFFSET_STEP_MS).roundToInt() * OFFSET_STEP_MS
        return stepped.coerceIn(OFFSET_MIN_MS, OFFSET_MAX_MS)
    }
    fun canNudgeOffsetDown(ms: Int): Boolean = clampOffsetMs(ms) > OFFSET_MIN_MS
    fun canNudgeOffsetUp(ms: Int): Boolean = clampOffsetMs(ms) < OFFSET_MAX_MS
    fun nudgeOffset(ms: Int, deltaMs: Int): Int = clampOffsetMs(ms + deltaMs)

    /** "+0.5s", "-0.1s", "0s". */
    fun formatOffset(ms: Int): String {
        val v = clampOffsetMs(ms)
        if (v == 0) return "0s"
        val sign = if (v > 0) "+" else ""
        return "%s%.1fs".format(sign, v / 1000.0)
    }
    const val ACTIVE_ALPHA = 1f
    const val STATIC_ALPHA = 0.92f
    const val PASSED_ALPHA = 0.50f
    const val UPCOMING_ALPHA = 0.35f // 30% below the previous 0.50 inactive alpha
    const val INACTIVE_SCALE = 0.8f

    /** Extra space (dp) below the last unsynced line so it sits clearly above the player card. */
    const val UNSYNCED_BOTTOM_PAD_DP = 24
    const val STATIC_READABLE_ALPHA = STATIC_ALPHA

    fun isUnsynced(groups: List<LyricLineGroup>): Boolean =
        groups.isNotEmpty() && groups.none { it.timed }

    /** Stable identity for a lyrics list, so scroll is reset only when the track (or text) changes. */
    fun lyricsContentKey(groups: List<LyricLineGroup>): String {
        if (groups.isEmpty()) return "empty"
        val first = groups.first()
        val last = groups.last()
        return "${groups.size}:${first.startMs}:${first.original}:${last.startMs}:${last.original}"
    }

    /**
     * Most negative translation Y for unsynced lyrics. 0 when the text fits in the viewport.
     * [bottomPadPx] lets the last line sit above the bottom edge (the player card).
     */
    fun unsyncedMinScroll(contentHeightPx: Int, viewportPx: Int, bottomPadPx: Int = 0): Int {
        if (viewportPx <= 0) return 0
        val min = viewportPx - bottomPadPx - contentHeightPx
        return if (min >= 0) 0 else min
    }

    fun clampUnsyncedScroll(ty: Float, contentHeightPx: Int, viewportPx: Int, bottomPadPx: Int = 0): Float =
        ty.coerceIn(unsyncedMinScroll(contentHeightPx, viewportPx, bottomPadPx).toFloat(), 0f)

    /**
     * Keep the same relative position (0 = top, 1 = end) when the content height
     * changes, e.g. after a font-size step.
     */
    fun scaleUnsyncedScroll(
        oldTy: Float,
        oldContentPx: Int,
        newContentPx: Int,
        viewportPx: Int,
        bottomPadPx: Int = 0,
    ): Float {
        val oldMin = unsyncedMinScroll(oldContentPx, viewportPx, bottomPadPx).toFloat()
        val newMin = unsyncedMinScroll(newContentPx, viewportPx, bottomPadPx).toFloat()
        if (oldMin >= 0f || viewportPx <= 0) return 0f
        val progress = (oldTy / oldMin).coerceIn(0f, 1f)
        return (progress * newMin).coerceIn(newMin, 0f)
    }

    /**
     * `scrollOffset` for [androidx.compose.foundation.lazy.LazyListState.animateScrollToItem]
     * that places an item of [itemSizePx] in the vertical center of a [viewportPx]-tall viewport.
     */
    fun centerScrollOffset(viewportPx: Int, itemSizePx: Int): Int =
        -((viewportPx - itemSizePx) / 2)

    /** Pixel delta to scroll so the item currently at [itemOffsetPx] becomes centered. */
    fun centerScrollDelta(viewportPx: Int, itemOffsetPx: Int, itemSizePx: Int): Int =
        itemOffsetPx - (viewportPx - itemSizePx) / 2

    /** Auto-follow is paused until [pausedUntilMs]; after that (or if the deadline is 0) it resumes. */
    fun shouldAutoFollow(pausedUntilMs: Long, nowMs: Long): Boolean =
        pausedUntilMs <= 0L || nowMs >= pausedUntilMs

    /** Top and bottom LazyColumn padding so the first and last items can reach the viewport center. */
    fun verticalContentPaddingPx(viewportPx: Int): Int = (viewportPx / 2).coerceAtLeast(0)

    /**
     * Y origin for a custom lyrics layout so the item that starts after [beforePx]
     * of previous items, with height [itemSizePx], is vertically centered in [viewportPx].
     * The item's top becomes `(viewport - itemSize) / 2`, so its center equals the viewport center.
     */
    fun originToCenterItem(viewportPx: Int, beforePx: Int, itemSizePx: Int): Int =
        (viewportPx - itemSizePx) / 2 - beforePx

    /**
     * Far seeks may snap; a normal line-to-line advance (distance up to one viewport)
     * should glide with [SCROLL_ANIM_MS].
     */
    fun shouldSnapScroll(distancePx: Int, viewportPx: Int): Boolean =
        viewportPx > 0 && kotlin.math.abs(distancePx) > viewportPx

    /**
     * Translation range for synced lyrics: the first and last lines can sit at
     * the vertical centre (half-viewport padding), but neither can leave the
     * viewport, so the text never scrolls fully off screen.
     *
     * The larger value pins the first line to the centre; the smaller value
     * pins the last line to the centre.
     */
    fun syncedScrollRange(viewportPx: Int, firstH: Int, lastH: Int, contentH: Int): IntRange {
        if (viewportPx <= 0 || contentH <= 0) return 0..0
        val max = originToCenterItem(viewportPx, 0, firstH.coerceAtLeast(0))
        val min = originToCenterItem(
            viewportPx,
            (contentH - lastH).coerceAtLeast(0),
            lastH.coerceAtLeast(0),
        )
        return if (min <= max) min..max else max..max
    }

    fun clampSyncedScroll(
        ty: Float,
        viewportPx: Int,
        firstH: Int,
        lastH: Int,
        contentH: Int,
    ): Float {
        val r = syncedScrollRange(viewportPx, firstH, lastH, contentH)
        return ty.coerceIn(r.first.toFloat(), r.last.toFloat())
    }

    /**
     * User-drag offset relative to the followed [originPx], clamped so the
     * first and last lines stay on screen.
     */
    fun clampUserLyricDrag(
        userOffsetPx: Float,
        originPx: Float,
        viewportPx: Int,
        firstH: Int,
        lastH: Int,
        contentH: Int,
    ): Float {
        val total = clampSyncedScroll(originPx + userOffsetPx, viewportPx, firstH, lastH, contentH)
        return total - originPx
    }

}
