package ir.musictag.desktop

import ir.musictag.core.Tagger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Scripted end-to-end run for CI / Linux (Xvfb): MTF_SELFTEST_DIR = a folder of test songs, MTF_SELFTEST_OUT = where
 * the report and screenshots go. Loads the folder, does offline fixes (site-ad cleaning, tag edit + marker, synced
 * lyrics with the 1.40 rules), plays audio (MTF_AUDIO_SINK=null for a null sink), captures the window, then exits.
 * Not used by the normal app.
 */
object SelfTest {
    val dir: File? get() = System.getenv("MTF_SELFTEST_DIR")?.let { File(it) }
    val out: File get() = File(System.getenv("MTF_SELFTEST_OUT") ?: "selftest-out")
    val enabled get() = dir != null

    private val lines = ArrayList<String>()
    private var failures = 0

    private fun check(name: String, ok: Boolean, detail: String = "") {
        val l = (if (ok) "PASS " else "FAIL ") + name + (if (detail.isNotBlank()) " — $detail" else "")
        println("[selftest] $l")
        lines.add(l)
        if (!ok) failures++
    }

    private suspend fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { if (cond()) return true; delay(100) }
        return cond()
    }

    private fun shot(window: java.awt.Window, name: String) {
        runCatching {
            out.mkdirs()
            val r = window.bounds
            val img = java.awt.Robot().createScreenCapture(java.awt.Rectangle(r.x, r.y, r.width, r.height))
            javax.imageio.ImageIO.write(img, "png", File(out, "$name.png"))
            check("screenshot $name", true, "${img.width}x${img.height}")
        }.onFailure { check("screenshot $name", false, it.toString()) }
    }

    suspend fun run(model: AppModel, window: java.awt.Window) {
        val root = dir ?: return
        try {
            delay(1500)
            model.addFolder(root)
            check("library loaded", waitFor(30_000) { !model.loading && model.songs.isNotEmpty() }, "${model.songs.size} songs")
            waitFor(10_000) { !model.playlists.loading }
            check("playlists read", model.playlists.lists.isNotEmpty(), model.playlists.lists.joinToString { "${it.name}:${it.songIds.count { id -> id != null }}/${it.entries.size}" })

            // 1. Site ads removed (offline Fix step of 1.48).
            val ad = model.songs.firstOrNull { it.current.title.orEmpty().contains("PapilMusic", true) }
            if (ad != null) {
                model.cleanAds(listOf(ad))
                val ok = waitFor(15_000) { !ad.current.title.orEmpty().contains("PapilMusic", true) }
                check("ad stripper cleaned title", ok, ad.current.title.orEmpty())
            } else check("ad test file present", false)

            // 2. Manual tag fix + marker -> "Already fixed".
            val target = model.songs.firstOrNull { it.displayName.contains("Midnight", true) } ?: model.songs.first()
            val fields = model.loadTags(target)
            var saved = false
            model.saveTags(target, fields.copy(title = "Midnight Drive", artist = "Neon Lights", album = "City Nights", year = "2026", genre = "Synthwave")) { saved = it }
            check("tags written", waitFor(15_000) { saved } && target.fixed, "marker=${target.marker?.format()}")

            // 3. Synced lyrics with a Persian translation (1.40 rules: mp3 USLT plain + SYLT with FF FE 00 00).
            val lrc = buildString {
                val lyr = listOf(
                    "City lights are calling me" to "چراغ‌های شهر صدام می‌کنن",
                    "Driving through the midnight sea" to "توی دریای نیمه‌شب رانندگی می‌کنم",
                    "Every road leads back to you" to "هر جاده‌ای به تو برمی‌گرده",
                    "Neon skies in shades of blue" to "آسمون نئونی با سایه‌های آبی",
                    "Hold on, the night is young" to "صبر کن، شب تازه شروع شده",
                    "Turn it up, our song is on" to "صداشو زیاد کن، آهنگ ما داره پخش می‌شه",
                    "We don't need to say a word" to "لازم نیست حرفی بزنیم",
                    "Just the radio and the road" to "فقط رادیو و جاده",
                )
                append("[tr:fa]\n")
                lyr.forEachIndexed { i, (en, fa) ->
                    val ms = 1500 + i * 4000
                    append("[%02d:%02d.%02d]%s\n".format(ms / 60000, ms / 1000 % 60, ms % 1000 / 10, en))
                    append(fa).append('\n')
                }
            }
            var lyOk = false
            model.writeLyrics(target, lrc, S.lyricsSaved) { lyOk = it }
            waitFor(15_000) { lyOk }
            val st = withContext(Dispatchers.IO) { Tagger.readLyricsState(target.file) }
            if (target.ext == "mp3") {
                check("mp3 lyrics: SYLT + plain USLT", lyOk && st.hasSylt && !st.fieldIsLrc, "sylt=${st.hasSylt} fieldIsLrc=${st.fieldIsLrc}")
                val bytes = target.file.readBytes()
                val i = String(bytes, Charsets.ISO_8859_1).indexOf("SYLT")
                val desc = if (i >= 0) bytes.copyOfRange(i + 10 + 6, i + 10 + 10).joinToString(" ") { "%02X".format(it) } else "-"
                check("SYLT description has UTF-16 BOM FF FE 00 00", desc == "FF FE 00 00", desc)
            }
            val flac = model.songs.firstOrNull { it.ext == "flac" }
            if (flac != null) {
                var ok = false
                model.lyricsBusy = false
                model.writeLyrics(flac, "[00:01.00]Sunrise line one\n[00:04.00]Sunrise line two", S.lyricsSaved) { ok = it }
                waitFor(15_000) { ok }
                val fs = withContext(Dispatchers.IO) { Tagger.readLyricsState(flac.file) }
                check("flac lyrics: LRC in the lyrics field", fs.fieldIsLrc, fs.fieldText.orEmpty().take(30))
            }

            // 4. Playback on the null sink, EQ on, seek.
            model.player.setEq(true, listOf(4f, 2f, 0f, 2f, 3f), 250)
            model.player.playSongs(model.songs.toList(), target)
            delay(3500)
            val pos = model.player.positionMs
            check("audio plays (${model.player.audio.sinkName} sink)", model.player.playing && pos in 2000..6000, "position=${pos}ms")
            model.player.seek(9_000)
            delay(1200)
            check("seek", model.player.positionMs in 9_000..12_000, "position=${model.player.positionMs}ms")
            model.player.nudgeOffset(500); model.player.nudgeOffset(500)
            check("lyrics offset ±0.5 s steps", model.player.offsetMs == 1000, "offset=${model.player.offsetMs}")
            val before = target.id
            model.player.next(); delay(500)
            check("offset resets on track change", model.player.offsetMs == 0 && model.player.current?.id != before)
            model.player.playSongs(model.songs.toList(), target); model.player.seek(9_000)

            // 5. Screenshots (English), then Persian / RTL.
            model.updateTheme(ThemeMode.AMOLED)
            model.section = Section.LIBRARY; model.focused = target; model.detailTab = 0
            delay(2500); shot(window, "library")
            model.section = Section.PLAYER; model.playerTab = 0
            delay(3000); shot(window, "nowplaying")
            model.section = Section.SETTINGS
            delay(1500); shot(window, "settings")
            model.section = Section.PLAYLISTS
            delay(1500); shot(window, "playlists")
            model.updateLanguage(Lang.FA)
            model.section = Section.LIBRARY; model.detailTab = 2
            delay(2500); shot(window, "library-fa")
            model.section = Section.PLAYER
            delay(2500); shot(window, "nowplaying-fa")
            model.updateLanguage(Lang.EN)
            model.updateTheme(ThemeMode.LIGHT)
            model.section = Section.LIBRARY; model.detailTab = 1
            delay(2000); shot(window, "library-light")
            model.updateTheme(ThemeMode.AMOLED)
            model.player.stop()
            check("crash log not written during run", CrashLog.lastCrash() == null)
        } catch (e: Throwable) {
            check("selftest crashed", false, e.stackTraceToString())
        } finally {
            out.mkdirs()
            File(out, "report.txt").writeText(lines.joinToString("\n") + "\n" + (if (failures == 0) "ALL PASSED" else "FAILURES: $failures") + "\n")
            println("[selftest] done, failures=$failures")
            model.dispose()
            kotlin.system.exitProcess(if (failures == 0) 0 else 2)
        }
    }
}
