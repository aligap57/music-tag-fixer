package ir.musictag.core

import kotlin.math.abs
import kotlin.math.ln

/** Built-in equalizer presets for a 5-band EQ (60 Hz, 230 Hz, 910 Hz, 3.6 kHz, 14 kHz), mapped onto any device bands. */
object EqPresets {
    data class Preset(val id: String, val gainsDb: List<Float>, val bassBoost: Int = 0)

    val REFERENCE_HZ = listOf(60, 230, 910, 3600, 14000)

    val ALL = listOf(
        Preset("flat", listOf(0f, 0f, 0f, 0f, 0f)),
        Preset("bass", listOf(6f, 4f, 0f, 0f, 1f), 400),
        Preset("rock", listOf(5f, 3f, -1f, 3f, 5f)),
        Preset("pop", listOf(-1f, 2f, 4f, 2f, -1f)),
        Preset("vocal", listOf(-2f, 0f, 4f, 3f, 0f)),
        Preset("classical", listOf(4f, 2f, -1f, 2f, 4f)),
        Preset("jazz", listOf(3f, 1f, -1f, 2f, 3f)),
        Preset("electronic", listOf(5f, 3f, 0f, 2f, 4f), 300),
        Preset("car", listOf(4f, 2f, 0f, 2f, 3f), 250),
        Preset("treble", listOf(0f, 0f, 1f, 4f, 6f)),
    )

    fun byId(id: String?): Preset? = ALL.firstOrNull { it.id == id }

    /**
     * Device band levels (millibels) for [gainsDb] given on [REFERENCE_HZ]: each device band takes the
     * log-frequency interpolation of the two nearest reference bands; clamped to the device range.
     */
    fun toDeviceLevels(gainsDb: List<Float>, centerHz: List<Int>, minMb: Int, maxMb: Int): List<Int> = centerHz.map { hz ->
        val db = interpolate(gainsDb, hz)
        (db * 100).toInt().coerceIn(minMb, maxMb)
    }

    fun interpolate(gainsDb: List<Float>, hz: Int): Float {
        if (gainsDb.isEmpty()) return 0f
        val ref = REFERENCE_HZ.take(gainsDb.size)
        if (hz <= ref.first()) return gainsDb.first()
        if (hz >= ref.last()) return gainsDb[ref.lastIndex]
        val i = ref.indexOfLast { it <= hz }
        val a = ref[i]; val b = ref[i + 1]
        val t = ((ln(hz.toDouble()) - ln(a.toDouble())) / (ln(b.toDouble()) - ln(a.toDouble()))).toFloat()
        return gainsDb[i] + (gainsDb[i + 1] - gainsDb[i]) * t
    }

    /** The preset whose curve equals [gainsDb] (±0.25 dB), or null ("Custom"). */
    fun match(gainsDb: List<Float>, bassBoost: Int): Preset? = ALL.firstOrNull { p ->
        p.gainsDb.size == gainsDb.size && p.gainsDb.indices.all { abs(p.gainsDb[it] - gainsDb[it]) <= 0.25f } && abs(p.bassBoost - bassBoost) <= 20
    }

    fun encode(gainsDb: List<Float>): String = gainsDb.joinToString(",") { "%.1f".format(java.util.Locale.ROOT, it) }
    fun decode(s: String?): List<Float> = s?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 5 } ?: List(5) { 0f }
}
