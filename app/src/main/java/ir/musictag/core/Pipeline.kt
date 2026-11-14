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
            report.tried.add(name)
            val r = block()
            log("$name -> ${r?.let { "${it.artist} - ${it.title}" } ?: "no match"}"); r?.takeIf { it.identified() }
        } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
            log("$name failed: ${e.message}")
            errors.add(if (e is IOException && e !is ServiceNetworkException) ServiceNetworkException(serviceName(name), e) else e)
            null
        }

        attempt("shazam") {
            ShazamSampler.identify(audio, hints.durationSec?.toDouble(), report, log, onWait, longFile, send = ::shazamSend)
        }?.let { return it }
        if (longFile) {
            // Network trouble is not "no match": report it; otherwise skip AcoustID / AudD / ACRCloud / text search.
            errors.firstOrNull()?.let { throw it }
            report.probablyMix = true
            log("long file, no Shazam match in ${report.shazamSamples} samples: probably a podcast / mix")
            return null
        }

        if (keys.acoustIdKey.isNotBlank()) attempt("acoustid") {
            val pcm = audio.head11k(120) ?: return@attempt null
            val fp = Chromaprint.encode(Chromaprint.rawFingerprint(pcm))
            val dur = hints.durationSec ?: (pcm.size / Chromaprint.SAMPLE_RATE)
            AcoustId.lookup(keys.acoustIdKey.trim(), fp, dur)
        }?.let { return it }

        val sampleWav by lazy {
            // Loudest 12 s around the middle for the paid services.
            val dur = audio.durationSec ?: hints.durationSec?.toDouble()
            val scan = if (dur != null && dur > 0) audio.pcm16k((dur / 2 - 15).coerceAtLeast(0.0), 30.0) else null
            val pick = scan?.let { ShazamSampler.loudest(it, 0.0, 12) }
            val pcm = if (pick != null) scan.copyOfRange(pick.offset, minOf(scan.size, pick.offset + 12 * ShazamSignature.SAMPLE_RATE_HZ))
                      else audio.window16k(0.5)?.let { ShazamSignature.middleSegment(it, 12) }
            pcm?.let { Wav.fromPcm16Mono(it, ShazamSignature.SAMPLE_RATE_HZ) }
        }
        if (keys.auddToken.isNotBlank()) attempt("audd") {
            sampleWav?.let { AudD.recognize(keys.auddToken.trim(), it) }
        }?.let { return it }

        if (keys.acrHost.isNotBlank() && keys.acrAccessKey.isNotBlank() && keys.acrSecret.isNotBlank()) attempt("acrcloud") {
            sampleWav?.let { AcrCloud.recognize(keys.acrHost, keys.acrAccessKey.trim(), keys.acrSecret.trim(), it) }
        }?.let { return it }

        attempt("text") { TextSearch.find(hints) }?.let { return it }

        // A network error matters more than "no match": the song was not really checked.
        (errors.firstOrNull { it is ServiceNetworkException } ?: errors.firstOrNull())?.let { throw it }
        return null
    }

    /** One confirmation sample (via the rate limiter) away from the doubtful one; null = no match. */
    fun confirmShazam(audio: AudioSource, hints: SongHints, avoidStartSec: Double?, report: RecognitionReport = RecognitionReport(),
                      onWait: (Long) -> Unit = {}, log: (String) -> Unit = {}): TrackInfo? =
        ShazamSampler.confirm(audio, hints.durationSec?.toDouble(), avoidStartSec, report, log, onWait, ::shazamSend)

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
