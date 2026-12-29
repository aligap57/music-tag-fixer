package ir.musictag.desktop

import ir.musictag.core.ServiceKeys
import ir.musictag.core.ShazamRateLimiter
import java.io.File
import java.util.Properties

class SettingsStore(val dir: File = defaultDir()) {
    companion object {
        fun defaultDir(): File = (System.getProperty("mtf.config.dir") ?: System.getenv("MTF_CONFIG_DIR"))?.let { File(it) } ?: when {
            System.getProperty("os.name").orEmpty().contains("mac", ignoreCase = true) ->
                File(System.getProperty("user.home"), "Library/Application Support/Music Tag Fixer")
            else ->
                File(System.getProperty("user.home"), ".config/music-tag-fixer")
        }
    }
    private val file = File(dir, "settings.properties")
    private val rateFile = File(dir, "shazam_rate.properties")

    private fun props(): Properties = Properties().apply {
        if (file.isFile) file.inputStream().use { load(it) }
    }

    fun saveBatch(edit: Properties.() -> Unit) = save(edit)

    private fun save(edit: Properties.() -> Unit) {
        dir.mkdirs()
        val p = props()
        p.edit()
        file.outputStream().use { p.store(it, "Music Tag Fixer desktop") }
    }

    var writeLyrics: Boolean
        get() = props().getProperty("lyrics", "true").toBoolean()
        set(v) = save { setProperty("lyrics", v.toString()) }

    var lrcInLyricsField: Boolean
        get() = props().getProperty("lrc_in_field", "false").toBoolean()
        set(v) = save { setProperty("lrc_in_field", v.toString()) }

    var renameOnFix: Boolean
        get() = props().getProperty("rename_on_fix", "true").toBoolean()
        set(v) = save { setProperty("rename_on_fix", v.toString()) }

    var fullScanLong: Boolean
        get() = props().getProperty("full_scan_long", "false").toBoolean()
        set(v) = save { setProperty("full_scan_long", v.toString()) }

    var shazamManual: ShazamRateLimiter.Manual?
        get() = if (props().getProperty("shazam_manual", "false") != "true") null
        else manualValues()
        set(v) = save {
            setProperty("shazam_manual", (v != null).toString())
            v?.clamped()?.let {
                setProperty("shazam_manual_burst", it.burst.toString())
                setProperty("shazam_manual_window_ms", it.windowMs.toString())
                setProperty("shazam_manual_gap_ms", it.minGapMs.toString())
            }
        }

    fun manualValues(): ShazamRateLimiter.Manual = ShazamRateLimiter.Manual(
        props().getProperty("shazam_manual_burst", ShazamRateLimiter.DEFAULT_BURST.toString()).toInt(),
        props().getProperty("shazam_manual_window_ms", ShazamRateLimiter.DEFAULT_WINDOW_MS.toString()).toLong(),
        props().getProperty("shazam_manual_gap_ms", ShazamRateLimiter.MIN_GAP_MS.toString()).toLong(),
    ).clamped()

    fun saveManualValues(v: ShazamRateLimiter.Manual) = save {
        val c = v.clamped()
        setProperty("shazam_manual_burst", c.burst.toString())
        setProperty("shazam_manual_window_ms", c.windowMs.toString())
        setProperty("shazam_manual_gap_ms", c.minGapMs.toString())
    }


    private fun str(key: String, def: String): String = props().getProperty(key, def)
    private fun bool(key: String, def: Boolean): Boolean = props().getProperty(key, def.toString()).toBoolean()
    private fun int(key: String, def: Int): Int = props().getProperty(key)?.toIntOrNull() ?: def

    var language: Lang
        get() = if (str("language", "en") == "fa") Lang.FA else Lang.EN
        set(v) = save { setProperty("language", v.code) }

    var theme: ThemeMode
        get() = ThemeMode.fromPref(str("theme", ThemeMode.AMOLED.pref))
        set(v) = save { setProperty("theme", v.pref) }

    var accent: String
        get() = DesktopAccent.normalize(str("accent", DesktopAccent.VIOLET))
        set(v) = save { setProperty("accent", DesktopAccent.normalize(v)) }

    var writeSylt: Boolean
        get() = bool("write_sylt", true)
        set(v) = save { setProperty("write_sylt", v.toString()) }

    var autoTranslate: Boolean
        get() = bool("auto_translate", false)
        set(v) = save { setProperty("auto_translate", v.toString()) }

    var translateLayout: ir.musictag.core.TranslationLayout
        get() = ir.musictag.core.TranslationLayout.fromPref(str("translate_layout", "continuation"))
        set(v) = save { setProperty("translate_layout", v.pref) }

    var stripAds: Boolean
        get() = bool("strip_ads", true)
        set(v) = save { setProperty("strip_ads", v.toString()) }

    var adRules: List<String>
        get() = props().getProperty("ad_rules")?.let { ir.musictag.core.AdStripper.parseRules(it) } ?: ir.musictag.core.AdStripper.DEFAULT_RULES
        set(v) = save { setProperty("ad_rules", v.joinToString("\n")) }

    /** Music folders, one absolute path per entry. */
    var musicFolders: List<String>
        get() = str("music_folders", "").split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = save { setProperty("music_folders", v.distinct().joinToString("\n")) }

    /** Where new playlists are created (empty = the first music folder). */
    var playlistFolder: String
        get() = str("playlist_folder", "")
        set(v) = save { setProperty("playlist_folder", v) }

    var lyricsFontSp: Int
        get() = ir.musictag.core.NowPlayingLayout.clampOriginalSp(int("lyrics_font", ir.musictag.core.NowPlayingLayout.ORIGINAL_SP))
        set(v) = save { setProperty("lyrics_font", v.toString()) }

    var eqEnabled: Boolean
        get() = bool("eq_enabled", false)
        set(v) = save { setProperty("eq_enabled", v.toString()) }

    var eqGains: List<Float>
        get() = ir.musictag.core.EqPresets.decode(props().getProperty("eq_gains"))
        set(v) = save { setProperty("eq_gains", ir.musictag.core.EqPresets.encode(v)) }

    var eqBass: Int
        get() = int("eq_bass", 0).coerceIn(0, 1000)
        set(v) = save { setProperty("eq_bass", v.coerceIn(0, 1000).toString()) }

    var volume: Float
        get() = (props().getProperty("volume")?.toFloatOrNull() ?: 1f).coerceIn(0f, 1f)
        set(v) = save { setProperty("volume", v.coerceIn(0f, 1f).toString()) }

    val rejectedFile: File get() = File(dir, "rejected.json")

    fun keys(): ServiceKeys = ServiceKeys(
        props().getProperty("acoustid", ""),
        props().getProperty("audd", ""),
        props().getProperty("acr_host", ""),
        props().getProperty("acr_key", ""),
        props().getProperty("acr_secret", ""),
    )

    fun saveKeys(k: ServiceKeys) = save {
        setProperty("acoustid", k.acoustIdKey.trim())
        setProperty("audd", k.auddToken.trim())
        setProperty("acr_host", k.acrHost.trim())
        setProperty("acr_key", k.acrAccessKey.trim())
        setProperty("acr_secret", k.acrSecret.trim())
    }

    fun installRateLimiter() {
        if (ShazamRateLimiter.store == null) {
            ShazamRateLimiter.store = object : ShazamRateLimiter.Store {
                override fun load(): ShazamRateLimiter.State? {
                    if (!rateFile.isFile) return null
                    val p = Properties().apply { rateFile.inputStream().use { load(it) } }
                    if (!p.containsKey("window_ms")) return null
                    return ShazamRateLimiter.State(
                        p.getProperty("burst", "5").toInt(),
                        p.getProperty("window_ms", ShazamRateLimiter.DEFAULT_WINDOW_MS.toString()).toLong(),
                        p.getProperty("floor_ms", ShazamRateLimiter.MEASURED_FLOOR_MS.toString()).toLong(),
                        p.getProperty("floor_at", "0").toLong(),
                        p.getProperty("burst_at", "0").toLong(),
                    )
                }
                override fun save(s: ShazamRateLimiter.State) {
                    dir.mkdirs()
                    Properties().apply {
                        setProperty("burst", s.burst.toString())
                        setProperty("window_ms", s.windowMs.toString())
                        setProperty("floor_ms", s.floorWindowMs.toString())
                        setProperty("floor_at", s.floorAtMs.toString())
                        setProperty("burst_at", s.burstAtMs.toString())
                        rateFile.outputStream().use { store(it, "shazam rate") }
                    }
                }
                override fun clear() { rateFile.delete() }
            }
            ShazamRateLimiter.reset(null)
        }
        val m = shazamManual
        if (m != ShazamRateLimiter.manual) ShazamRateLimiter.setManual(m)
    }
}
