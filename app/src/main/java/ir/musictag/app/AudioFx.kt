package ir.musictag.app

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import androidx.compose.runtime.mutableStateOf
import ir.musictag.core.EqPresets

/**
 * 1.48 equalizer: android.media.audiofx Equalizer + BassBoost on the player's audio session (the ExoPlayer in
 * [PlaybackService], same process). Settings are saved for the app and re-applied to every new session.
 * Some phones (vendor sound effects, Bluetooth offload) refuse or ignore effects; [available] then stays false.
 */
object AudioFx {
    private const val PREFS = "equalizer"
    val enabled = mutableStateOf(false)
    /** Gains in dB on [EqPresets.REFERENCE_HZ] (5 bands). */
    val gainsDb = mutableStateOf(List(5) { 0f })
    /** 0..1000 (BassBoost strength). */
    val bass = mutableStateOf(0)
    val presetId = mutableStateOf<String?>("flat")
    val available = mutableStateOf(false)
    val bassAvailable = mutableStateOf(false)
    val sessionId = mutableStateOf(0)
    /** Device band range in dB, for the sliders. */
    val rangeDb = mutableStateOf(-12f to 12f)

    private var eq: Equalizer? = null
    private var bb: BassBoost? = null
    private var loaded = false
    private var appContext: Context? = null

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        appContext = ctx.applicationContext
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        enabled.value = p.getBoolean("on", false)
        gainsDb.value = EqPresets.decode(p.getString("gains", null))
        bass.value = p.getInt("bass", 0).coerceIn(0, 1000)
        presetId.value = p.getString("preset", "flat")
    }

    private fun save() {
        val ctx = appContext ?: return
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("on", enabled.value).putString("gains", EqPresets.encode(gainsDb.value))
            .putInt("bass", bass.value).putString("preset", presetId.value).apply()
    }

    /** Called by the service whenever ExoPlayer gets an audio session id. */
    fun attach(ctx: Context, session: Int) {
        load(ctx)
        if (session == 0 || session == sessionId.value && eq != null) return
        release()
        sessionId.value = session
        eq = runCatching { Equalizer(100, session) }.getOrNull()
        bb = runCatching { BassBoost(100, session).takeIf { it.strengthSupported } }.getOrNull()
        available.value = eq != null
        bassAvailable.value = bb != null
        eq?.let { e -> runCatching { val r = e.bandLevelRange; rangeDb.value = (r[0] / 100f) to (r[1] / 100f) } }
        apply()
    }

    fun release() {
        runCatching { eq?.release() }; runCatching { bb?.release() }
        eq = null; bb = null
        available.value = false; bassAvailable.value = false
        sessionId.value = 0
    }

    private fun apply() {
        val e = eq
        if (e != null) runCatching {
            val n = e.numberOfBands.toInt()
            val centers = (0 until n).map { e.getCenterFreq(it.toShort()) / 1000 }
            val r = e.bandLevelRange
            val levels = EqPresets.toDeviceLevels(gainsDb.value, centers, r[0].toInt(), r[1].toInt())
            levels.forEachIndexed { i, mb -> e.setBandLevel(i.toShort(), mb.toShort()) }
            e.enabled = enabled.value
        }
        val b = bb
        if (b != null) runCatching {
            b.setStrength(bass.value.toShort())
            b.enabled = enabled.value && bass.value > 0
        }
    }

    fun setEnabled(v: Boolean) { enabled.value = v; apply(); save() }

    fun setGain(band: Int, db: Float) {
        gainsDb.value = gainsDb.value.toMutableList().also { it[band] = db }
        presetId.value = EqPresets.match(gainsDb.value, bass.value)?.id
        apply(); save()
    }

    fun setBass(v: Int) {
        bass.value = v.coerceIn(0, 1000)
        presetId.value = EqPresets.match(gainsDb.value, bass.value)?.id
        apply(); save()
    }

    fun usePreset(p: EqPresets.Preset) {
        gainsDb.value = p.gainsDb; bass.value = p.bassBoost; presetId.value = p.id
        if (!enabled.value) enabled.value = true
        apply(); save()
    }
}
