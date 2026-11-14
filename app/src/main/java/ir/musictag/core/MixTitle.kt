package ir.musictag.core

/**
 * Detects when a recognizer returned an album / mix / compilation name as the song title
 * (e.g. Shazam "Angel Album Mix, Vol. 1" for the file "Amir-Tataloo-Didi-320.mp3").
 */
object MixTitle {
    const val REASON = "Title looks like an album/mix name"

    private val mixPatterns = listOf(
        Regex("""(?i)\balbum\s+mix\b"""),
        Regex("""(?i)\bmix\s*,\s*vol\.?\b"""),
        Regex("""(?i)\bvol\.?\s*\d+\b"""),
        Regex("""(?i)\bmixtape\b"""),
        Regex("""(?i)\bmegamix\b"""),
        Regex("""(?i)\bnon-?stop\b"""),
        Regex("""(?i)\bcompilation\b"""),
        Regex("""(?i)\bep\b"""),
    )

    private val albumSuffix = Regex("""(?i)\s*[-–—]\s*(ep|single)\s*$""")

    fun looksLikeMixName(title: String): Boolean {
        val t = title.trim()
        return t.isNotEmpty() && mixPatterns.any { it.containsMatchIn(t) }
    }

    /** True when [title] equals [album], or equals [album] with a trailing " - EP" / " - Single" stripped. */
    fun titleMatchesAlbum(title: String, album: String?): Boolean {
        if (album.isNullOrBlank()) return false
        val nt = Text.norm(title)
        if (nt.isEmpty()) return false
        val stripped = album.trim().replace(albumSuffix, "").trim()
        return nt == Text.norm(album) || (stripped.isNotEmpty() && nt == Text.norm(stripped))
    }

    /** File name already uses mix / album / compilation wording, so the identified title is expected. */
    fun fileNameHasMixWords(fileName: String): Boolean {
        val stem = fileName.substringBeforeLast('.')
        return looksLikeMixName(stem) || looksLikeMixName(FileNameParser.clean(fileName))
    }

    fun mentionsIdentifiedTitle(fileName: String, existingTitle: String?, identifiedTitle: String): Boolean {
        val ident = Text.norm(identifiedTitle)
        if (ident.length < 3) return false
        val stem = Text.norm(fileName.substringBeforeLast('.'))
        val cleaned = Text.norm(FileNameParser.clean(fileName))
        if (ident in stem || ident in cleaned) return true
        // Existing tag already equal to the identified mix title still needs review (a previous wrong write).
        val existing = existingTitle?.let { Text.norm(it) }.orEmpty()
        return existing.length >= 3 && existing != ident && ident in existing
    }

    /**
     * Reason to hold this identification for review instead of writing, or null if it may be written.
     * Not flagged when the file name itself already contains the mix wording or the identified title.
     */
    fun reviewReason(title: String?, album: String?, fileName: String, existingTitle: String?): String? {
        val t = title?.trim().orEmpty()
        if (t.isEmpty()) return null
        // Title equal to the album (minus a trailing " - EP" / " - Single") only counts when that
        // shared name itself looks like a mix/compilation — not for ordinary singles e.g. "Didi" / "Didi - Single".
        val albumLooks = !album.isNullOrBlank() && (looksLikeMixName(album) || looksLikeMixName(album.replace(albumSuffix, "")))
        if (!looksLikeMixName(t) && !(titleMatchesAlbum(t, album) && albumLooks)) return null
        if (fileNameHasMixWords(fileName)) return null
        if (mentionsIdentifiedTitle(fileName, existingTitle, t)) return null
        return REASON
    }

    /** A proposal that keeps [base]'s other fields but uses the title parsed from the file name. */
    fun fileNameTitleCandidate(base: TrackInfo, hints: SongHints): TrackInfo? {
        val t = FileNameParser.titleFromFileName(hints.fileName, base.artist ?: hints.artist)
        if (!MatchCheck.meaningful(t)) return null
        if (Text.norm(t) == Text.norm(base.title.orEmpty())) return null
        return base.copy().also { it.title = t }
    }
}
