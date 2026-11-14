package ir.musictag.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Streaming mono resampler (windowed-sinc, Blackman window) to 16 kHz.
 * Feed float samples in [-1, 1] with [push], then call [finish].
 */
class Resampler(private val sourceRate: Int, private val targetRate: Int = ShazamSignature.SAMPLE_RATE_HZ) {
    private companion object { const val TABLE_RES = 512 }
    private val ratio = sourceRate.toDouble() / targetRate
    // Low-pass cutoff relative to the source Nyquist.
    private val cutoff = if (ratio > 1.0) 0.95 / ratio else 0.95
    private val halfTaps = if (ratio > 1.0) (16 * ratio).toInt() + 1 else 16
    private var buffer = FloatArray(1 shl 16)
    private var bufLen = 0
    private var bufStart = 0L // absolute index of buffer[0]
    private var nextOut = 0L // index of next output sample
    private val out = ShortArrayBuilder()
    private val passthrough = sourceRate == targetRate

    fun push(samples: FloatArray, count: Int = samples.size) {
        if (passthrough) {
            for (i in 0 until count) out.add(toShort(samples[i]))
            return
        }
        ensure(bufLen + count)
        System.arraycopy(samples, 0, buffer, bufLen, count)
        bufLen += count
        produce(final = false)
    }

    fun finish(): ShortArray {
        if (!passthrough) produce(final = true)
        return out.toArray()
    }

    private fun ensure(size: Int) {
        if (size > buffer.size) buffer = buffer.copyOf(maxOf(size, buffer.size * 2))
    }

    private fun produce(final: Boolean) {
        val bufEnd = bufStart + bufLen
        while (true) {
            val center = nextOut * ratio
            val hi = floor(center).toLong() + halfTaps
            if (!final && hi >= bufEnd) break
            if (final && floor(center).toLong() >= bufEnd) break
            val lo = floor(center).toLong() - halfTaps + 1
            var acc = 0.0
            var norm = 0.0
            for (j in lo..hi) {
                val x = center - j
                val w = kernel(x)
                norm += w
                if (j < bufStart || j >= bufEnd) continue
                acc += buffer[(j - bufStart).toInt()] * w
            }
            out.add(toShort((if (norm != 0.0) acc / norm else 0.0).toFloat()))
            if (nextOut and 8191L == 0L) CancelToken.checkCurrent()
            nextOut++
        }
        // drop consumed input
        val keepFrom = floor(nextOut * ratio).toLong() - halfTaps
        val drop = (keepFrom - bufStart).toInt()
        if (drop > 0 && drop <= bufLen) {
            System.arraycopy(buffer, drop, buffer, 0, bufLen - drop)
            bufLen -= drop
            bufStart += drop
        }
    }

    // Kernel sampled every 1/TABLE_RES input samples, linearly interpolated (avoids trig per tap).
    private val table: DoubleArray by lazy {
        DoubleArray(halfTaps * TABLE_RES + 2) { i -> exactKernel(i.toDouble() / TABLE_RES) }
    }

    private fun kernel(x: Double): Double {
        val ax = abs(x)
        if (ax >= halfTaps) return 0.0
        val pos = ax * TABLE_RES
        val i = pos.toInt()
        val f = pos - i
        return table[i] * (1 - f) + table[i + 1] * f
    }

    private fun exactKernel(x: Double): Double {
        val ax = abs(x)
        if (ax >= halfTaps) return 0.0
        val sinc = if (ax < 1e-9) 1.0 else sin(PI * cutoff * x) / (PI * cutoff * x)
        val n = (x + halfTaps) / (2.0 * halfTaps)
        val blackman = 0.42 - 0.5 * cos(2 * PI * n) + 0.08 * cos(4 * PI * n)
        return sinc * blackman
    }

    private fun toShort(v: Float): Short {
        val s = (v * 32767f).roundToInt()
        return s.coerceIn(-32768, 32767).toShort()
    }
}

class ShortArrayBuilder(initial: Int = 1 shl 16) {
    private var data = ShortArray(initial)
    var size = 0
        private set

    fun add(v: Short) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    fun toArray(): ShortArray = data.copyOf(size)
}

object Pcm {
    /** Interleaved signed 16-bit little-endian bytes -> mono float. */
    fun s16leToMonoFloat(bytes: ByteArray, length: Int, channels: Int): FloatArray {
        val frames = length / 2 / channels
        val outArr = FloatArray(frames)
        var idx = 0
        for (f in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) {
                val lo = bytes[idx].toInt() and 0xFF
                val hi = bytes[idx + 1].toInt()
                sum += ((hi shl 8) or lo).toShort() / 32768f
                idx += 2
            }
            outArr[f] = sum / channels
        }
        return outArr
    }
}
