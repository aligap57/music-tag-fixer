package ir.musictag.core

/**
 * Sanity check between recognition and writing (see [MatchCheck]). A Shazam result that does not fit the file name
 * / tags (or whose length differs a lot) gets one more Shazam sample from another part of the track; if that one
 * fits, it is used, otherwise the song is held for review with up to [MAX_CANDIDATES] proposals.
 * Fallback results (AcoustID, AudD, ACRCloud, text search) are checked strictly and go to review directly.
 */
object Verifier {
    const val MAX_CANDIDATES = 3

    data class Outcome(
        /** What would be written (the first proposal when [needsReview]). */
        val info: TrackInfo,
        val needsReview: Boolean,
        val reason: String,
        /** All proposals, [info] first (only filled when [needsReview]). */
        val candidates: List<TrackInfo> = listOf(info),
    )

    fun isStrict(info: TrackInfo) = info.source != "shazam"

    fun verify(
        first: TrackInfo,
        hints: SongHints,
        fileDurationSec: Int?,
        enrich: (TrackInfo) -> Unit,
        confirm: (TrackInfo) -> TrackInfo?,
        textSearch: (SongHints) -> TrackInfo?,
        log: (String) -> Unit = {},
        longFile: Boolean = false,
    ): Outcome {
        enrich(first)
        // Long file whose match is a much shorter track (a mix / podcast containing it): no more samples, review.
        if (longFile && MatchCheck.hugeDurationMismatch(first.catalogDurationSec, fileDurationSec)) {
            val reason = "file ${fileDurationSec}s contains a ${first.catalogDurationSec}s track (mix / podcast?)"
            log("check: $reason")
            return Outcome(first, true, reason, listOf(first))
        }
        val v1 = MatchCheck.check(first, hints, fileDurationSec, isStrict(first))
        val mix1 = MixTitle.reviewReason(first.title, first.album, hints.fileName, hints.title)
        if (v1.ok && mix1 == null) return Outcome(first, false, v1.reason)
        log("check: ${first.artist} - ${first.title}: ${mix1 ?: v1.reason}")
        val candidates = arrayListOf(first)
        var reason = mix1 ?: v1.reason
        if (!isStrict(first)) {
            val second = try { confirm(first) } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                log("confirm failed: ${e.message}"); null
            }
            if (second != null && !MatchCheck.sameTrack(first, second)) {
                enrich(second)
                val v2 = MatchCheck.check(second, hints, fileDurationSec, false)
                val mix2 = MixTitle.reviewReason(second.title, second.album, hints.fileName, hints.title)
                if (v2.ok && mix2 == null) { log("check: second sample fits: ${second.artist} - ${second.title}"); return Outcome(second, false, "confirmed by second sample") }
                candidates.add(second)
                reason += "; second sample: ${second.artist} - ${second.title}"
            } else reason += if (second == null) "; second sample: no match" else "; second sample agrees"
        }
        // What the file name / tags point to, as a choice.
        val text = try { textSearch(hints) } catch (e: java.util.concurrent.CancellationException) { throw e } catch (_: Exception) { null }
        if (text != null && text.identified() && candidates.none { MatchCheck.sameTrack(it, text) }) {
            enrich(text); candidates.add(text)
        }
        val fn = if (mix1 != null) MixTitle.fileNameTitleCandidate(first, hints) else null
        if (fn != null && candidates.none { MatchCheck.sameTrack(it, fn) }) candidates.add(fn)
        // Fit the file first; a file-name title is preferred over a mix/album name when both otherwise pass.
        fun rank(info: TrackInfo): Int {
            val ok = MatchCheck.check(info, hints, fileDurationSec, isStrict(info)).ok &&
                MixTitle.reviewReason(info.title, info.album, hints.fileName, hints.title) == null
            val fromFile = fn != null && MatchCheck.sameTrack(info, fn)
            return (if (ok) 2 else 0) + (if (fromFile) 1 else 0)
        }
        val ordered = candidates.sortedByDescending { rank(it) }.take(MAX_CANDIDATES)
        return Outcome(ordered.first(), true, reason, ordered)
    }
}
