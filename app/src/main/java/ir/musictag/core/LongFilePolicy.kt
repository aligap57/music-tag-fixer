package ir.musictag.core

/**
 * How a long file is handled when it is not being full-scanned:
 *  - 12:00–15:00 (inclusive): existing "long file" sampling (at most 2 Shazam requests, then
 *    "probably podcast/mix", no fallbacks),
 *  - longer than 15:00: skipped entirely and marked "Check it" (no Shazam, no fallbacks, no writes),
 *    unless the user explicitly chose "Fix anyway" or a full scan.
 */
object LongFilePolicy {
    const val LONG_SAMPLE_MIN_MS = 12 * 60 * 1000L
    /** Exclusive: a file of exactly 15:00 still uses long-file sampling. */
    const val CHECK_IT_AFTER_MS = 15 * 60 * 1000L

    fun needsCheckIt(durationMs: Long, fullScan: Boolean = false, anyway: Boolean = false): Boolean =
        !fullScan && !anyway && durationMs > CHECK_IT_AFTER_MS

    fun useLongFileSampling(durationMs: Long, fullScan: Boolean = false, anyway: Boolean = false): Boolean =
        !fullScan && !anyway && durationMs >= LONG_SAMPLE_MIN_MS && durationMs <= CHECK_IT_AFTER_MS
}
