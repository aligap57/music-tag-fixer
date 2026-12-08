package ir.musictag.app

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import ir.musictag.core.EqCurve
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
    /** 1.53: Cabinet-style chain (Android 9+): pre-EQ bands at the exact gains + a peak limiter, input gain 0 dB. */
    private var dyn: DynamicsProcessing? = null
    private var dynBands = 0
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
        if (Build.VERSION.SDK_INT >= 28) dyn = buildDyn(session)
        if (dyn == null) {
            // Fallback (Android 8 / effect refused): the classic Equalizer; the bass slider is folded into its curve
            // instead of the BassBoost effect.
            eq = runCatching { Equalizer(100, session) }.getOrNull()
            bb = null
        }
        available.value = dyn != null || eq != null
        bassAvailable.value = available.value
        rangeDb.value = -12f to 12f
        apply()
    }

    private fun buildDyn(session: Int): DynamicsProcessing? {
        if (Build.VERSION.SDK_INT < 28) return null
        for (bands in intArrayOf(12, 10, 8, 6, 5)) {
            val d = runCatching {
                val cfg = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                    true, bands, false, 0, false, 0, true,
                ).build()
                val cuts = EqCurve.centers(bands)
                for (ch in 0 until 2) {
                    val pre = cfg.getPreEqByChannelIndex(ch)
                    pre.isEnabled = true
                    for (i in 0 until bands) pre.setBand(i, DynamicsProcessing.EqBand(true, cuts[i], 0f))
                    cfg.setPreEqByChannelIndex(ch, pre)
                    // Peak limiter only: fast attack, -1 dBFS ceiling, no make-up gain. It catches the peaks a boost
                    // creates instead of turning the whole signal down.
                    cfg.setLimiterByChannelIndex(ch, DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f))
                }
                DynamicsProcessing(100, session, cfg).also { it.setInputGainAllChannelsTo(0f) }
            }.getOrNull()
            if (d != null) { dynBands = bands; return d }
        }
        return null
    }

    fun release() {
        runCatching { eq?.release() }; runCatching { bb?.release() }; runCatching { dyn?.release() }
        eq = null; bb = null; dyn = null; dynBands = 0
        available.value = false; bassAvailable.value = false
        sessionId.value = 0
    }

    private fun apply() {
        val d = dyn
        if (d != null && Build.VERSION.SDK_INT >= 28) runCatching {
            val cuts = EqCurve.centers(dynBands)
            for (i in 0 until dynBands) {
                d.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, cuts[i], EqCurve.gainAt(gainsDb.value, bass.value, cuts[i])))
            }
            d.setInputGainAllChannelsTo(EqCurve.preampDb(gainsDb.value, bass.value))
            d.enabled = enabled.value
        }
        val e = eq
        if (e != null) runCatching {
            val n = e.numberOfBands.toInt()
            val r = e.bandLevelRange
            for (i in 0 until n) {
                val hz = e.getCenterFreq(i.toShort()) / 1000f
                val mb = (EqCurve.gainAt(gainsDb.value, bass.value, hz) * 100).toInt().coerceIn(r[0].toInt(), r[1].toInt())
                e.setBandLevel(i.toShort(), mb.toShort())
            }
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
