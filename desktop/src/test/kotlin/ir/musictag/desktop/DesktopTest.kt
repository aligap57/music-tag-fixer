package ir.musictag.desktop

import ir.musictag.core.AdStripper
import ir.musictag.core.Playlists
import ir.musictag.core.Tagger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

private fun tmpDir(name: String): File = Files.createTempDirectory("mtf-$name").toFile()

/** A short tone mp3 / flac made by ffmpeg (tests that need one are skipped without ffmpeg). */
private fun tone(dir: File, name: String, seconds: Int, vararg extra: String): File {
    val ff = Ffmpeg.path()
    assumeTrue("ffmpeg needed", ff != null)
    val out = File(dir, name)
    val cmd = listOf(ff!!, "-v", "error", "-y", "-f", "lavfi", "-i", "sine=frequency=440:duration=$seconds:sample_rate=44100") + extra + out.path
    val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
    p.inputStream.readBytes(); assertEquals(0, p.waitFor())
    return out
}

class EqualizerTest {
    @Test fun peakingBandHitsItsGainAndLeavesFarBandsAlone() {
        val b = Equalizer.Biquad.peaking(44100, 910.0, 1.0, 6.0)
        assertEquals(6.0, b.responseDb(910.0, 44100), 0.05)
        assertTrue(abs(b.responseDb(14000.0, 44100)) < 0.5)
        val shelf = Equalizer.Biquad.lowShelf(44100, 100.0, 9.0)
        assertTrue(shelf.responseDb(30.0, 44100) > 7.0)
        assertTrue(abs(shelf.responseDb(5000.0, 44100)) < 0.3)
    }

    @Test fun flatOrDisabledIsTransparent() {
        val buf = ByteArray(4000) { (it * 37).toByte() }
        val copy = buf.copyOf()
        val eq = Equalizer()
        eq.process(buf, buf.size, 1f)
        assertTrue(buf.contentEquals(copy))
        eq.enabled = true; eq.set(List(5) { 0f }, 0)
        eq.process(buf, buf.size, 1f)
        var maxDiff = 0
        for (i in 0 until buf.size step 2) {
            val a = ((buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)).toShort().toInt()
            val c = ((copy[i].toInt() and 0xFF) or (copy[i + 1].toInt() shl 8)).toShort().toInt()
            maxDiff = maxOf(maxDiff, abs(a - c))
        }
        assertTrue("flat EQ changed samples by $maxDiff", maxDiff <= 2)
    }
}

class AudioPlayerTest {
    @Test fun playsSeeksAndEndsOnTheNullSink() {
        System.setProperty("mtf.audio.sink", "null")
        val f = tone(tmpDir("play"), "t.mp3", 4)
        val player = AudioPlayer { Ffmpeg.path() }
        var ended = false
        player.listener = object : AudioPlayer.Listener {
            override fun onEnded() { ended = true }
            override fun onError(message: String) {}
        }
        try {
            player.load(f, 4000)
            Thread.sleep(1500)
            assertEquals("null", player.sinkName)
            assertTrue("pos=${player.positionMs()}", player.positionMs() in 900..2500)
            player.pause(); val p = player.positionMs(); Thread.sleep(500)
            assertTrue(abs(player.positionMs() - p) < 100)
            player.seek(3000); player.play()
            Thread.sleep(300)
            assertTrue("pos=${player.positionMs()}", player.positionMs() >= 3000)
            val end = System.currentTimeMillis() + 5000
            while (!ended && System.currentTimeMillis() < end) Thread.sleep(50)
            assertTrue("onEnded", ended)
        } finally { player.close() }
    }
}

class PlaylistWriteTest {
    @Test fun writesUtf8RelativeM3u8ThatReadsBack() {
        val dir = tmpDir("pl")
        File(dir, "sub").mkdirs()
        val rows = listOf(
            PlRow(1, null, File(dir, "sub/باران.mp3").path, "باران", 200),
            PlRow(2, null, File(dir, "a b.flac").path, "A B", null),
        )
        val bytes = PlaylistsModel.render(rows, dir)
        val text = String(bytes, Charsets.UTF_8)
        assertTrue(text.startsWith("#EXTM3U"))
        assertTrue(text.contains("sub/باران.mp3"))
        assertFalse(text.contains(dir.absolutePath))
        val f = File(dir, "x.m3u8").apply { writeBytes(bytes) }
        val back = Playlists.parse(f.readBytes(), f.name, dir.absolutePath)
        assertEquals(2, back.size)
        assertEquals(File(dir, "sub/باران.mp3").absolutePath, back[0].candidates.first())
        val views = PlaylistsModel.load(listOf(dir), listOf(Playlists.SongRef(7, File(dir, "a b.flac").absolutePath, "a b.flac", 0, 0)))
        assertEquals(listOf(null, 7L), views.single().songIds)
    }
}

class StringsTest {
    @Test fun everyStringHasEnglishAndPersian() {
        val getters = S::class.java.declaredMethods.filter { it.name.startsWith("get") && it.parameterCount == 0 && it.returnType == String::class.java }
        assertTrue(getters.size > 150)
        fun all(l: Lang): Map<String, String> { I18n.lang = l; return getters.associate { it.name to (it.invoke(S) as String) } }
        val en = all(Lang.EN); val fa = all(Lang.FA)
        I18n.lang = Lang.EN
        val fmt = Regex("%(\\d+\\$)?[sd]")
        for ((k, v) in en) {
            assertTrue("$k EN blank", v.isNotBlank())
            assertTrue("$k FA blank", fa[k]!!.isNotBlank())
            assertEquals("$k placeholders", fmt.findAll(v).count(), fmt.findAll(fa[k]!!).count())
        }
        val persian = fa.values.count { it.any { c -> c in '\u0600'..'\u06FF' } }
        assertTrue("only $persian of ${fa.size} strings are Persian", persian > fa.size * 0.9)
    }
}

class AdRulesTest {
    @Test fun defaultRulesCompileOnTheJvmAndBadOnesAreReported() {
        assertEquals(emptyList<String>(), badRules(AdStripper.DEFAULT_RULES.joinToString("\n")))
        assertEquals(1, badRules("PapilMusic\nre:([unclosed").size)
        val strip = AdStripper(AdStripper.DEFAULT_RULES)
        assertEquals("Shab", strip.clean("Shab [ PapilMusic.ir ]"))
    }
}

class TaggerDesktopTest {
    @Test fun coverRoundTripAndMp3LyricsRules() {
        val dir = tmpDir("tag")
        val mp3 = tone(dir, "s.mp3", 2, "-id3v2_version", "3", "-metadata", "title=s")
        // tiny valid PNG
        val img = java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val png = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
        Tagger.writeCover(mp3, png)
        val got = org.jaudiotagger.audio.AudioFileIO.read(mp3).tag.firstArtwork
        assertNotNull(got); assertTrue(got.binaryData.contentEquals(png))
        Tagger.writeCover(mp3, null)
        assertEquals(null, org.jaudiotagger.audio.AudioFileIO.read(mp3).tag.firstArtwork)

        Tagger.writeLyricsOnly(mp3, "[00:01.00]one\n[00:02.00]two", lrcInLyricsField = false, writeSylt = true)
        val st = Tagger.readLyricsState(mp3)
        assertTrue(st.hasSylt); assertFalse(Regex("\\[\\d").containsMatchIn(st.fieldText.orEmpty()))
        val bytes = mp3.readBytes(); val i = String(bytes, Charsets.ISO_8859_1).indexOf("SYLT")
        assertEquals(listOf(0xFF, 0xFE, 0, 0), (16 until 20).map { bytes[i + it].toInt() and 0xFF })
        Tagger.writeLyricsOnly(mp3, "[00:01.00]one\n[00:02.00]two", lrcInLyricsField = false, writeSylt = false)
        assertFalse(Tagger.readLyricsState(mp3).hasSylt)
    }
}

class ModelTest {
    @Test fun statusUpdateDoesNotRecurse() {
        val cfg = tmpDir("cfg")
        val model = AppModel(SettingsStore(cfg))
        val f = tone(cfg, "x.mp3", 1)
        val item = model.readItem(f)
        model.updateForTest(item, SongStatus.Done)
        javax.swing.SwingUtilities.invokeAndWait { }
        javax.swing.SwingUtilities.invokeAndWait { }
        assertEquals(SongStatus.Done, item.status)
        model.dispose()
    }

    @Test fun settingsRoundTrip() {
        val cfg = tmpDir("cfg2")
        val s = SettingsStore(cfg)
        s.language = Lang.FA; s.theme = ThemeMode.LIGHT; s.writeSylt = false; s.eqGains = listOf(1f, 2f, 3f, 4f, 5f)
        val r = SettingsStore(cfg)
        assertEquals(Lang.FA, r.language); assertEquals(ThemeMode.LIGHT, r.theme); assertFalse(r.writeSylt)
        assertEquals(listOf(1f, 2f, 3f, 4f, 5f), r.eqGains)
    }

    @Test fun crashLogWritesAReport() {
        val d = tmpDir("log")
        System.setProperty("mtf.log.dir", d.path)
        try {
            CrashLog.write(IllegalStateException("boom"))
            val text = CrashLog.lastCrash().orEmpty()
            assertTrue(text.contains("boom")); assertTrue(text.contains("1.2.0"))
        } finally { System.clearProperty("mtf.log.dir") }
    }
}

/** 1.53: raising bass must not lower the rest of the spectrum (old code applied -0.6*maxBoost dB to everything). */
class EqualizerBassTest {
    private fun rms(buf: ByteArray): Double {
        var s = 0.0; var n = 0
        for (i in 0 until buf.size step 2) { val v = ((buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)).toShort().toDouble(); s += v * v; n++ }
        return kotlin.math.sqrt(s / n)
    }
    private fun sine(hz: Double, amp: Double): ByteArray {
        val frames = 44100; val b = ByteArray(frames * 4)
        for (f in 0 until frames) {
            val v = (amp * kotlin.math.sin(2 * Math.PI * hz * f / 44100)).toInt()
            for (ch in 0 until 2) { val o = f * 4 + ch * 2; b[o] = (v and 0xFF).toByte(); b[o + 1] = (v shr 8).toByte() }
        }
        return b
    }

    @Test fun bassBoostKeepsOneKilohertzLevel() {
        val ref = sine(1000.0, 8000.0); val before = rms(ref)
        val eq = Equalizer(44100); eq.enabled = true; eq.set(listOf(8f, 0f, 0f, 0f, 0f), 1000)
        val buf = ref.copyOf(); eq.process(buf, buf.size, 1f)
        val dB = 20 * kotlin.math.log10(rms(buf) / before)
        assertTrue("1 kHz changed by $dB dB", abs(dB) < 0.5)
    }

    @Test fun loudBoostedBassDoesNotHardClip() {
        val eq = Equalizer(44100); eq.enabled = true; eq.set(listOf(12f, 0f, 0f, 0f, 0f), 1000)
        val buf = sine(50.0, 30000.0); eq.process(buf, buf.size, 1f)
        var peak = 0
        for (i in 0 until buf.size step 2) peak = maxOf(peak, abs(((buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)).toShort().toInt()))
        assertTrue("peak $peak", peak < 32767)
    }
}

class DesktopV120Test {
    @Test fun desktopAccentPresetsAndDeepTones() {
        assertEquals(12, DesktopAccent.PRESETS.size)
        assertEquals(DesktopAccent.VIOLET, DesktopAccent.normalize(""))
        assertEquals(DesktopAccent.VIOLET, DesktopAccent.normalize("unknown"))
        assertEquals("blue", DesktopAccent.normalize("blue"))
        assertEquals("custom:#2196F3", DesktopAccent.normalize("custom:#2196F3"))
        assertEquals(0xFF2196F3.toInt(), DesktopAccent.parseHex("#2196F3"))
        assertEquals(0xFF2196F3.toInt(), DesktopAccent.parseHex("2196f3"))
        assertEquals(null, DesktopAccent.parseHex("#12345"))
        assertEquals(null, DesktopAccent.parseHex("zzzzzz"))

        val tones = DesktopAccent.tonesFor(dark = true, saved = "blue")
        assertTrue(tones.deep)
        val baseDark = schemeFor(ThemeMode.AMOLED, systemDark = true)
        val scheme = DesktopAccent.apply(baseDark, dark = true, saved = "teal")
        assertTrue(scheme.primary != baseDark.primary)
        val baseLight = schemeFor(ThemeMode.LIGHT, systemDark = false)
        val lightScheme = DesktopAccent.apply(baseLight, dark = false, saved = DesktopAccent.customValue(0xFFE53935.toInt()))
        assertTrue(lightScheme.primary != baseLight.primary)
    }

    @Test fun navigationBackStackRestoresPreviousScreenAndPlaylist() {
        val dir = Files.createTempDirectory("mtf-nav-test").toFile()
        try {
            val model = AppModel(SettingsStore(File(dir, "s.properties")))
            assertEquals(Section.LIBRARY, model.section)
            assertFalse(model.canGoBack)

            // Library -> Playlists -> select playlist -> Player -> Queue
            model.navigateTo(Section.PLAYLISTS)
            model.selectedPlaylistPath = "/tmp/rock.m3u"
            model.navigateTo(Section.PLAYER, tab = 0)
            assertEquals(Section.PLAYER, model.section)
            assertEquals(0, model.playerTab)
            assertTrue(model.canGoBack)

            // Switch to Queue tab: Back returns to Now Playing first
            model.playerTab = 1
            assertTrue(model.goBack())
            assertEquals(Section.PLAYER, model.section)
            assertEquals(0, model.playerTab)

            // Back from Player returns to Playlists with exact playlist selection preserved
            assertTrue(model.goBack())
            assertEquals(Section.PLAYLISTS, model.section)
            assertEquals("/tmp/rock.m3u", model.selectedPlaylistPath)

            // Back again returns to Library
            assertTrue(model.goBack())
            assertEquals(Section.LIBRARY, model.section)
            assertFalse(model.canGoBack)
        } finally { dir.deleteRecursively() }
    }

    @Test fun settingsStorePersistsAccentAndBatchSave() {
        val dir = Files.createTempDirectory("mtf-accent-test").toFile()
        try {
            val file = File(dir, "settings.properties")
            val s1 = SettingsStore(file)
            assertEquals(DesktopAccent.VIOLET, s1.accent)
            s1.accent = DesktopAccent.customValue(0xFFFF5722.toInt())
            s1.saveBatch { setProperty("lyrics", "false"); setProperty("strip_ads", "true") }
            val s2 = SettingsStore(file)
            assertEquals("custom:#FF5722", s2.accent)
            assertFalse(s2.writeLyrics)
            assertTrue(s2.stripAds)
        } finally { dir.deleteRecursively() }
    }

    @Test fun ffmpegDurationSecReadsHeaderWithoutFullDecode() {
        val bin = Ffmpeg.path() ?: return
        val dir = Files.createTempDirectory("mtf-ff-test").toFile()
        try {
            val wav = File(dir, "tone.wav")
            val p = ProcessBuilder(bin, "-y", "-f", "lavfi", "-i", "sine=frequency=440:duration=2", wav.absolutePath)
                .redirectErrorStream(true).start()
            p.inputStream.readBytes()
            if (p.waitFor() == 0 && wav.exists()) {
                val dur = Ffmpeg.durationSec(wav)
                assertNotNull("Ffmpeg.durationSec returned null", dur)
                assertTrue("Expected ~2.0s, got $dur", dur!! in 1.5..2.5)
            }
        } finally { dir.deleteRecursively() }
    }
}
