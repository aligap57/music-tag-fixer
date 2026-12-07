package ir.musictag.core

/** Sleep timer maths: when to stop and how loud to play during the fade-out. */
object SleepTimer {
    val PRESET_MINUTES = listOf(15, 30, 45, 60, 90)
    const val FADE_MS = 30_000L
    const val MIN_CUSTOM = 1
    const val MAX_CUSTOM = 600

    sealed class Mode {
        data class Minutes(val minutes: Int) : Mode()
        object EndOfTrack : Mode()
    }

    /** Wall-clock deadline for a minutes timer started at [nowMs]. */
    fun deadline(nowMs: Long, minutes: Int): Long = nowMs + minutes.coerceIn(MIN_CUSTOM, MAX_CUSTOM) * 60_000L

    /** Remaining time: minutes mode = until the deadline; end of track = until the current song ends. */
    fun remainingMs(mode: Mode, nowMs: Long, deadlineMs: Long, positionMs: Long, durationMs: Long): Long = when (mode) {
        is Mode.Minutes -> (deadlineMs - nowMs).coerceAtLeast(0L)
        Mode.EndOfTrack -> if (durationMs <= 0) Long.MAX_VALUE else (durationMs - positionMs).coerceAtLeast(0L)
    }

    /** 1.0 until the last [fadeMs], then a smooth (squared) ramp down to 0 at the end. */
    fun volumeAt(remainingMs: Long, fadeMs: Long = FADE_MS): Float {
        if (fadeMs <= 0 || remainingMs >= fadeMs) return 1f
        if (remainingMs <= 0) return 0f
        val t = remainingMs.toFloat() / fadeMs
        return (t * t).coerceIn(0f, 1f)
    }

    /** End-of-track mode fades over a shorter window so most of the song is heard at full volume. */
    fun fadeFor(mode: Mode, durationMs: Long): Long = when (mode) {
        is Mode.Minutes -> FADE_MS
        Mode.EndOfTrack -> if (durationMs <= 0) 0 else minOf(8_000L, durationMs / 4)
    }

    fun shouldStop(remainingMs: Long): Boolean = remainingMs <= 0L

    /** "12:05" style countdown. */
    fun label(remainingMs: Long): String {
        if (remainingMs == Long.MAX_VALUE) return "—"
        val s = ((remainingMs + 999) / 1000).toInt()
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(java.util.Locale.ROOT, h, m, sec) else "%d:%02d".format(java.util.Locale.ROOT, m, sec)
    }
}
