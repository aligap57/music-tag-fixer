package ir.musictag.core

/**
 * Why a song was held for review, as a list of flags the song screen can show in the user's language.
 * Stored as text in [ir.musictag.app.ReviewStore]: "v2" followed by one "KIND<TAB>detail" line per flag.
 * Older entries (plain English text) decode to null and are shown as they are.
 */
object ReviewReason {
    enum class Kind {
        /** The result's title / album looks like a radio show, mix, podcast or compilation. detail = that title. */
        MIX,
        /** The result does not fit the file name / existing tags. detail = what the file says ("Artist - Title"). */
        MISMATCH,
        /** Catalog length differs a lot from the file. detail = "fileSec/catalogSec". */
        DURATION,
        /** A long file containing a much shorter track. detail = "fileSec/catalogSec". */
        LONG_FILE,
        /** Extra Shazam samples were taken from other parts of the song. detail = how many. */
        RETRIED,
        /** Other services / text search gave nothing that fits. */
        NO_CONFIRM,
        /** Found by "Check suspicious songs" (existing tags, nothing was written). */
        AUDIT,
    }

    data class Flag(val kind: Kind, val detail: String = "")

    private const val PREFIX = "v2"

    fun encode(flags: List<Flag>): String =
        (listOf(PREFIX) + flags.distinct().map { it.kind.name + "\t" + it.detail.replace('\n', ' ').replace('\t', ' ') }).joinToString("\n")

    fun decode(reason: String?): List<Flag>? {
        if (reason == null || !reason.startsWith(PREFIX + "\n") && reason != PREFIX) return null
        return reason.lines().drop(1).mapNotNull { line ->
            val k = line.substringBefore('\t'); val d = line.substringAfter('\t', "")
            Kind.entries.firstOrNull { it.name == k }?.let { Flag(it, d) }
        }
    }

    /** Short English text, for logs. */
    fun describe(reason: String): String = decode(reason)?.joinToString("; ") { "${it.kind.name.lowercase()} ${it.detail}".trim() } ?: reason
}
