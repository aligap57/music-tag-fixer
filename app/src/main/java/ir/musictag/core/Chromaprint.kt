package ir.musictag.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Pure-Kotlin port of Chromaprint's default algorithm (CHROMAPRINT_ALGORITHM_TEST2),
 * as used by fpcalc / AcoustID. Input: 11025 Hz mono 16-bit PCM.
 * Ported from github.com/acoustid/chromaprint (MIT).
 */
object Chromaprint {
    const val SAMPLE_RATE = 11025
    private const val FRAME_SIZE = 4096
    private const val STEP = FRAME_SIZE / 3 // frame_size - overlap
    private const val MIN_FREQ = 28
    private const val MAX_FREQ = 3520
    private const val BANDS = 12
    private val FILTER_COEFFS = doubleArrayOf(0.25, 0.75, 1.0, 0.75, 0.25)

    private class Classifier(val type: Int, val y: Int, val height: Int, val width: Int,
                             val t0: Double, val t1: Double, val t2: Double)

    private val CLASSIFIERS = arrayOf(
        Classifier(0, 4, 3, 15, 1.98215, 2.35817, 2.63523),
        Classifier(4, 4, 6, 15, -1.03809, -0.651211, -0.282167),
        Classifier(1, 0, 4, 16, -0.298702, 0.119262, 0.558497),
        Classifier(3, 8, 2, 12, -0.105439, 0.0153946, 0.135898),
        Classifier(3, 4, 4, 8, -0.142891, 0.0258736, 0.200632),
        Classifier(4, 0, 3, 5, -0.826319, -0.590612, -0.368214),
        Classifier(1, 2, 2, 9, -0.557409, -0.233035, 0.0534525),
        Classifier(2, 7, 3, 4, -0.0646826, 0.00620476, 0.0784847),
        Classifier(2, 6, 2, 16, -0.192387, -0.029699, 0.215855),
        Classifier(2, 1, 3, 2, -0.0397818, -0.00568076, 0.0292026),
        Classifier(5, 10, 1, 15, -0.53823, -0.369934, -0.190235),
        Classifier(3, 6, 2, 10, -0.124877, 0.0296483, 0.139239),
        Classifier(2, 1, 1, 14, -0.101475, 0.0225617, 0.231971),
        Classifier(3, 5, 6, 4, -0.0799915, -0.00729616, 0.063262),
        Classifier(1, 9, 2, 12, -0.272556, 0.019424, 0.302559),
        Classifier(3, 4, 2, 14, -0.164292, -0.0321188, 0.0846339),
    )
    private val MAX_FILTER_WIDTH = CLASSIFIERS.maxOf { it.width }

    private val window = DoubleArray(FRAME_SIZE) { i ->
        (1.0 / Short.MAX_VALUE) * (0.54 - 0.46 * cos(i * 2.0 * PI / (FRAME_SIZE - 1)))
    }
    private fun cRound(x: Double) = if (x >= 0) floor(x + 0.5) else -floor(-x + 0.5)
    private fun freqToIndex(freq: Double) = cRound(FRAME_SIZE * freq / SAMPLE_RATE).toInt()
    private val minIndex = maxOf(1, freqToIndex(MIN_FREQ.toDouble()))
    private val maxIndex = minOf(FRAME_SIZE / 2, freqToIndex(MAX_FREQ.toDouble()))
    private val notes = IntArray(FRAME_SIZE).also { n ->
        for (i in minIndex until maxIndex) {
            val freq = i.toDouble() * SAMPLE_RATE / FRAME_SIZE
            val octave = ln(freq / (440.0 / 16.0)) / ln(2.0)
            n[i] = (BANDS * (octave - floor(octave))).toInt()
        }
    }

    /** Raw 32-bit sub-fingerprints (same values as `fpcalc -raw`). */
    fun rawFingerprint(samples: ShortArray, length: Int = samples.size): IntArray {
        val fft = RealFft(FRAME_SIZE)
        val input = DoubleArray(FRAME_SIZE)
        val re = DoubleArray(FRAME_SIZE / 2 + 1)
        val im = DoubleArray(FRAME_SIZE / 2 + 1)
        val filterBuf = Array(8) { DoubleArray(BANDS) }
        var bufOffset = 0
        var bufSize = 1
        val image = RollingImage(256)
        val out = ArrayList<Int>()

        var start = 0
        var frameNo = 0
        while (start + FRAME_SIZE <= length) {
            if (frameNo++ and 31 == 0) CancelToken.checkCurrent()
            for (i in 0 until FRAME_SIZE) input[i] = samples[start + i] * window[i]
            fft.forward(input, re, im)
            // chroma
            val features = DoubleArray(BANDS)
            for (i in minIndex until maxIndex) features[notes[i]] += re[i] * re[i] + im[i] * im[i]
            // chroma filter
            filterBuf[bufOffset] = features
            bufOffset = (bufOffset + 1) % 8
            if (bufSize >= FILTER_COEFFS.size) {
                val offset = (bufOffset + 8 - FILTER_COEFFS.size) % 8
                val result = DoubleArray(BANDS)
                for (b in 0 until BANDS) for (j in FILTER_COEFFS.indices) result[b] += filterBuf[(offset + j) % 8][b] * FILTER_COEFFS[j]
                // normalizer
                var sq = 0.0
                for (v in result) sq += v * v
                val norm = if (sq > 0) sqrt(sq) else 0.0
                if (norm < 0.01) result.fill(0.0) else for (b in 0 until BANDS) result[b] /= norm
                // calculator
                image.addRow(result)
                if (image.numRows >= MAX_FILTER_WIDTH) out.add(subFingerprint(image, image.numRows - MAX_FILTER_WIDTH))
            } else bufSize++
            start += STEP
        }
        return out.toIntArray()
    }

    private val GRAY = intArrayOf(0, 1, 3, 2)

    private fun subFingerprint(img: RollingImage, x: Int): Int {
        var bits = 0
        for (c in CLASSIFIERS) {
            val v = applyFilter(img, c, x)
            val q = if (v < c.t1) (if (v < c.t0) 0 else 1) else (if (v < c.t2) 2 else 3)
            bits = (bits shl 2) or GRAY[q]
        }
        return bits
    }

    private fun sub(a: Double, b: Double) = ln((1.0 + a) / (1.0 + b))

    private fun applyFilter(img: RollingImage, c: Classifier, x: Int): Double {
        val y = c.y; val w = c.width; val h = c.height
        return when (c.type) {
            0 -> sub(img.area(x, y, x + w, y + h), 0.0)
            1 -> { val h2 = h / 2; sub(img.area(x, y + h2, x + w, y + h), img.area(x, y, x + w, y + h2)) }
            2 -> { val w2 = w / 2; sub(img.area(x + w2, y, x + w, y + h), img.area(x, y, x + w2, y + h)) }
            3 -> {
                val w2 = w / 2; val h2 = h / 2
                sub(img.area(x, y + h2, x + w2, y + h) + img.area(x + w2, y, x + w, y + h2),
                    img.area(x, y, x + w2, y + h2) + img.area(x + w2, y + h2, x + w, y + h))
            }
            4 -> { val h3 = h / 3; sub(img.area(x, y + h3, x + w, y + 2 * h3), img.area(x, y, x + w, y + h3) + img.area(x, y + 2 * h3, x + w, y + h)) }
            5 -> { val w3 = w / 3; sub(img.area(x + w3, y, x + 2 * w3, y + h), img.area(x, y, x + w3, y + h) + img.area(x + 2 * w3, y, x + w, y + h)) }
            else -> 0.0
        }
    }

    private class RollingImage(maxRows: Int) {
        private val maxRows = maxRows + 1
        private val data = DoubleArray(this.maxRows * BANDS)
        var numRows = 0
            private set

        private fun rowBase(i: Int) = (i % maxRows) * BANDS

        fun addRow(row: DoubleArray) {
            val cur = rowBase(numRows)
            var acc = 0.0
            for (c in 0 until BANDS) { acc += row[c]; data[cur + c] = acc }
            if (numRows > 0) {
                val last = rowBase(numRows - 1)
                for (c in 0 until BANDS) data[cur + c] = data[last + c] + data[cur + c]
            }
            numRows++
        }

        fun area(r1: Int, c1: Int, r2: Int, c2: Int): Double {
            if (r1 == r2 || c1 == c2) return 0.0
            return if (r1 == 0) {
                val row = rowBase(r2 - 1)
                if (c1 == 0) data[row + c2 - 1] else data[row + c2 - 1] - data[row + c1 - 1]
            } else {
                val row1 = rowBase(r1 - 1); val row2 = rowBase(r2 - 1)
                if (c1 == 0) data[row2 + c2 - 1] - data[row1 + c2 - 1]
                else data[row2 + c2 - 1] - data[row1 + c2 - 1] - data[row2 + c1 - 1] + data[row1 + c1 - 1]
            }
        }
    }

    /** Compressed + URL-safe base64 (no padding) fingerprint, as `fpcalc` prints and AcoustID expects. */
    fun encode(raw: IntArray, algorithm: Int = 1): String {
        val normal = ArrayList<Int>(raw.size * 8)
        val exceptional = ArrayList<Int>()
        fun process(v: Int) {
            var x = v.toLong() and 0xFFFFFFFFL
            var bit = 1; var lastBit = 0
            while (x != 0L) {
                if (x and 1L != 0L) {
                    val value = bit - lastBit
                    if (value >= 7) { normal.add(7); exceptional.add(value - 7) } else normal.add(value)
                    lastBit = bit
                }
                x = x ushr 1
                bit++
            }
            normal.add(0)
        }
        if (raw.isNotEmpty()) {
            process(raw[0])
            for (i in 1 until raw.size) process(raw[i] xor raw[i - 1])
        }
        val outBytes = java.io.ByteArrayOutputStream()
        outBytes.write(algorithm and 255)
        outBytes.write((raw.size shr 16) and 255); outBytes.write((raw.size shr 8) and 255); outBytes.write(raw.size and 255)
        outBytes.write(packBits(normal, 3))
        outBytes.write(packBits(exceptional, 5))
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(outBytes.toByteArray())
    }

    /** Little-endian bit packing, equivalent to PackInt3Array / PackInt5Array. */
    private fun packBits(values: List<Int>, bits: Int): ByteArray {
        val out = ByteArray((values.size * bits + 7) / 8)
        var bitPos = 0
        val mask = (1 shl bits) - 1
        for (v in values) {
            val x = v and mask
            for (b in 0 until bits) {
                if ((x shr b) and 1 == 1) {
                    val p = bitPos + b
                    out[p / 8] = (out[p / 8].toInt() or (1 shl (p % 8))).toByte()
                }
            }
            bitPos += bits
        }
        return out
    }
}
