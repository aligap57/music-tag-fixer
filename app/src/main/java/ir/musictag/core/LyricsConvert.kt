package ir.musictag.core

/**
 * Bulk "Convert lyrics to LRC / plain" planning (no I/O). The manager uses [planToLrc] / [planToPlain]
 * to skip songs that are already in the wanted form, promote LRC already stored as the lyrics field,
 * or decide that LRCLIB must be queried.
 */
object LyricsConvert {
    enum class Plan {
        /** Already has SYLT or LRC in the lyrics field (flac/m4a, or mp3 with SYLT). */
        AlreadySynced,
        /** mp3: LRC text is in USLT but there is no SYLT — write synced locally, no network. */
        PromoteLocal,
        /** Plain or missing lyrics: look up LRCLIB (or report not found). */
        Fetch,
        /** Already plain (no SYLT, lyrics field is not LRC). Used by convert-to-plain. */
        AlreadyPlain,
        /** No lyrics at all. Convert-to-plain skips these. */
        NoLyrics,
    }

    fun planToLrc(state: Tagger.LyricsState, isMp3: Boolean): Plan = when {
        state.canPromoteLocal(isMp3) -> Plan.PromoteLocal
        state.hasSynced -> Plan.AlreadySynced
        else -> Plan.Fetch
    }

    fun planToPlain(state: Tagger.LyricsState): Plan = when {
        state.hasSynced -> Plan.AlreadySynced // meaning: needs conversion to plain
        !state.fieldText.isNullOrBlank() -> Plan.AlreadyPlain
        else -> Plan.NoLyrics
    }

    /** Title/artist/duration for an LRCLIB lookup, from file tags, MediaStore, then the file name. */
    fun searchInfo(
        fields: Tagger.TextFields,
        songTitle: String?,
        songArtist: String?,
        displayName: String,
        durationMs: Long,
    ): TrackInfo {
        val title = fields.title?.takeIf { it.isNotBlank() }
            ?: songTitle?.takeIf { it.isNotBlank() && it != displayName.substringBeforeLast('.') }
        val artist = fields.artist?.takeIf { it.isNotBlank() && it != "<unknown>" }
            ?: songArtist?.takeIf { it.isNotBlank() && it != "<unknown>" }
        val (fa, ft) = FileNameParser.parse(displayName)
        return TrackInfo(
            title = title ?: ft.takeIf { MatchCheck.meaningful(it) },
            artist = artist ?: fa?.takeIf { MatchCheck.meaningful(it) },
            album = fields.album,
            durationSec = if (durationMs > 0) (durationMs / 1000).toInt() else null,
        )
    }

    fun hasSearchNames(info: TrackInfo) = !info.title.isNullOrBlank() && !info.artist.isNullOrBlank()
}
