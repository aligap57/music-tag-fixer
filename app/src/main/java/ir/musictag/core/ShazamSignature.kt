package ir.musictag.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/**
 * Kotlin port of the Shazam signature algorithm used by shazamio-core / SongRec
 * (github.com/shazamio/shazamio-core, src/fingerprinting/algorithm.rs and
 * signature_format.rs). Input is 16 kHz mono signed 16-bit PCM.
 */
object ShazamSignature {
    const val SAMPLE_RATE_HZ = 16000
    const val DEFAULT_SEGMENT_SECONDS = 10

    private const val FRAME_LENGTH = 2048
    private const val HOP_LENGTH = 128
    private const val BIN_COUNT = FRAME_LENGTH / 2 + 1
    private const val HISTORY_LENGTH = 256
    private const val PEAK_LAG = 45
    private const val REFERENCE_LAG = 48
    private val FREQUENCY_NEIGHBOUR_DISTANCES = intArrayOf(2, 3, 6, 9)
    private val TIME_NEIGHBOUR_DISTANCES = intArrayOf(4, 7, 14, 21, 28, 35, 42)
    private val SPREAD_BACK_LAGS = intArrayOf(1, 3, 6)
    private const val FIRST_PEAK_BIN = 10
    private const val LAST_PEAK_BIN = 1014
    private const val MIN_PEAK_POWER = 1.0f / 64.0f

    class Peak(val frame: Int, val magnitude: Int, val refinedBin: Int)

    class Fingerprint(
        val sampleRateHz: Int,
        val sampleCount: Int,
        /** band index 0..3 -> peaks in frame order */
        val peaksByBand: Map<Int, List<Peak>>,
    ) {
        val durationMs: Int get() = (sampleCount.toFloat() / sampleRateHz.toFloat() * 1000f).toInt()
        val peakCount: Int get() = peaksByBand.values.sumOf { it.size }

        fun encode(): ByteArray = encodeFingerprint(this)
        fun toDataUri(): String =
            "data:audio/vnd.shazam.sig;base64," + Base64.getEncoder().encodeToString(encode())
    }

    private val window: FloatArray = FloatArray(FRAME_LENGTH) { i ->
        val position = i + 1
        val s = sin(PI * position / (FRAME_LENGTH + 1).toDouble())
        (s * s).toFloat()
    }

    /** Cut the middle [seconds] of the samples, like shazamio-core's middle_segment. */
    fun middleSegment(samples: ShortArray, seconds: Int = DEFAULT_SEGMENT_SECONDS): ShortArray {
        val segment = seconds * SAMPLE_RATE_HZ
        if (samples.size <= segment) return samples
        val middle = samples.size / 2
        val half = segment / 2
        return samples.copyOfRange(middle - half, middle + half)
    }

    fun fingerprint(samples: ShortArray): Fingerprint {
        val spec = Spectrogram()
        val hops = samples.size / HOP_LENGTH
        for (h in 0 until hops) {
            if (h and 63 == 0) CancelToken.checkCurrent()
            spec.pushHop(samples, h * HOP_LENGTH)
        }
        return Fingerprint(SAMPLE_RATE_HZ, samples.size, spec.peaks)
    }

    private class Spectrogram {
        val fft = RealFft(FRAME_LENGTH)
        val samples = ShortArray(FRAME_LENGTH)
        val power = Array(HISTORY_LENGTH) { FloatArray(BIN_COUNT) }
        val spread = Array(HISTORY_LENGTH) { FloatArray(BIN_COUNT) }
        var count = 0
        val peaks = HashMap<Int, MutableList<Peak>>()
        val windowed = DoubleArray(FRAME_LENGTH)
        val re = DoubleArray(BIN_COUNT)
        val im = DoubleArray(BIN_COUNT)

        fun slot(lag: Int) = (count + HISTORY_LENGTH - 1 - lag) % HISTORY_LENGTH

        fun pushHop(src: ShortArray, offset: Int) {
            System.arraycopy(samples, HOP_LENGTH, samples, 0, FRAME_LENGTH - HOP_LENGTH)
            System.arraycopy(src, offset, samples, FRAME_LENGTH - HOP_LENGTH, HOP_LENGTH)

            for (i in 0 until FRAME_LENGTH) windowed[i] = (samples[i].toFloat() * window[i]).toDouble()
            fft.forward(windowed, re, im)
            val newPower = FloatArray(BIN_COUNT)
            for (b in 0 until BIN_COUNT) {
                val v = ((re[b] * re[b] + im[b] * im[b]) / 131072.0).toFloat()
                newPower[b] = max(v, 1e-10f)
            }
            val newSpread = newPower.copyOf()
            for (b in 0 until BIN_COUNT - 2) {
                newSpread[b] = max(max(newPower[b], newPower[b + 1]), newPower[b + 2])
            }

            count += 1
            for (lag in SPREAD_BACK_LAGS) {
                val earlier = spread[slot(lag)]
                for (b in 0 until BIN_COUNT) if (newSpread[b] > earlier[b]) earlier[b] = newSpread[b]
            }
            val s0 = slot(0)
            power[s0] = newPower
            spread[s0] = newSpread

            if (count > PEAK_LAG) pickPeaks()
        }

        fun pickPeaks() {
            val frameIndex = count - 1 - PEAK_LAG
            val candidate = power[slot(PEAK_LAG)]
            val reference = spread[slot(REFERENCE_LAG)]
            val timeNeighbours = ArrayList<FloatArray>(14)
            for (d in TIME_NEIGHBOUR_DISTANCES) {
                timeNeighbours.add(spread[slot(REFERENCE_LAG - d)])
                timeNeighbours.add(spread[slot(REFERENCE_LAG + d)])
            }
            for (bin in FIRST_PEAK_BIN..LAST_PEAK_BIN) {
                val p = candidate[bin]
                val below = bin - 1
                if (p < MIN_PEAK_POWER || p < reference[below]) continue
                var ok = true
                for (d in FREQUENCY_NEIGHBOUR_DISTANCES) {
                    if (!(p > reference[below - d] && p > reference[below + d])) { ok = false; break }
                }
                if (!ok) continue
                for (f in timeNeighbours) if (!(p > f[below])) { ok = false; break }
                if (!ok) continue

                val magnitude = logMagnitude(p)
                val refined = refineBin(bin, logMagnitude(candidate[bin - 1]), magnitude, logMagnitude(candidate[bin + 1]))
                val hz = refined * 125 / 1024
                val band = bandOf(hz) ?: continue
                peaks.getOrPut(band) { ArrayList() }.add(Peak(frameIndex, magnitude.toInt() and 0xFFFF, refined))
            }
        }
    }

    private fun logMagnitude(power: Float): Float = max(ln(power), 1.0f / 64.0f) * 1477.3f + 6144.0f

    private fun refineBin(bin: Int, below: Float, peak: Float, above: Float): Int {
        val curvature = peak * 2.0f - below - above
        val offset = (above - below) * 32.0f / curvature
        return (bin * 64 + offset.toInt()) and 0xFFFF
    }

    fun bandOf(hz: Int): Int? = when (hz) {
        in 250..519 -> 0
        in 520..1449 -> 1
        in 1450..3499 -> 2
        in 3500..5500 -> 3
        else -> null
    }

    private fun sampleRateId(rate: Int) = when (rate) {
        8000 -> 1; 11025 -> 2; 16000 -> 3; 32000 -> 4; 44100 -> 5; 48000 -> 6
        else -> throw IllegalArgumentException("Invalid sample rate $rate")
    }

    private fun le32(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF); out.write((v ushr 8) and 0xFF); out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF)
    }

    private fun le16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
    }

    private fun encodeFingerprint(fp: Fingerprint): ByteArray {
        val body = ByteArrayOutputStream()
        for (band in fp.peaksByBand.keys.sorted()) {
            val peaks = fp.peaksByBand.getValue(band)
            val enc = ByteArrayOutputStream()
            var previous = 0
            for (pk in peaks) {
                var delta = pk.frame - previous
                require(delta >= 0) { "the peaks of a band are in frame order" }
                if (delta >= 0xFF) {
                    enc.write(0xFF)
                    le32(enc, pk.frame)
                    delta = 0
                }
                enc.write(delta)
                le16(enc, pk.magnitude)
                le16(enc, pk.refinedBin)
                previous = pk.frame
            }
            val bytes = enc.toByteArray()
            le32(body, 0x60030040 + band)
            le32(body, bytes.size)
            body.write(bytes)
            while (body.size() % 4 != 0) body.write(0)
        }
        val bodyBytes = body.toByteArray()
        val bodyLength = bodyBytes.size + 8
        val padded = fp.sampleCount + fp.sampleRateHz * 24 / 100
        val words = intArrayOf(
            0xcafe2580.toInt(), 0, bodyLength, 0x94119c00.toInt(), 0, 0, 0,
            sampleRateId(fp.sampleRateHz) shl 27, 0, 0, padded, 0x007c0000, 0x40000000, bodyLength,
        )
        val buf = ByteBuffer.allocate(56 + bodyBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        for (w in words) buf.putInt(w)
        buf.put(bodyBytes)
        val sig = buf.array()
        val crc = CRC32()
        crc.update(sig, 8, sig.size - 8)
        val c = crc.value.toInt()
        sig[4] = (c and 0xFF).toByte(); sig[5] = ((c ushr 8) and 0xFF).toByte()
        sig[6] = ((c ushr 16) and 0xFF).toByte(); sig[7] = ((c ushr 24) and 0xFF).toByte()
        return sig
    }
}

/** Radix-2 real FFT returning bins 0..n/2 (like numpy.fft.rfft). */
internal class RealFft(private val n: Int) {
    private val levels = Integer.numberOfTrailingZeros(n)
    private val cosT = DoubleArray(n / 2) { kotlin.math.cos(2 * PI * it / n) }
    private val sinT = DoubleArray(n / 2) { kotlin.math.sin(2 * PI * it / n) }
    private val rev = IntArray(n) { Integer.reverse(it) ushr (32 - levels) }
    private val xr = DoubleArray(n)
    private val xi = DoubleArray(n)

    init { require(n > 1 && (n and (n - 1)) == 0) }

    fun forward(input: DoubleArray, outRe: DoubleArray, outIm: DoubleArray) {
        for (i in 0 until n) { xr[rev[i]] = input[i]; xi[rev[i]] = 0.0 }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val l = j + half
                    val c = cosT[k]; val s = sinT[k]
                    val tr = xr[l] * c + xi[l] * s
                    val ti = -xr[l] * s + xi[l] * c
                    xr[l] = xr[j] - tr; xi[l] = xi[j] - ti
                    xr[j] += tr; xi[j] += ti
                    k += step
                }
                i += size
            }
            size *= 2
        }
        for (b in 0..n / 2) { outRe[b] = xr[b]; outIm[b] = xi[b] }
    }
}
