package ir.musictag.core

/**
 * Builds a ~12 s WAV for AudD / ACRCloud.
 * Prefers a window Shazam already decoded, then other positions, so a mid-file
 * decode/seek failure (some VBR mp3 / m4a) does not silently skip those services.
 */
object FallbackSample {
    private val RATE = ShazamSignature.SAMPLE_RATE_HZ

    fun pcm(audio: AudioSource, hints: SongHints, report: RecognitionReport): ShortArray? {
        report.fallbackPcm16?.takeIf { it.size >= RATE }?.let { return trim12(it) }

        val dur = audio.durationSec ?: hints.durationSec?.toDouble()
        val starts = LinkedHashSet<Double>()
        if (dur != null && dur > 0) {
            starts.add((dur / 2.0 - 15.0).coerceAtLeast(0.0))
            starts.add((dur * 0.3 - 15.0).coerceAtLeast(0.0))
            starts.add((dur * 0.7 - 15.0).coerceAtLeast(0.0))
            starts.add(0.0)
        }
        for (start in starts) {
            val scan = audio.pcm16k(start, 30.0) ?: continue
            val pick = ShazamSampler.loudest(scan, start, 12)
            val slice = if (pick != null) {
                scan.copyOfRange(pick.offset, minOf(scan.size, pick.offset + 12 * RATE))
            } else if (scan.size >= RATE) trim12(scan) else continue
            if (slice.isNotEmpty()) {
                report.keepFallbackPcm(slice)
                return slice
            }
        }
        for (pos in listOf(0.5, 0.3, 0.7, 0.0)) {
            val w = audio.window16k(pos) ?: continue
            if (w.isEmpty()) continue
            val slice = ShazamSignature.middleSegment(w, 12)
            if (slice.isNotEmpty()) {
                report.keepFallbackPcm(slice)
                return slice
            }
        }
        return null
    }

    fun wav(audio: AudioSource, hints: SongHints, report: RecognitionReport): ByteArray? =
        pcm(audio, hints, report)?.let { Wav.fromPcm16Mono(it, RATE) }

    private fun trim12(pcm: ShortArray): ShortArray {
        val n = 12 * RATE
        return if (pcm.size <= n) pcm else ShazamSignature.middleSegment(pcm, 12)
    }
}
