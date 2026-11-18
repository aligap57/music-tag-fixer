package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

/** 1.41 Player screen: .m3u / .m3u8 only, play order, total duration, SAF folder paths. */
class M3uPlayerTest {
    private val base = "/storage/emulated/0/Music/Playlists"
    private val songs = listOf(
        Playlists.SongRef(1, "/storage/emulated/0/Music/Ebi/Khalij.mp3", "Khalij.mp3", 1, 250_000),
        Playlists.SongRef(2, "/storage/emulated/0/Music/دریا.flac", "دریا.flac", 1, 200_500),
        Playlists.SongRef(3, "/storage/emulated/0/Download/x y.m4a", "x y.m4a", 1, 61_000),
        Playlists.SongRef(4, "/storage/1234-ABCD/Music/sd.mp3", "sd.mp3", 1, 100_000),
    )

    private fun resolve(text: String, name: String = "p.m3u", cs: Charset = Charsets.UTF_8) =
        Playlists.resolve(Playlists.parse(text.toByteArray(cs), name, base), songs)

    @Test
    fun samsungStyleExportRelativeAndExtinf() {
        // Samsung Music export: #EXTM3U, #EXTINF with "Artist - Title", paths relative to the playlist folder.
        val text = "#EXTM3U\r\n#EXTINF:250,Ebi - Khalij\r\n../Ebi/Khalij.mp3\r\n#EXTINF:200,دریا\r\n../دریا.flac\r\n" +
            "#EXTINF:61,\r\n../../Download/x y.m4a\r\n"
        val m = resolve(text, "Favourites.m3u8")
        assertEquals(listOf(1L, 2L, 3L), m.map { it.songId })
        assertEquals("Ebi - Khalij", m[0].entry.title); assertEquals(250, m[0].entry.durationSec)
        assertNull(m[2].entry.title)
    }

    @Test
    fun windowsSeparatorsAndCp1256() {
        // Persian Windows (CP1256) only has the Arabic yeh: "دريا" in the playlist, "دریا" on the phone.
        val text = "..\\Ebi\\Khalij.mp3\r\n..\\دريا.flac\r\n"
        assertEquals(listOf(1L, 2L), resolve(text, "old.m3u", Charset.forName("windows-1256")).map { it.songId })
        // Absolute Windows path from a PC: matched by file name.
        assertEquals(listOf(2L), resolve("E:\\Music\\دريا.flac\n", "pc.m3u", Charset.forName("windows-1256")).map { it.songId })
    }

    @Test
    fun arabicLetterFolding() {
        assertEquals("دریا کیک", Playlists.fold("دريا كيك"))
        assertEquals("میخواهم", Playlists.fold("می\u200Cخواهم"))
        assertEquals("abc", Playlists.fold("abc"))
    }

    @Test
    fun absoluteSdCardAndAliases() {
        val text = "/sdcard/Music/Ebi/Khalij.mp3\n/storage/1234-ABCD/Music/sd.mp3\nfile:///storage/emulated/0/Download/x%20y.m4a\n"
        assertEquals(listOf(1L, 4L, 3L), resolve(text).map { it.songId })
    }

    @Test
    fun playOrderDropsMissingAndDuplicatesAndSumsDuration() {
        val m = resolve("../Ebi/Khalij.mp3\nmissing.mp3\n../دریا.flac\n../Ebi/Khalij.mp3\nhttp://radio/x\n")
        val ids = Playlists.playOrder(m)
        assertEquals(listOf(1L, 2L), ids)
        val dur = songs.associate { it.id to it.durationMs }
        assertEquals(450_500L, Playlists.totalDurationMs(ids) { dur[it] })
        assertEquals(0L, Playlists.totalDurationMs(listOf(99L)) { dur[it] })
    }

    @Test
    fun onlyM3uExtensions() {
        assertTrue(Playlists.isM3u("a.m3u")); assertTrue(Playlists.isM3u("B.M3U8"))
        assertFalse(Playlists.isM3u("c.pls")); assertFalse(Playlists.isM3u("d.xspf")); assertFalse(Playlists.isM3u("m3u"))
    }

    @Test
    fun documentIdToPath() {
        assertEquals("/storage/emulated/0/Music/Playlists/a.m3u", Playlists.pathOfDocumentId("primary:Music/Playlists/a.m3u"))
        assertEquals("/storage/1234-ABCD/x.m3u8", Playlists.pathOfDocumentId("1234-ABCD:x.m3u8"))
        assertEquals("/storage/emulated/0", Playlists.pathOfDocumentId("primary:"))
        assertNull(Playlists.pathOfDocumentId("raw"))
    }
}
