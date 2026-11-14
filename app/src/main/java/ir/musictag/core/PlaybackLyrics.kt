package ir.musictag.core

/**
 * Groups lyrics for the in-app player so each English line and its Persian translation
 * share one timestamp and one highlight. Understands all three 1.25 translation layouts
 * (continuation, inline, and 1.24 duplicate stamps) via [LyricsTranslate.extract].
 */
data class LyricLineGroup(
    val startMs: Int,
    val endMs: Int,
    val original: String,
    val translation: String?,
) {
    val timed: Boolean get() = startMs >= 0
}

object PlaybackLyrics {
    private val stamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val metaOrMarker = Regex(
        """^\s*\[(ar|ti|al|au|by|re|ve|length|offset|la|id|#|tr)\s*:[^\]]*]$""",
        RegexOption.IGNORE_CASE,
    )

    /** First LRC timestamp in [stamps], in milliseconds. */
    fun stampToMs(stamps: String): Int {
        val m = stamp.find(stamps) ?: return 0
        val min = m.groupValues[1].toInt()
        val sec = m.groupValues[2].toInt()
        val frac = m.groupValues[3]
        val extra = when {
            frac.isEmpty() -> 0
            frac.length == 1 -> frac.toInt() * 100
            frac.length == 2 -> frac.toInt() * 10
            else -> frac.take(3).toInt()
        }
        return (min * 60 + sec) * 1000 + extra
    }

    /**
     * Timed LRC (any of the three translation layouts) becomes timed groups;
     * plain lyrics become untimed groups shown statically (no highlight).
     */
    fun groupsFromText(text: String): List<LyricLineGroup> {
        if (text.isBlank()) return emptyList()
        val segs = LyricsTranslate.extract(text)
            .filterIsInstance<LyricsTranslate.Seg.Line>()
            .filter { it.original.isNotBlank() && !metaOrMarker.matches(it.original) }
        if (segs.isEmpty()) return emptyList()
        val anyTimed = segs.any { it.stamps != null }
        val raw = segs.map { seg ->
            val start = if (anyTimed && seg.stamps != null) stampToMs(seg.stamps) else -1
            Triple(start, seg.original, seg.translation)
        }
        return raw.mapIndexed { i, (start, orig, tr) ->
            val end = if (start < 0) Int.MAX_VALUE
            else raw.drop(i + 1).firstOrNull { it.first >= 0 }?.first ?: Int.MAX_VALUE
            LyricLineGroup(start, end, orig, tr)
        }
    }

    /**
     * Index of the group that should be highlighted at [positionMs], or -1 if
     * there is no timing or playback is still before the first stamp.
     * Translation lines are never a separate index.
     */
    /**
     * Playback position used to pick the active line. A positive [offsetMs] makes
     * lyrics appear earlier (`position + offset`).
     */
    fun adjustedPosition(positionMs: Long, offsetMs: Int): Long =
        (positionMs + offsetMs).coerceAtLeast(0L)

    /**
     * Seek target for a tapped timed line, inverse of [adjustedPosition], so the
     * same line stays highlighted after the seek.
     */
    fun seekPosition(lineStartMs: Long, offsetMs: Int): Long =
        (lineStartMs - offsetMs).coerceAtLeast(0L)

    fun indexAt(groups: List<LyricLineGroup>, positionMs: Long, offsetMs: Int = 0): Int {
        if (groups.isEmpty() || groups.none { it.timed }) return -1
        val pos = adjustedPosition(positionMs, offsetMs)
        var idx = -1
        for (i in groups.indices) {
            if (groups[i].timed && groups[i].startMs <= pos) idx = i
            else if (groups[i].timed && groups[i].startMs > pos) break
        }
        return idx
    }

    /**
     * Index to highlight in the in-app player. Same as [indexAt]: `-1` before the
     * first timestamp (the first line stays dim like any other upcoming line).
     * Returns -1 when there is no timed lyric.
     */
    fun displayIndex(groups: List<LyricLineGroup>, positionMs: Long, offsetMs: Int = 0): Int =
        indexAt(groups, positionMs, offsetMs)

    /**
     * Index of the line to keep vertically centered. Before the first timestamp
     * this is the first timed line (usually 0), so the intro still has a line in
     * the middle, but [indexAt] remains `-1` and that line is not highlighted.
     * Returns -1 when there is no timed lyric.
     */
    fun centerIndex(groups: List<LyricLineGroup>, positionMs: Long, offsetMs: Int = 0): Int {
        if (groups.isEmpty() || groups.none { it.timed }) return -1
        val at = indexAt(groups, positionMs, offsetMs)
        if (at >= 0) return at
        return groups.indexOfFirst { it.timed }.coerceAtLeast(0)
    }
}
