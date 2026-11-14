package ir.musictag.core

/**
 * Picks album + year among the candidates of Shazam, iTunes and Deezer: the artist's original studio album / single
 * over compilations ("Best of", "Greatest Hits", "Now That's What I Call…", Various Artists, Ibiza / DJ mixes …),
 * and the earliest release year for the same recording. Never trades an original for a compilation.
 */
object AlbumChooser {
    private val compilationWords = listOf(
        "best of", "greatest", "hits", "collection", "anthology", "essential", "essentials", "ultimate",
        "now that's what i call", "now thats what i call", "now that s what i call", "various artists", "compilation",
        "ibiza", "dj mix", "mixed by", "continuous mix", "mix compiled", "in the mix", "the mix", "mixtape", "megamix",
        "top 40", "top 100", "top hits", "charts", "classics", "gold", "platinum", "number ones", "#1s", "party", "summer 20", "winter 20", "workout", "fitness", "karaoke", "lounge", "chillout",
        "café del mar", "cafe del mar", "ministry of sound", "hed kandi", "clubbers guide", "trance nation", "anjunabeats vol",
        "volume ", "vol.", "vol ", "years of", "decade", "retrospective", "selected works", "complete works", "box set",
        "soundtrack", "ost", "music from", "tribute", "live at", "unplugged",
        "بهترین", "گلچین", "منتخب", "مجموعه",
    )
    private val variousArtists = setOf("various artists", "various", "va", "verschiedene interpreten", "artistes divers", "multi-interprètes")

    /** True if this album is (probably) a compilation / mix / soundtrack rather than the artist's own release. */
    fun isCompilation(c: AlbumCandidate, trackArtist: String?, trackTitle: String? = null): Boolean {
        // The single named after the track ("Gold - Single") is the original release.
        val bare = c.album.replace(Regex("(?i)\\s*[-–]\\s*(single|ep)\\s*$"), "")
        if (trackTitle != null && Text.norm(MatchCheck.stripVersion(bare)) == Text.norm(MatchCheck.stripVersion(trackTitle))) return false
        if (c.recordType.equals("compile", true) || c.recordType.equals("compilation", true)) return true
        val aa = c.albumArtist?.let { Text.norm(it) }
        if (aa != null && aa in variousArtists) return true
        if (aa != null && trackArtist != null && aa.isNotEmpty() && !MatchCheck.artistMatches(trackArtist, c.albumArtist)) return true
        val name = " " + bare.lowercase().replace('’', '\'') + " "
        return compilationWords.any { w -> name.contains(if (w.endsWith(" ")) " $w" else w) && !isOwnTitle(bare, w) }
    }

    /** "Hits" inside a word ("Hitsville") is not a hit: require word-ish boundaries for short words. */
    private fun isOwnTitle(album: String, w: String): Boolean {
        val word = w.trim()
        if (word.length > 4 || word.any { !it.isLetter() }) return false
        return !Regex("(?i)(^|[^\\p{L}])" + Regex.escape(word) + "($|[^\\p{L}])").containsMatchIn(album)
    }

    private fun yearOf(c: AlbumCandidate) = c.year?.toIntOrNull() ?: 9999

    /** The preferred candidate, or null if there is none. */
    fun choose(candidates: List<AlbumCandidate>, trackArtist: String?, trackTitle: String? = null): AlbumCandidate? {
        val usable = candidates.filter { it.album.isNotBlank() }
        if (usable.isEmpty()) return null
        val originals = usable.filter { !isCompilation(it, trackArtist, trackTitle) }
        val pool = originals.ifEmpty { usable }
        // Earliest year first; for equal years keep the order given (Shazam, then iTunes, then Deezer).
        return pool.withIndex().minWith(compareBy({ yearOf(it.value) }, { it.index })).value
    }

    /**
     * Sets [TrackInfo.album] / [TrackInfo.year] from the chosen candidate. Year: the chosen album's year, else the
     * earliest year among the originals (the same recording released earlier). Returns the chosen candidate.
     */
    fun apply(info: TrackInfo): AlbumCandidate? {
        val chosen = choose(info.albumCandidates, info.artist, info.title) ?: return null
        info.album = chosen.album
        val origYears = info.albumCandidates.filter { !isCompilation(it, info.artist, info.title) }.mapNotNull { it.year?.toIntOrNull() }
        val year = listOfNotNull(chosen.year?.toIntOrNull(), origYears.minOrNull()).minOrNull()
        if (year != null) info.year = year.toString() else if (chosen.year != null) info.year = chosen.year
        return chosen
    }
}
