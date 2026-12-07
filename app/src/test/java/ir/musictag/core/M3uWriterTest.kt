package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uWriterTest {
    @Test fun relative() {
        assertEquals("../A/x.mp3", M3uWriter.relativePath("/storage/emulated/0/Music/A/x.mp3", "/storage/emulated/0/Music/Playlists"))
        assertEquals("x.mp3", M3uWriter.relativePath("/storage/emulated/0/Music/x.mp3", "/storage/emulated/0/Music"))
        assertEquals("sub/x.mp3", M3uWriter.relativePath("/storage/emulated/0/Music/sub/x.mp3", "/storage/emulated/0/Music/"))
        assertEquals("../../Download/y.mp3", M3uWriter.relativePath("/storage/emulated/0/Download/y.mp3", "/storage/emulated/0/Music/Playlists"))
    }

    @Test fun absoluteAcrossVolumes() {
        assertEquals("/storage/1234-ABCD/Music/x.mp3", M3uWriter.relativePath("/storage/1234-ABCD/Music/x.mp3", "/storage/emulated/0/Music"))
        assertEquals("/storage/emulated/0/Music/x.mp3", M3uWriter.relativePath("/storage/emulated/0/Music/x.mp3", null))
        assertEquals("/storage/emulated/0/Music/x.mp3", M3uWriter.relativePath("/storage/emulated/0/Music/x.mp3", "/storage/emulated/10/Music"))
    }

    @Test fun writesUtf8Extended() {
        val text = M3uWriter.write(listOf(
            M3uWriter.Item("/storage/emulated/0/Music/ابی - گل یخ.mp3", "گل یخ", "ابی", 241),
            M3uWriter.Item("/storage/emulated/0/Music/x.mp3", null, null, null),
        ), "/storage/emulated/0/Music/Playlists")
        assertEquals("#EXTM3U\n#EXTINF:241,ابی - گل یخ\n../ابی - گل یخ.mp3\n../x.mp3\n", text)
        val bytes = M3uWriter.bytes(listOf(M3uWriter.Item("/a/ب.mp3", "ب")), null)
        assertEquals(text.length > 0, true)
        assertTrue(String(bytes, Charsets.UTF_8).contains("ب.mp3"))
        assertTrue(bytes[0] == '#'.code.toByte()) // no BOM
    }

    @Test fun roundTripThroughParser() {
        val dir = "/storage/emulated/0/Music/Playlists"
        val items = listOf(M3uWriter.Item("/storage/emulated/0/Music/A/1.mp3", "One", "X", 100), M3uWriter.Item("/storage/emulated/0/Music/2.mp3", "Two", "Y", 200))
        val parsed = Playlists.parse(M3uWriter.bytes(items, dir), "list.m3u8", dir)
        assertEquals(2, parsed.size)
        assertTrue(parsed[0].candidates.any { it.endsWith("Music/A/1.mp3") })
        assertTrue(parsed[1].candidates.any { it.endsWith("Music/2.mp3") })
    }

    @Test fun fileNames() {
        assertEquals("My list.m3u8", M3uWriter.fileNameFor("My list"))
        assertEquals("a_b.m3u8", M3uWriter.fileNameFor("a/b"))
        assertEquals("Playlist.m3u8", M3uWriter.fileNameFor("  "))
        assertEquals("شب.m3u8", M3uWriter.fileNameFor("شب"))
        assertEquals("x.m3u", M3uWriter.fileNameFor("x.m3u"))
    }

    @Test fun move() {
        assertEquals(listOf(2, 3, 1), M3uWriter.move(listOf(1, 2, 3), 0, 2))
        assertEquals(listOf(3, 1, 2), M3uWriter.move(listOf(1, 2, 3), 2, 0))
        assertEquals(listOf(1, 2, 3), M3uWriter.move(listOf(1, 2, 3), 5, 0))
    }
}
