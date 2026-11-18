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
        // 1.39: radio shows, podcasts, DJ sets ("Radio Alizo 41" for the file "Ebi-Shab-Geryeh.mp3").
        Regex("""(?i)\bpodcast\b"""),
        Regex("""(?i)\bepisode\b"""),
        Regex("""(?i)\bep\.\s*#?\d+"""),
        Regex("""(?i)\blive\s+set\b"""),
        Regex("""(?i)\bdj[\s-]*(set|mix)\b"""),
        Regex("""(?i)\bmixed\s+by\b"""),
        Regex("""(?i)\b(continuous|year|yearmix|party|persian|iranian)\s*mix\b"""),
        Regex("""(?i)\bradio\s+(show|episode|podcast)\b"""),
        Regex("""(?i)\bradio\s+#?\d+"""),
        Regex("""(?i)\bradio\s+\S+\s+#?\d+"""),
        Regex("""(?i)\bsessions?\s*#?\d+"""),
        Regex("""(?<!\p{L})(رادیو|میکس|پادکست|اپیزود|نان\s?استاپ)(?!\p{L})"""),
        Regex("""(?<!\p{L})قسمت\s*[\d۰-۹]+"""),
    )

    /** Patterns checked on the title without its version info: "Persian Mix 2020" but not "Children (Dream Mix)". */
    private val barePatterns = listOf(
        Regex("""(?i)\bmix\b"""),
        Regex("""(?i)^radio\s+(?!(edits?|versions?|ga)\b)\S+"""),
        Regex("""(?i)\bsession\b"""),
    )

    /** "<name> <number>" such as "Radio Alizo 41" or "Tehran Nights 12"; "Song 2" or "Summer 1999" alone are not. */
    private val nameNumber = Regex("""^(\p{L}[\p{L}\p{M}'’.&\s]{1,60}?)\s+#?([\d۰-۹]{1,4})$""")

    fun nameWithNumber(title: String, artist: String? = null): Boolean {
        val m = nameNumber.matchEntire(MatchCheck.stripVersion(title).trim()) ?: return false
        val digits = m.groupValues[2].map { c -> if (c in '۰'..'۹') '0' + (c - '۰') else c }.joinToString("")
        val n = digits.toIntOrNull() ?: return false
        val name = Text.norm(m.groupValues[1])
        val hasArtist = !artist.isNullOrBlank() && Text.norm(artist).let { a -> a.length >= 2 && (name.contains(a) || MatchCheck.artists(artist).any { x -> Text.norm(x).length >= 2 && name.contains(Text.norm(x)) }) }
        val yearLike = n in 1900..2099
        // "Summer of 69", "Back in 99": a song title, not an episode number.
        val lastWord = name.substringAfterLast(' ')
        val phrase = lastWord in setOf("of", "in", "on", "at", "the", "from", "to", "for", "since", "no", "by", "and", "از", "در", "سال")
        return hasArtist || (n >= 10 && !yearLike && !phrase)
    }

    private val albumSuffix = Regex("""(?i)\s*[-–—]\s*(ep|single)\s*$""")

    fun looksLikeMixName(title: String, artist: String? = null): Boolean {
        val t = title.trim()
        if (t.isEmpty()) return false
        if (mixPatterns.any { it.containsMatchIn(t) }) return true
        val bare = MatchCheck.stripVersion(t)
        return barePatterns.any { it.containsMatchIn(bare) } || nameWithNumber(t, artist)
    }

    /** Album names of radio shows / podcasts / DJ mixes (not ordinary albums or "Greatest Hits"). */
    private val showAlbum = listOf(
        Regex("""(?i)\b(podcast|episode|live\s+set|mixtape|megamix|non-?stop)\b"""),
        Regex("""(?i)\bdj[\s-]*(set|mix)\b"""),
        Regex("""(?i)^radio\s+(?!(edits?|versions?|mix(es)?|hits|ga)\b)\S+"""),
        Regex("""(?i)\bradio\s+(show|\S+\s+#?\d+)"""),
        Regex("""(?<!\p{L})(رادیو|میکس|پادکست|اپیزود)(?!\p{L})"""),
    )

    fun albumLooksLikeShow(album: String?): Boolean = !album.isNullOrBlank() && showAlbum.any { it.containsMatchIn(album.trim()) }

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
    fun reviewReason(title: String?, album: String?, fileName: String, existingTitle: String?, artist: String? = null): String? {
        val t = title?.trim().orEmpty()
        if (t.isEmpty()) return null
        // Title equal to the album (minus a trailing " - EP" / " - Single") only counts when that
        // shared name itself looks like a mix/compilation — not for ordinary singles e.g. "Didi" / "Didi - Single".
        val albumLooks = !album.isNullOrBlank() && (looksLikeMixName(album) || looksLikeMixName(album.replace(albumSuffix, "")))
        if (!looksLikeMixName(t, artist) && !(titleMatchesAlbum(t, album) && albumLooks)) return null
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
