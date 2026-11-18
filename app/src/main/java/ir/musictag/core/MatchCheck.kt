package ir.musictag.core

import kotlin.math.abs

/**
 * Sanity check of a recognition result before it is written: does it fit what the file already says (existing
 * tags, if meaningful, and the file name)? Example it catches: "Angelov_-_Retrida_(Original_Mix).mp3" recognized
 * as "Tinlicker & Robert Miles - Children" (a track sharing the melody).
 */
object MatchCheck {
    /** What the file says it is. */
    data class Expectation(val artist: String?, val title: String, val from: String)

    data class Verdict(val ok: Boolean, val reason: String, val expectations: List<Expectation> = emptyList()) {
        companion object { val PASS = Verdict(true, "ok") }
    }

    // ---------- normalisation ----------

    private val versionInfo = Regex(
        "(?i)\\s*([(\\[][^)\\]]*[)\\]]|\\s[-–]\\s.*(mix|edit|version|remaster(ed)?|remix|live|acoustic|instrumental|radio|extended|original|mono|stereo).*$" +
        "|\\b(feat\\.?|ft\\.?|featuring)\\s.*$)")

    /** "Children (Dream Version)" -> "Children"; "X - Original Mix" -> "X"; "Song feat. Y" -> "Song". */
    fun stripVersion(title: String): String = versionInfo.replace(title, "").trim().ifEmpty { title.trim() }

    private val artistSplit = Regex("(?i)\\s*(,|&|\\+|/|;|،|\\bx\\b|\\bvs\\.?|\\bfeat\\.?|\\bft\\.?|\\bfeaturing\\b|\\band\\b|\\bwith\\b|\\sو\\s)\\s*")
    fun artists(s: String): List<String> = artistSplit.split(s).map { it.trim() }.filter { it.isNotEmpty() }

    private val persian = mapOf(
        'ا' to "a", 'آ' to "a", 'أ' to "a", 'إ' to "e", 'ب' to "b", 'پ' to "p", 'ت' to "t", 'ث' to "s", 'ج' to "j", 'چ' to "ch",
        'ح' to "h", 'خ' to "kh", 'د' to "d", 'ذ' to "z", 'ر' to "r", 'ز' to "z", 'ژ' to "zh", 'س' to "s", 'ش' to "sh",
        'ص' to "s", 'ض' to "z", 'ط' to "t", 'ظ' to "z", 'ع' to "", 'غ' to "gh", 'ف' to "f", 'ق' to "gh", 'ک' to "k", 'ك' to "k",
        'گ' to "g", 'ل' to "l", 'م' to "m", 'ن' to "n", 'و' to "v", 'ه' to "h", 'ة' to "h", 'ی' to "y", 'ي' to "y", 'ى' to "y",
        'ئ' to "y", 'ؤ' to "v", 'ء' to "",
    )

    /** Persian / Arabic letters -> rough Latin, so "هایده" and "Hayedeh" can be compared. */
    fun latinize(s: String): String = buildString { for (c in s) append(persian[c] ?: c.toString()) }

    /**
     * Consonant skeleton, tolerant to transliteration: vowels (and y/w/v, which stand for vowels in Persian
     * romanisation), a final "h", doubled letters and spaces are dropped; q/c/ck -> k, ph -> f, ou -> u.
     */
    fun skeleton(s: String): String {
        var t = latinize(Text.norm(s)).lowercase()
        t = t.replace("ph", "f").replace("ck", "k").replace('q', 'k').replace('c', 'k').replace("kh", "x").replace("gh", "g")
        val words = t.split(' ').filter { it.isNotEmpty() }.map { w ->
            val core = w.trimEnd('h').ifEmpty { w }
            core.filter { it !in "aeiouyvwäöüéèêáàíóú" && (it.isLetterOrDigit()) }
        }
        return words.joinToString("").fold(StringBuilder()) { b, c -> if (b.isEmpty() || b.last() != c) b.append(c); b }.toString()
    }

    private fun levRatio(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return 1.0 - d[b.length].toDouble() / maxOf(a.length, b.length)
    }

    /** 0..1: words (Jaccard / containment) or transliteration-tolerant skeletons. */
    fun similarity(a: String, b: String): Double {
        val na = Text.norm(a); val nb = Text.norm(b)
        if (na.isEmpty() || nb.isEmpty()) return 0.0
        if (na == nb) return 1.0
        val ta = na.split(' ').toSet(); val tb = nb.split(' ').toSet()
        val jacc = (ta intersect tb).size.toDouble() / (ta union tb).size
        val small = if (ta.size <= tb.size) ta else tb; val big = if (small === ta) tb else ta
        val contain = if (small.isNotEmpty() && big.containsAll(small) && small.joinToString("").length >= 3) 0.85 else 0.0
        val sa = skeleton(a); val sb = skeleton(b)
        val skel = if (minOf(sa.length, sb.length) < 2) (if (sa == sb && sa.isNotEmpty()) 0.8 else 0.0) else levRatio(sa, sb)
        return maxOf(jacc, contain, skel)
    }

    fun artistMatches(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        if (similarity(a, b) >= 0.8) return true
        val la = artists(a); val lb = artists(b)
        return la.any { x -> lb.any { y -> similarity(x, y) >= 0.8 } }
    }

    fun titleMatches(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        return similarity(stripVersion(a), stripVersion(b)) >= 0.7 || similarity(a, b) >= 0.8
    }

    // ---------- expectations ----------

    private val generic = Regex("(?i)^(track|audio|song|untitled|unknown|new|voice|rec|recording|record|music|sound|file|aud|mp3|آهنگ|ترک|صدا)?[\\s_.-]*\\d*$")

    fun meaningful(s: String?): Boolean {
        val t = s?.trim() ?: return false
        if (t.isEmpty() || t == "<unknown>" || t.equals("unknown", true) || t.equals("unknown artist", true)) return false
        if (generic.matches(t) || generic.matches(Text.norm(t))) return false
        return t.count { it.isLetter() } >= 2
    }

    /** Loose file-name guesses (see [FileNameParser.looseSplits]); the whole-name-as-title one has from == [LOOSE_TITLE]. */
    const val LOOSE = "filename~"
    const val LOOSE_TITLE = "filename~title"

    private fun isName(e: Expectation) = e.from.startsWith("filename")

    /**
     * From the file name ("Artist - Title", or loose word splits for "Ebi-Shab-Geryeh") and existing tags
     * (title + artist, unless they look automatic).
     */
    fun expectations(h: SongHints): List<Expectation> {
        val out = ArrayList<Expectation>()
        val stem = h.fileName.substringBeforeLast('.')
        val tagTitle = h.title?.takeIf { meaningful(it) && it != stem && Text.norm(it) != Text.norm(FileNameParser.clean(h.fileName)) }
        val tagArtist = h.artist?.takeIf { meaningful(it) }
        if (tagTitle != null && tagArtist != null) out.add(Expectation(tagArtist, tagTitle, "tags"))
        val (fa, ft) = FileNameParser.parse(h.fileName)
        if (fa != null && meaningful(fa) && meaningful(ft)) out.add(Expectation(fa, ft, "filename"))
        else for ((a, t) in FileNameParser.looseSplits(h.fileName)) {
            if (!meaningful(t)) continue
            out.add(if (a == null) Expectation(null, t, LOOSE_TITLE) else Expectation(a, t, LOOSE))
        }
        return out
    }

    /** True when the file name or the tags say something a result can be compared with. */
    fun hasHint(h: SongHints) = expectations(h).isNotEmpty()

    /** "Ebi - Shab Geryeh" style text of what the file says (first expectation), for the review screen. */
    fun hintText(exps: List<Expectation>): String {
        val e = exps.firstOrNull { it.from == "filename" } ?: exps.firstOrNull { it.from == "tags" }
            ?: exps.firstOrNull { it.from == LOOSE_TITLE } ?: exps.firstOrNull() ?: return ""
        return listOfNotNull(e.artist, e.title).joinToString(" - ")
    }

    // ---------- verdict ----------

    /**
     * [strict] for text-search / AcoustID / AudD / ACRCloud results: the title must fit and, when an artist is
     * expected, the artist too. Shazam: a result only fails if BOTH artist and title differ (artist swap and feat.
     * allowed), or if the duration differs a lot.
     */
    fun check(result: TrackInfo, h: SongHints, fileDurationSec: Int?, strict: Boolean): Verdict {
        val all = expectations(h)
        val dur = durationProblem(result.catalogDurationSec, fileDurationSec, strict)
        // A strict result must name the artist too: the loose whole-name guess has none.
        val exps = if (strict) all.filter { it.from != LOOSE_TITLE }.ifEmpty { all } else all
        if (exps.isEmpty()) return if (dur != null) Verdict(false, dur) else Verdict.PASS
        val fits = fitsAny(result, exps, strict)
        return when {
            !fits -> Verdict(false, "differs from " + exps.joinToString(" / ") { "${it.from} \"${it.artist} - ${it.title}\"" }, exps)
            dur != null -> Verdict(false, dur, exps)
            else -> Verdict(true, "ok", exps)
        }
    }

    /**
     * Tags that contradict the file name may themselves be wrong (e.g. written by an earlier bad match):
     * then the result has to fit the file name.
     */
    private fun fitsAny(result: TrackInfo, exps: List<Expectation>, strict: Boolean): Boolean {
        val names = exps.filter { isName(it) }
        val conflict = names.isNotEmpty() && exps.any { t -> t.from == "tags" && names.none { n -> fits(TrackInfo(title = t.title, artist = t.artist), n, false) } }
        return if (conflict) names.any { fits(result, it, strict) } else exps.any { fits(result, it, strict) }
    }

    /**
     * 0..1: how well the result fits the best expectation (title and artist similarity averaged; an expectation
     * without artist counts the title only). Null when the file says nothing usable.
     */
    fun score(result: TrackInfo, h: SongHints): Double? {
        val exps = expectations(h).ifEmpty { return null }
        return exps.maxOf { e ->
            val t = maxOf(similarity(stripVersion(e.title), stripVersion(result.title.orEmpty())), similarity(e.title, result.title.orEmpty()))
            if (e.artist == null) t else {
                val a = if (artistMatches(e.artist, result.artist)) 1.0 else similarity(e.artist, result.artist.orEmpty())
                val swapped = (similarity(e.artist, result.title.orEmpty()) + similarity(e.title, result.artist.orEmpty())) / 2
                maxOf((t + a) / 2, swapped)
            }
        }
    }

    /** Full sanity verdict: [check] plus radio-show / mix / podcast detection, as review flags. */
    data class Assessment(val ok: Boolean, val flags: List<ReviewReason.Flag>, val score: Double?)

    fun assess(result: TrackInfo, h: SongHints, fileDurationSec: Int?, strict: Boolean): Assessment {
        val v = check(result, h, fileDurationSec, strict)
        val flags = ArrayList<ReviewReason.Flag>()
        val mix = MixTitle.reviewReason(result.title, result.album, h.fileName, h.title, result.artist) != null
        if (mix) flags.add(ReviewReason.Flag(ReviewReason.Kind.MIX, result.title.orEmpty()))
        else if (MixTitle.albumLooksLikeShow(result.album) && v.expectations.isNotEmpty() &&
            !(v.ok && fitsAny(result, v.expectations, true))) {
            // Album of a radio show / DJ mix and not clearly the file's song: suspicious too.
            flags.add(ReviewReason.Flag(ReviewReason.Kind.MIX, result.album.orEmpty()))
        }
        if (!v.ok) {
            val dur = durationProblem(result.catalogDurationSec, fileDurationSec, strict)
            val fitsName = v.expectations.isEmpty() || fitsAny(result, if (strict) v.expectations.filter { it.from != LOOSE_TITLE }.ifEmpty { v.expectations } else v.expectations, strict)
            if (!fitsName) flags.add(ReviewReason.Flag(ReviewReason.Kind.MISMATCH, hintText(v.expectations)))
            if (dur != null) flags.add(ReviewReason.Flag(ReviewReason.Kind.DURATION, "${fileDurationSec}/${result.catalogDurationSec}"))
        }
        return Assessment(flags.isEmpty(), flags, score(result, h))
    }

    /**
     * Offline check of tags already in a file ("Check suspicious songs"): radio / mix titles, or tags that do not
     * fit the file name at all. Empty = looks fine. Nothing is flagged without a meaningful title in the tags.
     */
    fun audit(title: String?, artist: String?, album: String?, fileName: String): List<ReviewReason.Flag> {
        if (!meaningful(title)) return emptyList()
        val flags = ArrayList<ReviewReason.Flag>()
        val tags = TrackInfo(title = title, artist = artist?.takeIf { meaningful(it) }, album = album)
        if (MixTitle.reviewReason(title, album, fileName, null, tags.artist) != null) flags.add(ReviewReason.Flag(ReviewReason.Kind.MIX, title!!))
        val names = expectations(SongHints(fileName, null, null, null))
        if (names.isNotEmpty() && names.none { fits(tags, it, false) }) flags.add(ReviewReason.Flag(ReviewReason.Kind.MISMATCH, hintText(names)))
        else if (flags.isEmpty() && MixTitle.albumLooksLikeShow(album) && names.isNotEmpty() && names.none { fits(tags, it, true) })
            flags.add(ReviewReason.Flag(ReviewReason.Kind.MIX, album!!))
        return flags
    }

    fun fits(r: TrackInfo, e: Expectation, strict: Boolean): Boolean {
        val title = titleMatches(e.title, r.title)
        val artist = artistMatches(e.artist, r.artist)
        // "Title - Artist" file names, and the artist being part of the title ("X - Y feat. Z").
        val swapped = titleMatches(e.artist, r.title) && artistMatches(e.title, r.artist)
        val inTitle = e.artist != null && artists(r.title.orEmpty() + " , " + r.artist.orEmpty()).any { similarity(it, e.artist) >= 0.8 }
        return if (strict) swapped || (title && (e.artist == null || artist || inTitle)) else swapped || title || artist
    }

    /** Long-file rule: the file is at least twice the track and more than 6 min longer (a mix / podcast containing it). */
    fun hugeDurationMismatch(catalogSec: Int?, fileSec: Int?): Boolean =
        catalogSec != null && fileSec != null && catalogSec > 0 && fileSec >= 2 * catalogSec && fileSec - catalogSec > 6 * 60

    /** The value nearest to [target] (or the first one if the target is unknown). */
    fun closest(values: List<Int>, target: Int?): Int? =
        if (target == null) values.firstOrNull() else values.minByOrNull { abs(it - target) }

    /** "Differs a lot": > 90 s and > 50 % of the longer (strict: > 30 s and > 25 % of the shorter). */
    fun durationProblem(catalogSec: Int?, fileSec: Int?, strict: Boolean): String? {
        if (catalogSec == null || fileSec == null || catalogSec <= 0 || fileSec <= 0) return null
        val d = abs(catalogSec - fileSec)
        val bad = if (strict) d > 30 && d.toDouble() / minOf(catalogSec, fileSec) > 0.25
                  else d > 90 && d.toDouble() / maxOf(catalogSec, fileSec) > 0.5
        // Normal: e.g. a 2-minute catalog track for an 8-minute file; an extended mix twice the radio edit still passes.
        return if (bad) "duration ${fileSec}s vs ${catalogSec}s" else null
    }

    /** Same recording? (two Shazam samples agreeing) */
    fun sameTrack(a: TrackInfo?, b: TrackInfo?): Boolean =
        a != null && b != null && titleMatches(a.title, b.title) && artistMatches(a.artist, b.artist)
}
