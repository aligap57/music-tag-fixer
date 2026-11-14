package ir.musictag.core

import java.io.IOException

/**
 * "Full scan" for long files (DJ mixes, podcasts, radio recordings): samples every [STEP_SEC] s,
 * sends the loudest 12 s of each step to Shazam (quiet steps skipped), and merges consecutive hits
 * of the same track into a tracklist with start times.
 */
object FullScan {
    const val STEP_SEC = 30
    const val WINDOW_SEC = 12
    /** Retries after HTTP 429 / blocked answers; the rate limiter waits 1, 2, 4, 8, 15, 15 min between them. */
    @Volatile var maxRateLimitRetries = 6

    data class Hit(val sampleStartSec: Double, val info: TrackInfo?)

    data class Segment(
        val startSec: Double, var endSec: Double, val artist: String, val title: String,
        val album: String?, val hits: Int, val lastHitSec: Double,
    ) {
        val label get() = "$artist - $title"
    }

    data class Result(val segments: List<Segment>, val samples: Int, val sent: Int, val quietSkipped: Int,
                      val error: Exception?, val durationSec: Double)

    interface Listener {
        fun progress(done: Int, total: Int) {}
        fun busy(waitMs: Long) {}
        fun resumed() {}
    }

    fun formatTime(sec: Double, longFormat: Boolean): String {
        val s = maxOf(0, sec.toInt())
        return if (longFormat) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
    }

    fun tracklistText(r: Result): String {
        val long = r.durationSec >= 3600
        return r.segments.joinToString("\n") { "${formatTime(it.startSec, long)} ${it.label}" }
    }

    private fun key(i: TrackInfo) = Text.norm(i.artist.orEmpty()) + "|" + Text.norm(i.title.orEmpty())

    /** Merges hits in time order: same track again within [gapSec] extends the segment. */
    fun merge(hits: List<Hit>, durationSec: Double, gapSec: Double = STEP_SEC * 2.5): List<Segment> {
        data class Acc(val key: String, val info: TrackInfo, val start: Double, var last: Double, var n: Int)
        val acc = ArrayList<Acc>()
        for (h in hits.sortedBy { it.sampleStartSec }) {
            val info = h.info?.takeIf { it.identified() } ?: continue
            val k = key(info)
            val cur = acc.lastOrNull()
            if (cur != null && cur.key == k && h.sampleStartSec - cur.last <= gapSec) { cur.last = h.sampleStartSec; cur.n++; continue }
            // Shazam says where in the song the sample is: song start = sample time - offset.
            // In mixes songs often start mid-way; if that puts the start inside the previous song's last sample,
            // place the boundary halfway between that sample's end and this one.
            val est = info.matchOffsetSec?.takeIf { it in -WINDOW_SEC.toDouble()..1800.0 }?.let { h.sampleStartSec - it } ?: h.sampleStartSec
            val floor = minOf(cur?.let { it.last + WINDOW_SEC } ?: 0.0, h.sampleStartSec)
            var start = if (est >= floor) minOf(est, h.sampleStartSec + WINDOW_SEC) else (floor + h.sampleStartSec) / 2
            if (start < 15 && cur == null) start = 0.0
            acc.add(Acc(k, info, start, h.sampleStartSec, 1))
        }
        return acc.mapIndexed { i, a ->
            val end = if (i + 1 < acc.size) acc[i + 1].start else durationSec
            Segment(a.start, end, a.info.artist!!, a.info.title!!, a.info.album, a.n, a.last)
        }
    }

    fun scan(
        audio: AudioSource,
        durationSec: Double,
        listener: Listener = object : Listener {},
        log: (String) -> Unit = {},
        send: (ShazamSignature.Fingerprint) -> TrackInfo?,
    ): Result {
        val steps = maxOf(1, kotlin.math.ceil(durationSec / STEP_SEC).toInt())
        val hits = ArrayList<Hit>()
        var sent = 0; var quiet = 0
        var error: Exception? = null
        try {
            for (i in 0 until steps) {
                CancelToken.checkCurrent()
                listener.progress(i, steps)
                val t = i * STEP_SEC.toDouble()
                val pcm = audio.pcm16k(t, minOf(STEP_SEC.toDouble(), durationSec - t)) ?: continue
                val pick = ShazamSampler.loudest(pcm, t, WINDOW_SEC) ?: continue
                if (pick.db < ShazamSampler.QUIET_DB) { quiet++; continue }
                ShazamRateLimiter.awaitGap({ listener.busy(it) })
                val end = minOf(pcm.size, pick.offset + WINDOW_SEC * ShazamSignature.SAMPLE_RATE_HZ)
                val fp = ShazamSignature.fingerprint(pcm.copyOfRange(pick.offset, end))
                if (fp.peakCount == 0) continue
                sent++
                val info = sendWithBackoff(fp, listener, send)
                log("full scan ${formatTime(pick.startSec, durationSec >= 3600)} -> ${info?.let { "${it.artist} - ${it.title} (+${it.matchOffsetSec})" } ?: "no match"}")
                hits.add(Hit(pick.startSec, info))
            }
            listener.progress(steps, steps)
        } catch (e: java.util.concurrent.CancellationException) { throw e
        } catch (e: Exception) { error = e }
        return Result(merge(hits, durationSec), steps, sent, quiet, error, durationSec)
    }

    private fun sendWithBackoff(fp: ShazamSignature.Fingerprint, listener: Listener,
                                send: (ShazamSignature.Fingerprint) -> TrackInfo?): TrackInfo? {
        var waited = false
        try {
            val r = ShazamRateLimiter.call(maxRateLimitRetries, { waited = true; listener.busy(it) }) { send(fp) }
            if (waited) listener.resumed()
            return r
        } catch (e: java.util.concurrent.CancellationException) { throw e
        } catch (e: ServiceNetworkException) { throw e
        } catch (e: ShazamException) { throw ServiceNetworkException("Shazam", e)
        } catch (e: IOException) { throw ServiceNetworkException("Shazam", e)
        } catch (e: org.json.JSONException) { throw ServiceNetworkException("Shazam", e) }
    }
}
