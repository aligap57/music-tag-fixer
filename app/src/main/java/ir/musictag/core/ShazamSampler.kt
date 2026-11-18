package ir.musictag.core

import java.io.IOException
import kotlin.math.log10
import kotlin.math.sqrt

/** A recognition service could not be reached (DNS, timeout, refused, rate-limited…). Not a "no match". */
class ServiceNetworkException(val service: String, cause: Exception) :
    IOException("$service: ${cause.message ?: cause.javaClass.simpleName}", cause)

/** One attempt at a recognition service; shown in the song view when nothing matched. */
enum class AttemptOutcome { MATCH, NO_MATCH, SKIPPED, ERROR }

data class ServiceAttempt(
    val id: String,
    val outcome: AttemptOutcome,
    /** Machine reason when skipped: no_key, incomplete_key, no_sample, long_file. */
    val reason: String? = null,
    val detail: String? = null,
)

/** What recognition tried; shown in the song view when nothing matched. */
class RecognitionReport {
    @Volatile var shazamSamples = 0
    @Volatile var quietSkipped = 0
    /** Long file, no Shazam match in its 2 samples: probably a podcast or a DJ mix (fallbacks were skipped). */
    @Volatile var probablyMix = false
    /** Extra Shazam request spent to confirm a result that did not fit the file name / tags. */
    @Volatile var confirmSamples = 0
    val tried = java.util.Collections.synchronizedList(ArrayList<String>())
    val attempts = java.util.Collections.synchronizedList(ArrayList<ServiceAttempt>())
    /** A 16 kHz PCM window already decoded for Shazam, reused for AudD / ACRCloud. */
    @Volatile var fallbackPcm16: ShortArray? = null

    fun record(id: String, outcome: AttemptOutcome, reason: String? = null, detail: String? = null) {
        attempts.add(ServiceAttempt(id, outcome, reason, detail))
        if (outcome != AttemptOutcome.SKIPPED && id !in tried) tried.add(id)
    }

    fun keepFallbackPcm(pcm: ShortArray) {
        if (pcm.size >= ShazamSignature.SAMPLE_RATE_HZ && pcm.size > (fallbackPcm16?.size ?: 0)) {
            fallbackPcm16 = pcm
        }
    }
}

/**
 * Picks where to sample a track for Shazam:
 *  - positions scaled by duration (5 for tracks > 4 min, 3 for shorter ones),
 *  - around each position scans [SCAN_SEC] s, measures RMS loudness per 0.5 s block and sends the loudest
 *    [SAMPLE_SEC] s inside it; near-silent candidates are skipped, overlapping ones are not re-sent,
 *  - if every 10 s sample fails, retries the two loudest spots with a 12 s sample.
 *    (Measured live: Shazam answers 4–12 s signatures but returns no match for 16, 20 and 29 s.)
 */
object ShazamSampler {
    const val SAMPLE_SEC = 10
    const val LONG_SEC = 12
    const val SCAN_SEC = 30
    const val QUIET_DB = -50.0
    /** Retries after HTTP 429 (each waits for the rate limiter's window reset). */
    @Volatile var maxRateLimitRetries = 2
    /**
     * User cap on real Shazam requests per song (Settings). null = Auto: current behavior
     * (all normal positions, extras for quiet ones, then up to two 12 s retries; about 7 on a long track).
     * 1–7 = stop sending once that many requests have gone out. 429 retries of the same sample do not count.
     */
    @Volatile var maxSamplesPerSong: Int? = null
    const val MAX_SAMPLES_MIN = 1
    const val MAX_SAMPLES_MAX = 7

    /** Effective request cap, or null when Auto (no user cap). Long-file mode is always at most [LONG_FILE_MAX_SAMPLES]. */
    fun effectiveSampleCap(maxSamples: Int? = maxSamplesPerSong, longFile: Boolean = false): Int? {
        val user = maxSamples?.coerceIn(MAX_SAMPLES_MIN, MAX_SAMPLES_MAX)
        return if (longFile) minOf(user ?: LONG_FILE_MAX_SAMPLES, LONG_FILE_MAX_SAMPLES) else user
    }
    private val EXTRA_POSITIONS = listOf(0.4, 0.6, 0.2, 0.8, 0.1, 0.9, 0.05, 0.95, 0.25, 0.35, 0.45, 0.55, 0.65, 0.75)
    private const val RATE = ShazamSignature.SAMPLE_RATE_HZ
    private const val BLOCK = RATE / 2

    fun positions(durationSec: Double?): List<Double> =
        if (durationSec != null && durationSec > 240) listOf(0.5, 0.3, 0.7, 0.15, 0.85) else listOf(0.5, 0.3, 0.7)

    /** RMS in dBFS of each 0.5 s block. */
    fun blockDb(pcm: ShortArray): DoubleArray {
        val n = pcm.size / BLOCK
        return DoubleArray(n) { b ->
            if (b % 64 == 0) CancelToken.checkCurrent()
            var sum = 0.0
            for (i in b * BLOCK until (b + 1) * BLOCK) { val v = pcm[i] / 32768.0; sum += v * v }
            val rms = sqrt(sum / BLOCK)
            if (rms <= 1e-6) -120.0 else 20 * log10(rms)
        }
    }

    /** A chosen sample: absolute start in seconds and mean block loudness. */
    data class Pick(val startSec: Double, val db: Double, val scan: ShortArray, val scanStartSec: Double, val offset: Int)

    /** Loudest [seconds]-long stretch of [scan] (mean of block dB, so quiet gaps pull the score down). */
    fun loudest(scan: ShortArray, scanStartSec: Double, seconds: Int = SAMPLE_SEC): Pick? {
        if (scan.size < RATE * 3) return null
        val db = blockDb(scan)
        val win = minOf(seconds * 2, db.size)
        if (win == 0) return null
        var best = -1; var bestScore = Double.NEGATIVE_INFINITY
        var sum = 0.0
        for (i in db.indices) {
            sum += db[i]
            if (i >= win) sum -= db[i - win]
            if (i >= win - 1) {
                val score = sum / win
                if (score > bestScore + 1e-9) { bestScore = score; best = i - win + 1 }
            }
        }
        val offset = best * BLOCK
        return Pick(scanStartSec + offset.toDouble() / RATE, bestScore, scan, scanStartSec, offset)
    }

    private fun slice(p: Pick, seconds: Int): ShortArray {
        val len = seconds * RATE
        val center = p.offset + SAMPLE_SEC * RATE / 2
        val start = (center - len / 2).coerceIn(0, maxOf(0, p.scan.size - len))
        return p.scan.copyOfRange(start, minOf(p.scan.size, start + len))
    }

    /** Scan window (16 kHz PCM, start second) around [position]. */
    private fun scan(audio: AudioSource, durationSec: Double?, position: Double): Pair<ShortArray, Double>? {
        if (durationSec != null && durationSec > 0) {
            val start = (durationSec * position - SCAN_SEC / 2.0).coerceIn(0.0, maxOf(0.0, durationSec - SCAN_SEC))
            audio.pcm16k(start, SCAN_SEC.toDouble())?.let { return it to start }
        }
        val w = audio.window16k(position) ?: return null
        val start = (durationSec ?: 0.0) * position - w.size / 2.0 / RATE
        return w to maxOf(0.0, start)
    }

    /**
     * Shazam with smart sampling. Returns the first match, null for "no match anywhere".
     * A network/HTTP failure stops immediately and is thrown as [ServiceNetworkException].
     */
    fun identify(
        audio: AudioSource,
        durationHint: Double?,
        report: RecognitionReport = RecognitionReport(),
        log: (String) -> Unit = {},
        onWait: (Long) -> Unit = {},
        longFile: Boolean = false,
        maxSamples: Int? = maxSamplesPerSong,
        send: (ShazamSignature.Fingerprint) -> TrackInfo?,
    ): TrackInfo? {
        val duration = audio.durationSec ?: durationHint
        if (longFile) return identifyLong(audio, duration, report, log, onWait, send, maxSamples)
        val cap = effectiveSampleCap(maxSamples, longFile = false)
        val sent = ArrayList<Pick>()
        var requests = 0
        var capLogged = false
        fun atCap() = cap != null && requests >= cap
        fun stopForCap(): Boolean {
            if (!atCap()) return false
            if (!capLogged) { log("shazam sample cap $cap reached after $requests request(s), stopping"); capLogged = true }
            return true
        }
        fun request(pcm: ShortArray, what: String, startSec: Double? = null): TrackInfo? {
            if (stopForCap()) return null
            ShazamRateLimiter.awaitGap(onWait)
            val fp = ShazamSignature.fingerprint(pcm)
            if (fp.peakCount == 0) return null
            requests++
            report.shazamSamples++
            val r = sendLimited(fp, onWait, send)
            log("shazam $what -> ${r?.let { "${it.artist} - ${it.title}" } ?: "no match"}")
            r?.sampleStartSec = startSec
            return r?.takeIf { it.identified() }
        }
        // Normal positions first; extras fill in for quiet ones; 12 s retries only if budget remains.
        for (pos in positions(duration)) {
            if (stopForCap()) break
            CancelToken.checkCurrent()
            val (pcm, start) = scan(audio, duration, pos) ?: continue
            val pick = loudest(pcm, start) ?: continue
            if (pick.db < QUIET_DB) { report.quietSkipped++; log("shazam @${(pos * 100).toInt()}%: quiet (${"%.1f".format(pick.db)} dB), skipped"); continue }
            report.keepFallbackPcm(slice(pick, LONG_SEC))
            if (sent.any { kotlin.math.abs(it.startSec - pick.startSec) < SAMPLE_SEC / 2.0 }) continue
            sent.add(pick)
            request(slice(pick, SAMPLE_SEC), "@${(pos * 100).toInt()}% t=${"%.1f".format(pick.startSec)}s ${"%.1f".format(pick.db)} dB", pick.startSec)?.let { return it }
        }
        // Quiet positions were skipped: look (decode only, no requests) at more places and send the loudest ones.
        if (!stopForCap() && report.quietSkipped > 0 && duration != null && duration > SCAN_SEC) {
            val extra = ArrayList<Pick>()
            for (pos in EXTRA_POSITIONS) {
                CancelToken.checkCurrent()
                val (pcm, start) = scan(audio, duration, pos) ?: continue
                val p = loudest(pcm, start) ?: continue
                if (p.db >= QUIET_DB && (sent + extra).none { kotlin.math.abs(it.startSec - p.startSec) < SAMPLE_SEC / 2.0 }) extra.add(p)
            }
            for (p in extra.sortedByDescending { it.db }.take(minOf(3, report.quietSkipped))) {
                if (stopForCap()) break
                report.keepFallbackPcm(slice(p, LONG_SEC))
                sent.add(p)
                request(slice(p, SAMPLE_SEC), "extra t=${"%.1f".format(p.startSec)}s ${"%.1f".format(p.db)} dB", p.startSec)?.let { return it }
            }
        }
        // Longer (12 s) sample at the two loudest spots, only while the cap still has room.
        for (pick in sent.sortedByDescending { it.db }.take(2)) {
            if (stopForCap()) break
            CancelToken.checkCurrent()
            request(slice(pick, LONG_SEC), "12s t=${"%.1f".format(pick.startSec)}s", pick.startSec)?.let { return it }
        }
        return null
    }

    /** Long files (>= 12 min, no full scan): only these positions, at most [LONG_FILE_MAX_SAMPLES] requests. */
    val LONG_FILE_POSITIONS = listOf(0.3, 0.6, 0.45, 0.75, 0.15)
    const val LONG_FILE_MAX_SAMPLES = 2

    /**
     * Podcast / DJ-mix guard: at most 2 Shazam requests (30 % and 60 %; a quiet spot is replaced by the next
     * position without spending a request). No extra positions, no 12 s retries.
     */
    private fun identifyLong(audio: AudioSource, duration: Double?, report: RecognitionReport, log: (String) -> Unit,
                             onWait: (Long) -> Unit, send: (ShazamSignature.Fingerprint) -> TrackInfo?,
                             maxSamples: Int? = maxSamplesPerSong): TrackInfo? {
        val cap = effectiveSampleCap(maxSamples, longFile = true)!!
        val userCap = maxSamples?.coerceIn(MAX_SAMPLES_MIN, MAX_SAMPLES_MAX)
        var requests = 0
        var capLogged = false
        val sent = ArrayList<Double>()
        for (pos in LONG_FILE_POSITIONS) {
            if (requests >= cap) {
                // Log only when the user's cap (not the built-in long-file max of 2) is what stopped us.
                if (userCap != null && userCap <= LONG_FILE_MAX_SAMPLES && !capLogged) {
                    log("shazam sample cap $cap reached after $requests request(s), stopping")
                    capLogged = true
                }
                break
            }
            CancelToken.checkCurrent()
            val (pcm, start) = scan(audio, duration, pos) ?: continue
            val pick = loudest(pcm, start) ?: continue
            if (pick.db < QUIET_DB) { report.quietSkipped++; continue }
            report.keepFallbackPcm(slice(pick, LONG_SEC))
            if (sent.any { kotlin.math.abs(it - pick.startSec) < SAMPLE_SEC.toDouble() }) continue
            ShazamRateLimiter.awaitGap(onWait)
            val fp = ShazamSignature.fingerprint(slice(pick, SAMPLE_SEC))
            if (fp.peakCount == 0) continue
            sent.add(pick.startSec); requests++; report.shazamSamples++
            val r = sendLimited(fp, onWait, send)
            log("shazam long-file @${(pos * 100).toInt()}% t=${"%.1f".format(pick.startSec)}s -> ${r?.let { "${it.artist} - ${it.title}" } ?: "no match"}")
            r?.sampleStartSec = pick.startSec
            if (r != null && r.identified()) return r
        }
        return null
    }

    /** Positions tried for a confirmation sample, in order. */
    private val CONFIRM_POSITIONS = listOf(0.2, 0.5, 0.8, 0.3, 0.7, 0.4, 0.6)
    const val CONFIRM_MIN_DISTANCE_SEC = 30.0

    /**
     * One extra Shazam request (through the rate limiter) from a part of the track at least
     * [CONFIRM_MIN_DISTANCE_SEC] away from [avoidStartSec] (the sample that gave the doubtful result).
     * Returns the match, or null for no match / no usable position.
     */
    fun confirm(
        audio: AudioSource,
        durationHint: Double?,
        avoidStartSec: Double?,
        report: RecognitionReport = RecognitionReport(),
        log: (String) -> Unit = {},
        onWait: (Long) -> Unit = {},
        /** Starts already sampled (the doubtful one and earlier confirmations); the new start is added. */
        tried: MutableList<Double> = ArrayList(),
        send: (ShazamSignature.Fingerprint) -> TrackInfo?,
    ): TrackInfo? {
        val duration = audio.durationSec ?: durationHint
        if (avoidStartSec != null && tried.none { kotlin.math.abs(it - avoidStartSec) < 0.01 }) tried.add(avoidStartSec)
        for (pos in CONFIRM_POSITIONS) {
            CancelToken.checkCurrent()
            val (pcm, start) = scan(audio, duration, pos) ?: continue
            val pick = loudest(pcm, start) ?: continue
            if (pick.db < QUIET_DB) continue
            if (tried.any { kotlin.math.abs(pick.startSec - it) < CONFIRM_MIN_DISTANCE_SEC }) continue
            tried.add(pick.startSec)
            ShazamRateLimiter.awaitGap(onWait)
            val fp = ShazamSignature.fingerprint(slice(pick, SAMPLE_SEC))
            if (fp.peakCount == 0) continue
            report.shazamSamples++; report.confirmSamples++
            val r = sendLimited(fp, onWait, send)
            log("shazam confirm t=${"%.1f".format(pick.startSec)}s -> ${r?.let { "${it.artist} - ${it.title}" } ?: "no match"}")
            r?.sampleStartSec = pick.startSec
            return r?.takeIf { it.identified() }
        }
        log("shazam confirm: no position ${CONFIRM_MIN_DISTANCE_SEC.toInt()} s away from the samples already taken")
        return null
    }

    private fun sendLimited(fp: ShazamSignature.Fingerprint, onWait: (Long) -> Unit,
                            send: (ShazamSignature.Fingerprint) -> TrackInfo?): TrackInfo? {
        try {
            return ShazamRateLimiter.call(maxRateLimitRetries, onWait) { send(fp) }
        } catch (e: java.util.concurrent.CancellationException) { throw e
        } catch (e: ServiceNetworkException) { throw e
        } catch (e: ShazamException) { throw ServiceNetworkException("Shazam", e)
        } catch (e: IOException) { throw ServiceNetworkException("Shazam", e)
        } catch (e: org.json.JSONException) { throw ServiceNetworkException("Shazam", e) }
    }
}

/** In-memory [AudioSource] (tests, or already decoded audio). */
class PcmAudioSource(private val pcm16: ShortArray, private val pcm11: ShortArray? = null) : AudioSource {
    override val durationSec: Double get() = pcm16.size.toDouble() / ShazamSignature.SAMPLE_RATE_HZ
    override fun pcm16k(startSec: Double, seconds: Double): ShortArray {
        val r = ShazamSignature.SAMPLE_RATE_HZ
        val s = (startSec * r).toInt().coerceIn(0, pcm16.size); val e = minOf(pcm16.size, s + (seconds * r).toInt())
        return pcm16.copyOfRange(s, e)
    }
    override fun window16k(position: Double): ShortArray {
        val r = ShazamSignature.SAMPLE_RATE_HZ
        val c = (pcm16.size * position).toInt(); val h = 7 * r
        return pcm16.copyOfRange(maxOf(0, c - h), minOf(pcm16.size, c + h))
    }
    override fun head11k(seconds: Int): ShortArray? = pcm11?.let { it.copyOf(minOf(it.size, seconds * 11025)) }
}
