package ir.musictag.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tanh

/**
 * 1.53 equalizer gain math, modelled on the user's Cabinet app:
 *  - every band gets exactly the dB the user set (no automatic "minus the largest boost" pre-amp, which made the
 *    whole song quieter / muffled whenever bass was raised);
 *  - the old BassBoost effect (it has its own hidden attenuation on many phones) is folded into the curve as a
 *    smooth low-frequency lift;
 *  - clipping is handled by a limiter at the end of the chain (DynamicsProcessing limiter on Android, a soft
 *    limiter on the Mac), which only acts on peaks, instead of a global negative gain.
 */
object EqCurve {
    /** Bass slider 0..1000 (old BassBoost scale) -> extra dB at the lowest frequencies. */
    const val BASS_MAX_DB = 9f
    const val MAX_DB = 15f

    /** Pre-amp in dB applied before the EQ. Always 0: no compensation that lowers the other bands. */
    fun preampDb(gainsDb: List<Float>, bassBoost: Int): Float = 0f

    fun bassDb(bassBoost: Int): Float = bassBoost.coerceIn(0, 1000) / 1000f * BASS_MAX_DB

    /** Smooth low-shelf weight: 1 below ~80 Hz, 0 above ~320 Hz (log-frequency cosine fade). */
    fun bassWeight(hz: Float): Float {
        val lo = 80f; val hi = 320f
        if (hz <= lo) return 1f
        if (hz >= hi) return 0f
        val t = (ln(hz / lo) / ln(hi / lo))
        return (0.5f * (1f + kotlin.math.cos(Math.PI.toFloat() * t)))
    }

    /** Total gain in dB at [hz]: user bands (log-interpolated on the 5 reference bands) + bass lift. */
    fun gainAt(gainsDb: List<Float>, bassBoost: Int, hz: Float): Float =
        (EqPresets.interpolate(gainsDb, hz.toInt().coerceAtLeast(1)) + bassDb(bassBoost) * bassWeight(hz)).coerceIn(-MAX_DB, MAX_DB)

    /** Log-spaced band centres between 30 Hz and 18 kHz (same layout as Cabinet's DynamicsProcessing bands). */
    fun centers(bands: Int): FloatArray {
        if (bands <= 1) return floatArrayOf(1000f)
        return FloatArray(bands) { i -> (30.0 * (18000.0 / 30.0).pow(i.toDouble() / (bands - 1))).toFloat() }
    }

    /** True when the curve is flat (EQ can be bypassed). */
    fun isFlat(gainsDb: List<Float>, bassBoost: Int) = gainsDb.all { abs(it) < 0.05f } && bassBoost <= 0

    /**
     * Soft limiter for floating-point samples in -1..1 (Mac): transparent below [threshold], smooth tanh knee above,
     * never exceeds 1.0. Used instead of a global pre-amp so boosted bands don't lower everything else.
     */
    fun softLimit(x: Double, threshold: Double = 0.85, ceiling: Double = 0.98): Double {
        val a = abs(x)
        if (a <= threshold) return x
        val room = ceiling - threshold
        val y = threshold + room * tanh((a - threshold) / room)
        return if (x < 0) -y else y
    }
}
