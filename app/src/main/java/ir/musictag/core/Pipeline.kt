package ir.musictag.core

import java.io.IOException

/** Abstracts what differs between Android and the JVM tests. */
interface CoverNormalizer {
    /** Returns (bytes, mime) or null if not a usable image. */
    fun normalize(data: ByteArray): Pair<ByteArray, String>?
}

object SimpleCoverNormalizer : CoverNormalizer {
    override fun normalize(data: ByteArray): Pair<ByteArray, String>? {
        if (data.size > 2 * 1024 * 1024) return null
        return when {
            data.size > 3 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte() -> data to "image/jpeg"
            data.size > 8 && data[0] == 0x89.toByte() && data[1] == 'P'.code.toByte() -> data to "image/png"
            else -> null
        }
    }
}

/** Keys the user entered in Settings; empty = that service is skipped. */
data class ServiceKeys(
    val acoustIdKey: String = "",
    val auddToken: String = "",
    val acrHost: String = "",
    val acrAccessKey: String = "",
    val acrSecret: String = "",
)

/** Audio access for the recognizers (Android: MediaCodec; tests: ffmpeg). */
interface AudioSource {
    /** 16 kHz mono PCM, ~14 s window centered at [position] (0..1) of the track. */
    fun window16k(position: Double): ShortArray?
    /** 11025 Hz mono PCM of the first [seconds] seconds (for Chromaprint). */
    fun head11k(seconds: Int): ShortArray?
    /** Track length if known. */
    val durationSec: Double? get() = null
    /** 16 kHz mono PCM from [startSec] for [seconds]; null if this source can only give [window16k]. */
    fun pcm16k(startSec: Double, seconds: Double): ShortArray? = null
}

object Recognizer {
    private val client = ShazamClient()

    /** Replaces the Shazam HTTP call (tests). */
    @Volatile var shazamOverride: ((ShazamSignature.Fingerprint) -> TrackInfo?)? = null
    private fun shazamSend(fp: ShazamSignature.Fingerprint): TrackInfo? =
        shazamOverride?.invoke(fp) ?: if (shazamOverride != null) null else ShazamClient.parse(client.recognize(fp))

    /** Shazam only (kept for compatibility / tests). */
    fun identify(segmentProvider: (Double) -> ShortArray?): TrackInfo? =
        ShazamSampler.identify(object : AudioSource {
            override fun window16k(position: Double) = segmentProvider(position)
            override fun head11k(seconds: Int): ShortArray? = null
        }, null, send = ::shazamSend)

    /**
     * Shazam -> AcoustID -> AudD -> ACRCloud -> Deezer/iTunes text search.
     * Throws the first error (network errors as [ServiceNetworkException]) only if nothing matched.
     */
    fun identifyWithFallbacks(
        audio: AudioSource,
        hints: SongHints,
        keys: ServiceKeys,
        report: RecognitionReport = RecognitionReport(),
        onWait: (Long) -> Unit = {},
        /** File >= 12 min that is not full-scanned: 2 Shazam samples only, no fallbacks (see [RecognitionReport.probablyMix]). */
        longFile: Boolean = false,
        log: (String) -> Unit = {},
    ): TrackInfo? {
        val errors = ArrayList<Exception>()
        fun attempt(name: String, block: () -> TrackInfo?): TrackInfo? = try {
            val r = block()
            if (r != null && r.identified()) {
                report.record(name, AttemptOutcome.MATCH)
                log("$name -> ${r.artist} - ${r.title}")
                r
            } else {
                report.record(name, AttemptOutcome.NO_MATCH)
                log("$name -> no match")
                null
            }
        } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
            log("$name failed: ${e.message}")
            val wrapped = if (e is IOException && e !is ServiceNetworkException) ServiceNetworkException(serviceName(name), e) else e
            report.record(name, AttemptOutcome.ERROR, detail = wrapped.message)
            errors.add(wrapped)
            null
        }

        attempt("shazam") {
            ShazamSampler.identify(audio, hints.durationSec?.toDouble(), report, log, onWait, longFile, send = ::shazamSend)
        }?.let { return it }
        if (longFile) {
            // Network trouble is not "no match": report it; otherwise skip AcoustID / AudD / ACRCloud / text search.
            errors.firstOrNull()?.let { throw it }
            report.probablyMix = true
            fun skipFallbacks(id: String, used: Boolean) {
                if (used) report.record(id, AttemptOutcome.SKIPPED, "long_file")
            }
            skipFallbacks("acoustid", keys.acoustIdKey.isNotBlank())
            skipFallbacks("audd", keys.auddToken.isNotBlank())
            skipFallbacks("acrcloud", keys.acrHost.isNotBlank() || keys.acrAccessKey.isNotBlank() || keys.acrSecret.isNotBlank())
            report.record("text", AttemptOutcome.SKIPPED, "long_file")
            log("long file, no Shazam match in ${report.shazamSamples} samples: probably a podcast / mix")
            return null
        }

        if (keys.acoustIdKey.isNotBlank()) attempt("acoustid") {
            val pcm = audio.head11k(120) ?: return@attempt null
            val fp = Chromaprint.encode(Chromaprint.rawFingerprint(pcm))
            val dur = hints.durationSec ?: (pcm.size / Chromaprint.SAMPLE_RATE)
            AcoustId.lookup(keys.acoustIdKey.trim(), fp, dur)
        }?.let { return it } else report.record("acoustid", AttemptOutcome.SKIPPED, "no_key")

        val sampleWav = lazy { FallbackSample.wav(audio, hints, report) }
        if (keys.auddToken.isNotBlank()) {
            val wav = sampleWav.value
            if (wav == null) {
                report.record("audd", AttemptOutcome.SKIPPED, "no_sample")
                log("audd skipped: no audio sample")
            } else attempt("audd") {
                AudD.recognize(keys.auddToken.trim(), wav)
            }?.let { return it }
        } else report.record("audd", AttemptOutcome.SKIPPED, "no_key")

        if (keys.acrHost.isNotBlank() && keys.acrAccessKey.isNotBlank() && keys.acrSecret.isNotBlank()) {
            val wav = sampleWav.value
            if (wav == null) {
                report.record("acrcloud", AttemptOutcome.SKIPPED, "no_sample")
                log("acrcloud skipped: no audio sample")
            } else attempt("acrcloud") {
                AcrCloud.recognize(keys.acrHost, keys.acrAccessKey.trim(), keys.acrSecret.trim(), wav)
            }?.let { return it }
        } else {
            val any = keys.acrHost.isNotBlank() || keys.acrAccessKey.isNotBlank() || keys.acrSecret.isNotBlank()
            report.record("acrcloud", AttemptOutcome.SKIPPED, if (any) "incomplete_key" else "no_key")
        }

        attempt("text") { TextSearch.find(hints) }?.let { return it }

        // A network error matters more than "no match": the song was not really checked.
        (errors.firstOrNull { it is ServiceNetworkException } ?: errors.firstOrNull())?.let { throw it }
        return null
    }

    /** One confirmation sample (via the rate limiter) away from the doubtful one and [tried]; null = no match. */
    fun confirmShazam(audio: AudioSource, hints: SongHints, avoidStartSec: Double?, report: RecognitionReport = RecognitionReport(),
                      onWait: (Long) -> Unit = {}, log: (String) -> Unit = {}, tried: MutableList<Double> = ArrayList()): TrackInfo? =
        ShazamSampler.confirm(audio, hints.durationSec?.toDouble(), avoidStartSec, report, log, onWait, tried, ::shazamSend)

    /**
     * Second opinions for a doubtful match: AcoustID, AudD and ACRCloud (those with keys), each asked once,
     * except [skip] (the service that gave the doubtful result). Errors count as no answer.
     */
    fun otherServices(audio: AudioSource, hints: SongHints, keys: ServiceKeys, report: RecognitionReport, skip: String?,
                      log: (String) -> Unit = {}): List<TrackInfo> {
        val out = ArrayList<TrackInfo>()
        fun ask(name: String, block: () -> TrackInfo?) {
            if (name == skip) return
            try {
                CancelToken.checkCurrent()
                val r = block()
                log("check: $name -> ${r?.let { "${it.artist} - ${it.title}" } ?: "no match"}")
                if (r != null && r.identified()) out.add(r)
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) { log("check: $name failed: ${e.message}") }
        }
        if (keys.acoustIdKey.isNotBlank()) ask("acoustid") {
            val pcm = audio.head11k(120) ?: return@ask null
            val fp = Chromaprint.encode(Chromaprint.rawFingerprint(pcm))
            AcoustId.lookup(keys.acoustIdKey.trim(), fp, hints.durationSec ?: (pcm.size / Chromaprint.SAMPLE_RATE))
        }
        val wav = lazy { FallbackSample.wav(audio, hints, report) }
        if (keys.auddToken.isNotBlank()) ask("audd") { wav.value?.let { AudD.recognize(keys.auddToken.trim(), it) } }
        if (keys.acrHost.isNotBlank() && keys.acrAccessKey.isNotBlank() && keys.acrSecret.isNotBlank()) ask("acrcloud") {
            wav.value?.let { AcrCloud.recognize(keys.acrHost, keys.acrAccessKey.trim(), keys.acrSecret.trim(), it) }
        }
        return out
    }

    private fun serviceName(id: String) = when (id) {
        "shazam" -> "Shazam"; "acoustid" -> "AcoustID"; "audd" -> "AudD"; "acrcloud" -> "ACRCloud"
        "text" -> "Deezer/iTunes"; else -> id
    }

    fun enrichAndFetchCover(info: TrackInfo, normalizer: CoverNormalizer, wantLyrics: Boolean = true, fileName: String? = null) {
        // The recognizer's own album (Shazam metadata / text search) is one candidate among the catalogs'.
        info.album?.takeIf { it.isNotBlank() }?.let { info.albumCandidates.add(AlbumCandidate(it, info.year, info.source ?: "shazam", coverUrl = info.coverUrl)) }
        ITunes.enrich(info)
        try { Deezer.enrich(info) } catch (e: java.util.concurrent.CancellationException) { throw e } catch (_: Exception) {}
        // Original studio album / single over compilations, earliest year.
        val chosen = AlbumChooser.apply(info)
        if (wantLyrics) try { Lyrics.fetchLrclib(info, fileName) } catch (e: java.util.concurrent.CancellationException) { throw e } catch (_: Exception) {}
        val candidates = LinkedHashSet<String>()
        // The chosen album's own cover first.
        chosen?.takeIf { it.source == "itunes" || it.source == "deezer" }?.coverUrl?.let { url -> if (chosen.source == "itunes" || url.contains("mzstatic")) candidates.addAll(ITunes.artworkSizes(url)) else candidates.add(url) }
        info.itunesArtwork?.let { candidates.addAll(ITunes.artworkSizes(it)) }
        info.deezerCover?.let { candidates.add(it) }
        info.coverUrl?.let { candidates.add(it) }
        for (url in candidates) {
            CancelToken.checkCurrent()
            val resp = try { Http.request(url, timeoutMs = 25000, maxBytes = 6 * 1024 * 1024) } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) { null } ?: continue
            if (resp.code != 200 || resp.body.isEmpty()) continue
            val norm = normalizer.normalize(resp.body) ?: continue
            info.coverData = norm.first
            info.coverMime = norm.second
            return
        }
    }
}
