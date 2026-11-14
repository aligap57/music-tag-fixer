package ir.musictag.core

data class TrackInfo(
    var title: String? = null,
    var artist: String? = null,
    var album: String? = null,
    var year: String? = null,
    var genre: String? = null,
    var coverUrl: String? = null,
    var coverData: ByteArray? = null,
    var coverMime: String? = null,
    var source: String? = null,
    var itunesArtwork: String? = null,
    var durationSec: Int? = null,
    var plainLyrics: String? = null,
    var syncedLyrics: String? = null,
    var lyricsSource: String? = null,
    var deezerCover: String? = null,
    var deezerAlbumId: Long? = null,
    /** Where in the song the sample matched (Shazam matches[0].offset, seconds). */
    var matchOffsetSec: Double? = null,
    var shazamKey: String? = null,
    /** The catalog's (iTunes / Deezer) length of the matched recording, for the sanity check. */
    var catalogDurationSec: Int? = null,
    /** Where the matching Shazam sample started in the file (s), so a confirmation sample is taken elsewhere. */
    var sampleStartSec: Double? = null,
    /** Album / year candidates from Shazam, iTunes and Deezer; [AlbumChooser] picks the original release. */
    var albumCandidates: MutableList<AlbumCandidate> = mutableListOf(),
    /** Other spellings of (artist, title) seen in the catalogs, e.g. Latin "Ebi"/"Asal" for "ابی"/"عسل" (lyrics search). */
    var altNames: MutableList<Pair<String, String>> = mutableListOf(),
) {
    fun identified(): Boolean = !title.isNullOrBlank() && !artist.isNullOrBlank()

    /** For persisting a proposed result (Needs review); cover bytes are stored separately. */
    fun toJson(): org.json.JSONObject = org.json.JSONObject().apply {
        fun p(k: String, v: Any?) { if (v != null) put(k, v) }
        p("title", title); p("artist", artist); p("album", album); p("year", year); p("genre", genre)
        p("coverUrl", coverUrl); p("coverMime", coverMime); p("source", source); p("itunesArtwork", itunesArtwork)
        p("durationSec", durationSec); p("plainLyrics", plainLyrics); p("syncedLyrics", syncedLyrics); p("lyricsSource", lyricsSource)
        p("deezerCover", deezerCover); p("catalogDurationSec", catalogDurationSec)
    }

    companion object {
        fun fromJson(o: org.json.JSONObject): TrackInfo {
            fun s(k: String) = if (o.has(k) && !o.isNull(k)) o.optString(k) else null
            fun i(k: String) = if (o.has(k) && !o.isNull(k)) o.optInt(k) else null
            return TrackInfo(title = s("title"), artist = s("artist"), album = s("album"), year = s("year"), genre = s("genre"),
                coverUrl = s("coverUrl"), coverMime = s("coverMime"), source = s("source"), itunesArtwork = s("itunesArtwork"),
                durationSec = i("durationSec"), plainLyrics = s("plainLyrics"), syncedLyrics = s("syncedLyrics"),
                lyricsSource = s("lyricsSource"), deezerCover = s("deezerCover"), catalogDurationSec = i("catalogDurationSec"))
        }
    }
}

/** One album/year a catalog associates with the recording. */
data class AlbumCandidate(
    val album: String,
    val year: String?,
    /** "shazam", "itunes", "deezer". */
    val source: String,
    /** Album artist as the catalog gives it (compilations: "Various Artists"). */
    val albumArtist: String? = null,
    /** Catalog type if known: Deezer record_type "album" / "single" / "ep" / "compile". */
    val recordType: String? = null,
    /** Cover that belongs to this album (iTunes artwork / Deezer cover_xl), if any. */
    val coverUrl: String? = null,
)

object Text {
    private val yearRe = Regex("\\b(19|20)\\d{2}\\b")
    private val punct = Regex("[^\\p{L}\\p{N}\\s]+")
    private val spaces = Regex("\\s+")

    fun extractYear(value: String?): String? = value?.let { yearRe.find(it)?.value }

    private val diacritics = Regex("[\\u064B-\\u065F\\u0670\\u0640]")

    fun norm(s: String): String {
        val t = diacritics.replace(s.lowercase(), "")
            .replace('\u064A', '\u06CC').replace('\u0649', '\u06CC').replace('\u0643', '\u06A9')
            .replace('\u0629', '\u0647').replace('\u0623', '\u0627').replace('\u0625', '\u0627').replace('\u0622', '\u0627')
            .replace("\u200C", "")
        return spaces.replace(punct.replace(t, " "), " ").trim()
    }

    fun tokenOverlap(a: String, b: String): Double {
        val ta = norm(a).split(" ").filter { it.isNotEmpty() }.toSet()
        val tb = norm(b).split(" ").filter { it.isNotEmpty() }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        return (ta intersect tb).size.toDouble() / (ta union tb).size
    }
}
