package ir.musictag.desktop

import ir.musictag.core.Playlists
import ir.musictag.core.Tagger
import ir.musictag.core.TrackInfo
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities

class DesktopRenameTest {
    private lateinit var dir: File
    private lateinit var music: File
    private lateinit var model: AppModel

    @Before fun setup() {
        System.setProperty("mtf.audio.sink", "null")
        dir = Files.createTempDirectory("mtf-desktop-rename").toFile().canonicalFile
        music = File(dir, "music").apply { mkdirs() }
        model = AppModel(SettingsStore(File(dir, "config")))
        model.folders.clear()
        model.folders.add(music.path)
    }

    @After fun cleanup() {
        model.dispose()
        dir.deleteRecursively()
    }

    private fun song(name: String): SongItem {
        val ff = Ffmpeg.path()
        assumeTrue("ffmpeg needed", ff != null)
        val f = File(music, name)
        val p = ProcessBuilder(ff!!, "-v", "error", "-y", "-f", "lavfi", "-i",
            "sine=frequency=440:duration=1:sample_rate=44100", "-metadata", "title=Original", f.path)
            .redirectErrorStream(true).start()
        p.inputStream.readBytes()
        assertEquals(0, p.waitFor())
        return model.readItem(f).also { model.songs.add(it) }
    }

    @Test fun fixRenamesFileAndUpdatesPlaylistsCurrentSongAndQueue() {
        val a = song("one.mp3")
        val b = song("two.mp3")
        val c = song("three.mp3")
        val existing = File(music, "ابی - سوم.mp3").apply { writeText("another file") }
        val external = File(dir, "external").apply { mkdirs() }
        model.settings.playlistFolder = external.path
        val pl = File(music, "mine.m3u8").apply {
            writeText("#EXTM3U\n#EXTINF:1,One\none.mp3\n${b.file.path}\nthree.mp3\n")
        }
        val pl2 = File(external, "other.m3u").apply { writeText("../music/two.mp3\n") }
        val refs = model.songs.map { Playlists.SongRef(it.id, it.file.path, it.displayName, it.sizeBytes, it.durationMs) }
        model.playlists.lists = PlaylistsModel.load(listOf(music, external), refs)

        val player = model.player
        SwingUtilities.invokeAndWait {
            player.queue.clear(); player.queue.addAll(listOf(a, b, c))
            player.index = 0
            player.audio.load(a.file, 1000, 300, false)
            player.shuffle = true
            player.repeat = RepeatMode.ALL
            player.positionMs = 300
        }

        model.writeFix(a, TrackInfo(title = "First", artist = "Artist"))
        model.writeFix(b, TrackInfo(title = "دوم", artist = "ابی"))

        assertEquals(File(music, "Artist - First.mp3"), a.file)
        assertEquals(File(music, "ابی - دوم.mp3"), b.file)
        assertEquals("First", Tagger.readCurrent(a.file).title)
        assertFalse(File(music, "one.mp3").exists())
        assertEquals("#EXTM3U\n#EXTINF:1,One\nArtist - First.mp3\n${b.file.path}\nthree.mp3\n", pl.readText())
        assertEquals("../music/ابی - دوم.mp3\n", pl2.readText())
        assertEquals("Artist - First.mp3", model.playlists.lists.first { it.file == pl }.entries[0].raw)

        model.writeFix(c, TrackInfo(title = "سوم", artist = "ابی"))
        assertEquals(File(music, "ابی - سوم (2).mp3"), c.file)
        assertEquals("another file", existing.readText())

        assertEquals(listOf(a.id, b.id, c.id), player.queue.map { it.id })
        assertTrue(player.queue.all { it.file.exists() })
        assertEquals(a.file, player.audio.file)
        assertEquals(0, player.index)
        assertEquals(300L, player.audio.positionMs())
        assertTrue(player.shuffle)
        assertEquals(RepeatMode.ALL, player.repeat)
    }

    @Test fun settingPersistsAndDisabledRenamingKeepsName() {
        assertTrue(model.renameOnFix)
        val a = song("one.mp3")
        model.renameOnFix = false
        model.saveSettings()
        assertFalse(SettingsStore(model.settings.dir).renameOnFix)
        model.writeFix(a, TrackInfo(title = "Fixed", artist = "Artist"))
        assertEquals("one.mp3", a.file.name)
        assertTrue(File(music, "one.mp3").exists())
        assertEquals("Fixed", Tagger.readCurrent(a.file).title)
    }

    @Test fun failedFixDoesNotRename() {
        val f = File(music, "broken.mp3").apply { writeText("not audio") }
        val item = SongItem(99, f, TrackInfo(), null, null, false)
        val pl = File(music, "list.m3u").apply { writeText("broken.mp3\n") }
        try {
            model.writeFix(item, TrackInfo(title = "Fixed", artist = "Artist"))
            fail("expected write failure")
        } catch (_: Exception) {}
        assertTrue(f.exists())
        assertEquals(f, item.file)
        assertEquals("broken.mp3\n", pl.readText())
    }
    private fun clearTags(item: SongItem) {
        val audio = org.jaudiotagger.audio.AudioFileIO.read(item.file)
        if (audio is org.jaudiotagger.audio.mp3.MP3File) {
            audio.setID3v1Tag(null)
            audio.setID3v2Tag(null)
            audio.save()
        }
    }

    @Test fun renameFromTagsWorksOfflineWithoutChangingTagsOrSetting() = kotlinx.coroutines.runBlocking {
        val a = song("one.mp3")
        val b = song("two.flac")
        val matching = song("Artist - Same.mp3")
        val missing = song("missing.mp3")
        Tagger.write(a.file, TrackInfo(title = "اول", artist = "ابی"))
        Tagger.write(b.file, TrackInfo(title = "Second", artist = "Artist"))
        Tagger.write(matching.file, TrackInfo(title = "Same", artist = "Artist"))
        clearTags(missing)
        val gone = song("gone.mp3")
        gone.file.delete()
        File(music, "Artist - Second.flac").writeText("existing")

        val separate = File(dir, "separate").apply { mkdirs() }
        model.settings.playlistFolder = separate.path
        val pl = File(music, "mine.m3u8").apply { writeText("#EXTM3U\none.mp3\ntwo.flac\nmissing.mp3\n") }
        val pl2 = File(separate, "other.m3u").apply { writeText("../music/one.mp3\n../music/two.flac\n") }
        val player = model.player
        SwingUtilities.invokeAndWait {
            player.queue.clear(); player.queue.addAll(listOf(a, b, matching))
            player.index = 0
            player.audio.load(a.file, 1000, 300, false)
            player.shuffle = true
            player.repeat = RepeatMode.ALL
        }
        model.renameOnFix = false
        val original = a.file.readBytes()
        val previous = java.net.ProxySelector.getDefault()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
            override fun select(uri: java.net.URI?): List<java.net.Proxy> {
                calls.incrementAndGet()
                throw IllegalStateException("offline test")
            }
            override fun connectFailed(uri: java.net.URI?, sa: java.net.SocketAddress?, ioe: java.io.IOException?) {}
        })
        try {
            val progress = ArrayList<Pair<Int, Int>>()
            val list = listOf(a, b, matching, missing, gone)
            val result = model.renameFromTags(list) { d, t -> progress.add(d to t) }
            assertEquals(ir.musictag.core.FileRename.Summary(renamed = 2, alreadyMatching = 1, skipped = 1, failed = 1), result)
            assertEquals(0, calls.get())
            assertEquals(0 to 5, progress.first())
            assertEquals(5 to 5, progress.last())
            assertEquals(File(music, "ابی - اول.mp3"), a.file)
            assertEquals(File(music, "Artist - Second (2).flac"), b.file)
            assertArrayEquals(original, a.file.readBytes())
            assertEquals("existing", File(music, "Artist - Second.flac").readText())
            assertEquals("missing.mp3", missing.file.name)
            assertEquals("#EXTM3U\nابی - اول.mp3\nArtist - Second (2).flac\nmissing.mp3\n", pl.readText())
            assertEquals("../music/ابی - اول.mp3\n../music/Artist - Second (2).flac\n", pl2.readText())
            assertEquals(listOf(a, b, matching), player.queue.toList())
            assertEquals(a.file, player.audio.file)
            assertEquals(0, player.index)
            assertTrue(player.shuffle)
            assertEquals(RepeatMode.ALL, player.repeat)
            assertFalse(model.renameOnFix)

            val fresh = File(separate, "new.m3u8").apply { writeText("../music/ابی - اول.mp3\n") }
            Tagger.write(a.file, TrackInfo(title = "Changed", artist = "Artist"))
            val again = model.renameFromTags(listOf(a, b, matching))
            assertEquals(ir.musictag.core.FileRename.Summary(renamed = 1, alreadyMatching = 2), again)
            assertEquals("../music/Artist - Changed.mp3\n", fresh.readText())
        } finally {
            java.net.ProxySelector.setDefault(previous)
        }
    }
}
