package ir.musictag.desktop

import ir.musictag.core.EqPresets
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 5-band peaking equalizer (the Android preset bands: 60 Hz, 230 Hz, 910 Hz, 3.6 kHz, 14 kHz) plus a bass-boost low
 * shelf, applied in-process to 16-bit stereo PCM decoded by ffmpeg. RBJ cookbook biquads, per-channel state.
 * Thread-safe settings: the audio thread picks up new coefficients at the next buffer.
 */
class Equalizer(private val sampleRate: Int = AudioPlayer.RATE) {
    @Volatile var enabled = false
    @Volatile private var gains: List<Float> = List(5) { 0f }
    @Volatile private var bass = 0
    @Volatile private var version = 0
    private var builtVersion = -1
    private var filters: List<Biquad> = emptyList()
    private var preamp = 1.0

    fun set(gainsDb: List<Float>, bassBoost: Int) {
        gains = gainsDb.take(5).map { it.coerceIn(-12f, 12f) }
        bass = bassBoost.coerceIn(0, 1000)
        version++
    }

    /** Bass boost strength 0..1000 (Android BassBoost scale) -> up to +9 dB low shelf at 100 Hz. */
    private fun bassDb() = bass / 1000.0 * 9.0

    private fun rebuild() {
        val f = ArrayList<Biquad>()
        EqPresets.REFERENCE_HZ.forEachIndexed { i, hz ->
            val g = gains.getOrElse(i) { 0f }.toDouble()
            if (g != 0.0 && hz < sampleRate / 2) f.add(Biquad.peaking(sampleRate, hz.toDouble(), 1.0, g))
        }
        if (bass > 0) f.add(Biquad.lowShelf(sampleRate, 100.0, bassDb()))
        filters = f
        // 1.53 (Cabinet approach): no negative pre-amp from the largest boost (that lowered every other band and
        // made the sound muffled); peaks are caught by the soft limiter in process().
        preamp = 10.0.pow(ir.musictag.core.EqCurve.preampDb(gains, bass) / 20.0)
        builtVersion = version
    }

    /** In place, interleaved stereo little-endian 16-bit [buf] of [len] bytes. [gain] is the volume (0..1). */
    fun process(buf: ByteArray, len: Int, gain: Float) {
        val eq = enabled
        if (eq && builtVersion != version) rebuild()
        val active = eq && filters.isNotEmpty()
        if (!active && gain >= 0.999f) return
        val g = gain.toDouble() * (if (active) preamp else 1.0)
        var i = 0
        var ch = 0
        while (i + 1 < len) {
            val s = ((buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)).toShort().toDouble()
            var x = s
            if (active) for (f in filters) x = f.next(x, ch)
            x *= g
            if (active) x = ir.musictag.core.EqCurve.softLimit(x / 32768.0) * 32767.0
            val v = x.coerceIn(-32768.0, 32767.0).toInt()
            buf[i] = (v and 0xFF).toByte()
            buf[i + 1] = ((v shr 8) and 0xFF).toByte()
            i += 2
            ch = ch xor 1
        }
    }

    class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
        private val x1 = DoubleArray(2); private val x2 = DoubleArray(2)
        private val y1 = DoubleArray(2); private val y2 = DoubleArray(2)

        fun next(x: Double, ch: Int): Double {
            val y = b0 * x + b1 * x1[ch] + b2 * x2[ch] - a1 * y1[ch] - a2 * y2[ch]
            x2[ch] = x1[ch]; x1[ch] = x
            y2[ch] = y1[ch]; y1[ch] = y
            return y
        }

        /** Magnitude response in dB at [hz] (for tests / the UI curve). */
        fun responseDb(hz: Double, rate: Int): Double {
            val w = 2 * PI * hz / rate
            val cr = cos(w); val sr = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
            val nr = b0 + b1 * cr + b2 * c2; val ni = -(b1 * sr + b2 * s2)
            val dr = 1 + a1 * cr + a2 * c2; val di = -(a1 * sr + a2 * s2)
            val mag = sqrt((nr * nr + ni * ni) / (dr * dr + di * di))
            return 20 * kotlin.math.log10(mag)
        }

        companion object {
            fun peaking(rate: Int, f0: Double, q: Double, db: Double): Biquad {
                val a = 10.0.pow(db / 40)
                val w = 2 * PI * f0 / rate
                val alpha = sin(w) / (2 * q)
                val a0 = 1 + alpha / a
                return Biquad((1 + alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha / a) / a0)
            }

            fun lowShelf(rate: Int, f0: Double, db: Double): Biquad {
                val a = 10.0.pow(db / 40)
                val w = 2 * PI * f0 / rate
                val cw = cos(w)
                val alpha = sin(w) / 2 * sqrt(2.0)
                val sa = 2 * sqrt(a) * alpha
                val a0 = (a + 1) + (a - 1) * cw + sa
                return Biquad(
                    a * ((a + 1) - (a - 1) * cw + sa) / a0,
                    2 * a * ((a - 1) - (a + 1) * cw) / a0,
                    a * ((a + 1) - (a - 1) * cw - sa) / a0,
                    -2 * ((a - 1) + (a + 1) * cw) / a0,
                    ((a + 1) + (a - 1) * cw - sa) / a0,
                )
            }
        }
    }
}
