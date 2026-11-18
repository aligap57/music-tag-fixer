package ir.musictag.core

import ir.musictag.core.ReviewReason.Flag
import ir.musictag.core.ReviewReason.Kind

/**
 * Sanity check between recognition and writing (see [MatchCheck.assess]). A result that does not fit the file name
 * / tags, looks like a radio show / mix / podcast ("Radio Alizo 41" for "Ebi-Shab-Geryeh.mp3"), or whose length
 * differs a lot is not written straight away:
 *  1. Shazam result: up to [MAX_CONFIRM] more Shazam samples from other parts of the song (about 20 %, 50 %, 80 %);
 *  2. the other services (AcoustID, AudD, ACRCloud, when keys are set);
 *  3. a text search with what the file name / tags say ("Ebi Shab Geryeh").
 * The first result that fits is used (a text-search result only when it strictly fits a meaningful hint);
 * otherwise the song is held for review with up to [MAX_CANDIDATES] proposals.
 */
object Verifier {
    const val MAX_CANDIDATES = 3
    const val MAX_CONFIRM = 3

    data class Outcome(
        /** What would be written (the first proposal when [needsReview]). */
        val info: TrackInfo,
        val needsReview: Boolean,
        /** [ReviewReason]-encoded flags when [needsReview]; a short English note otherwise. */
        val reason: String,
        /** All proposals, [info] first (only filled when [needsReview]). */
        val candidates: List<TrackInfo> = listOf(info),
    )

    fun isStrict(info: TrackInfo) = info.source != "shazam"

    private inline fun <T> safe(log: (String) -> Unit, what: String, block: () -> T?): T? = try { block() }
        catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) { log("$what failed: ${e.message}"); null }

    /** "Artist - Title" from the file name (or its first loose split, "Ebi-Shab-Geryeh" -> Ebi / Shab Geryeh). */
    fun fileNameCandidate(hints: SongHints): TrackInfo? {
        val (fa, ft) = FileNameParser.parse(hints.fileName)
        val pair = if (fa != null) fa to ft else FileNameParser.looseSplits(hints.fileName).firstOrNull { it.first != null }?.let { it.first!! to it.second }
        val (a, t) = pair ?: return null
        if (!MatchCheck.meaningful(a) || !MatchCheck.meaningful(t)) return null
        return TrackInfo(title = t, artist = a, source = "filename")
    }

    fun verify(
        first: TrackInfo,
        hints: SongHints,
        fileDurationSec: Int?,
        enrich: (TrackInfo) -> Unit,
        /** One more Shazam sample from a part of the song not sampled yet; null = no match / no position left. */
        confirm: (TrackInfo) -> TrackInfo?,
        textSearch: (SongHints) -> TrackInfo?,
        log: (String) -> Unit = {},
        longFile: Boolean = false,
        /** Results of the other recognition services (AcoustID / AudD / ACRCloud), asked only for a doubtful match. */
        others: (TrackInfo) -> List<TrackInfo> = { emptyList() },
    ): Outcome {
        enrich(first)
        // Long file whose match is a much shorter track (a mix / podcast containing it): no more samples, review.
        if (longFile && MatchCheck.hugeDurationMismatch(first.catalogDurationSec, fileDurationSec)) {
            log("check: file ${fileDurationSec}s contains a ${first.catalogDurationSec}s track (mix / podcast?)")
            return Outcome(first, true, ReviewReason.encode(listOf(Flag(Kind.LONG_FILE, "$fileDurationSec/${first.catalogDurationSec}"))), listOf(first))
        }
        val a1 = MatchCheck.assess(first, hints, fileDurationSec, isStrict(first))
        if (a1.ok) return Outcome(first, false, "ok")
        log("check: ${first.artist} - ${first.title}: ${a1.flags.joinToString { it.kind.name + " " + it.detail }} (score ${a1.score})")
        val flags = ArrayList(a1.flags)
        val candidates = arrayListOf(first)
        fun fits(info: TrackInfo, strict: Boolean) = MatchCheck.assess(info, hints, fileDurationSec, strict).ok
        fun known(info: TrackInfo) = candidates.any { MatchCheck.sameTrack(it, info) }

        // 1. More Shazam samples from elsewhere in the song.
        if (!isStrict(first)) {
            var asked = 0; var agree = 0
            while (asked < MAX_CONFIRM) {
                asked++
                val r = safe(log, "confirm") { confirm(first) } ?: continue
                if (MatchCheck.sameTrack(first, r)) {
                    // The same answer twice more: other samples will not change it.
                    if (++agree >= 2) break
                    continue
                }
                if (known(r)) continue
                enrich(r)
                if (fits(r, false)) { log("check: sample $asked fits: ${r.artist} - ${r.title}"); return Outcome(r, false, "confirmed by another sample") }
                candidates.add(r)
            }
            flags.add(Flag(Kind.RETRIED, asked.toString()))
        }
        // 2. The other services.
        for (o in safe(log, "other services") { others(first) }.orEmpty()) {
            if (!o.identified() || known(o)) continue
            enrich(o)
            if (fits(o, true)) { log("check: ${o.source} fits: ${o.artist} - ${o.title}"); return Outcome(o, false, "confirmed by ${o.source}") }
            candidates.add(o)
        }
        // 3. What the file name / tags point to.
        val text = safe(log, "text search") { textSearch(hints) }
        if (text != null && text.identified() && !known(text)) {
            enrich(text)
            if (MatchCheck.hasHint(hints) && fits(text, true)) {
                log("check: text search fits: ${text.artist} - ${text.title}")
                return Outcome(text, false, "found by file name")
            }
            candidates.add(text)
        }
        flags.add(Flag(Kind.NO_CONFIRM))
        val mix = flags.any { it.kind == Kind.MIX }
        val mismatch = flags.any { it.kind == Kind.MISMATCH }
        // Mix title but the right artist ("Angel Album Mix, Vol. 1" by Amir Tataloo): the file-name title with that artist;
        // a different song altogether: what the file name says ("Ebi" / "Shab Geryeh"), as a choice to accept or edit.
        val fn = when {
            mismatch -> fileNameCandidate(hints)
            mix -> MixTitle.fileNameTitleCandidate(first, hints)
            else -> null
        }
        if (fn != null && !known(fn)) candidates.add(fn)
        // Fit the file first; a file-name title is preferred over a mix/album name when both otherwise pass.
        fun rank(info: TrackInfo): Double {
            val ok = MatchCheck.assess(info, hints, fileDurationSec, isStrict(info)).ok
            val fromFile = fn != null && MatchCheck.sameTrack(info, fn)
            // A full catalog result (cover, album) before the bare file-name guess when both fit.
            val bare = info.source == "filename" && candidates.any { it !== info && it.source != "filename" &&
                MatchCheck.assess(it, hints, fileDurationSec, isStrict(it)).ok }
            return (if (ok) 2.0 else 0.0) + (if (fromFile && !bare) 1.0 else 0.0) + (MatchCheck.score(info, hints) ?: 0.0) * 0.5
        }
        val ordered = candidates.sortedByDescending { rank(it) }.take(MAX_CANDIDATES)
        return Outcome(ordered.first(), true, ReviewReason.encode(flags), ordered)
    }
}
