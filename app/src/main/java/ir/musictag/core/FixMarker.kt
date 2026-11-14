package ir.musictag.core

/**
 * Hidden "already fixed" marker stored in the file itself (survives reinstall):
 * mp3 TXXX:MUSICTAGFIXER, m4a ----:com.apple.iTunes:MUSICTAGFIXER, flac/vorbis MUSICTAGFIXER.
 * Value: "v=1.6;date=2026-11-11;type=tag;source=shazam".
 */
data class FixMarker(val version: String, val date: String, val type: String, val source: String?) {
    val isFullScan get() = type == TYPE_FULLSCAN
    val isLegacy get() = type == TYPE_LEGACY
    fun format(): String = buildString {
        append("v=").append(version).append(";date=").append(date).append(";type=").append(type)
        if (!source.isNullOrBlank()) append(";source=").append(source)
    }

    companion object {
        const val KEY = "MUSICTAGFIXER"
        const val TYPE_TAG = "tag"
        const val TYPE_FULLSCAN = "fullscan"
        /** Confirmed by the user after a Trace scan: fixed by an older version (1.0–1.5) that wrote no marker. */
        const val TYPE_LEGACY = "legacy-detected"

        fun parse(s: String?): FixMarker? {
            if (s.isNullOrBlank()) return null
            val m = s.split(';').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
            val v = m["v"] ?: return null
            return FixMarker(v, m["date"].orEmpty(), m["type"] ?: TYPE_TAG, m["source"])
        }

        fun now(version: String, type: String, source: String?) =
            FixMarker(version, java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()), type, source)
    }
}
