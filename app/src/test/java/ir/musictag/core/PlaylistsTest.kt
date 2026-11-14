package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class PlaylistsTest {
    private val base = "/storage/emulated/0/Playlists"
    private val songs = listOf(
        Playlists.SongRef(1, "/storage/emulated/0/Playlists/sub/a.mp3", "a.mp3", 1000, 200_000),
        Playlists.SongRef(2, "/storage/emulated/0/x/b.mp3", "b.mp3", 1000, 180_000),
        Playlists.SongRef(3, "/storage/emulated/0/Music/سلام.mp3", "سلام.mp3", 1000, 240_000),
        Playlists.SongRef(4, "/storage/emulated/0/Download/c.mp3", "c.mp3", 1000, 100_000),
        Playlists.SongRef(5, "/storage/emulated/0/Music/Rock/dup.mp3", "dup.mp3", 1000, 300_000),
        Playlists.SongRef(6, "/storage/emulated/0/Music/Pop/dup.mp3", "dup.mp3", 1000, 215_000),
        Playlists.SongRef(7, "/storage/emulated/0/Music/Ebi & Shadmehr.mp3", "Ebi & Shadmehr.mp3", 1000, 250_000),
    )
    private fun ids(bytes: ByteArray, name: String) = Playlists.resolve(Playlists.parse(bytes, name, base), songs).map { it.songId }

    @Test
    fun m3u8WithBomExtinfRelativeAbsoluteFileUrlStreamAndWindowsPaths() {
        val text = "\uFEFF#EXTM3U\n#EXTINF:200,Artist - A\nsub/a.mp3\n#EXTINF:180 tvg-id=\"x,y\",B\n../x/b.mp3\r\n" +
            "file:///storage/emulated/0/Music/%D8%B3%D9%84%D8%A7%D9%85.mp3\n" +
            "http://radio.example/stream.mp3\n" +
            "C:\\Users\\me\\Music\\c.mp3\n" +
            "/sdcard/Music/Rock/dup.mp3\n" +
            "#EXTINF:215,Dup (pop)\nD:\\old\\dup.mp3\n" +
            "missing/nothing.mp3\n"
        val e = Playlists.parse(text.toByteArray(Charsets.UTF_8), "list.m3u8", base)
        assertEquals(8, e.size)
        assertEquals("Artist - A", e[0].title); assertEquals(200, e[0].durationSec)
        assertEquals("B", e[1].title); assertEquals(180, e[1].durationSec)   // comma inside a quoted attribute
        assertEquals("/storage/emulated/0/Playlists/sub/a.mp3", e[0].candidates[0])
        assertEquals("/storage/emulated/0/x/b.mp3", e[1].candidates[0])
        assertEquals("/storage/emulated/0/Music/سلام.mp3", e[2].candidates[0])
        assertTrue(e[3].isStream)
        assertEquals("c.mp3", e[4].fileName)
        val m = Playlists.resolve(e, songs)
        assertEquals(listOf(1L, 2L, 3L, null, 4L, 5L, 6L, null), m.map { it.songId })
        assertEquals(Playlists.How.PATH, m[5].how)            // /sdcard alias of /storage/emulated/0
        assertEquals(Playlists.How.NAME, m[4].how)            // Windows path -> file name
        assertEquals(Playlists.How.NAME_DURATION, m[6].how)   // two dup.mp3: the one with 215 s
    }

    @Test
    fun legacyEncodingsAndUtf16() {
        val win = "D:\\Music\\سلام.mp3\r\n".toByteArray(Charset.forName("windows-1256"))
        assertEquals(listOf(3L), ids(win, "old.m3u"))
        val u16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "#EXTM3U\r\n../Music/سلام.mp3\r\n".toByteArray(Charsets.UTF_16LE)
        assertEquals(listOf(3L), ids(u16, "u16.m3u"))
        val u16be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "sub/a.mp3\n".toByteArray(Charsets.UTF_16BE)
        assertEquals(listOf(1L), ids(u16be, "be.m3u"))
        // Percent-encoded plain line (some exporters) is tried decoded too.
        assertEquals(listOf(7L), ids("/storage/emulated/0/Music/Ebi%20%26%20Shadmehr.mp3\n".toByteArray(), "enc.m3u"))
    }

    @Test
    fun pls() {
        val text = "[playlist]\nFile2=../x/b.mp3\nTitle2=B\nLength2=180\nFile1=sub/a.mp3\nTitle1=A\nLength1=-1\n" +
            "File3=http://stream.example:8000/\nNumberOfEntries=3\nVersion=2\n"
        val e = Playlists.parse(text.toByteArray(), "r.pls", base)
        assertEquals(listOf("sub/a.mp3", "../x/b.mp3", "http://stream.example:8000/"), e.map { it.raw })
        assertNull(e[0].durationSec); assertEquals(180, e[1].durationSec); assertEquals("B", e[1].title)
        assertEquals(listOf(1L, 2L, null), Playlists.resolve(e, songs).map { it.songId })
    }

    @Test
    fun wplUtf16AndEntities() {
        val xml = "<?wpl version=\"1.0\"?>\r\n<smil><head><title>My</title></head><body><seq>" +
            "<media src=\"..\\Music\\Ebi &amp; Shadmehr.mp3\" tid=\"{1}\"/>" +
            "<media src='sub\\a.mp3'/>" +
            "<media src=\"..\\Music\\&#x633;&#x644;&#x627;&#x645;.mp3\"/>" +
            "</seq></body></smil>"
        assertEquals(listOf(7L, 1L, 3L), ids(xml.toByteArray(Charsets.UTF_8), "w.wpl"))
        // Windows Media Player writes UTF-16 without a BOM.
        assertEquals(listOf(7L, 1L, 3L), ids(xml.toByteArray(Charsets.UTF_16LE), "w16.wpl"))
    }

    @Test
    fun xspf() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <playlist version="1" xmlns="http://xspf.org/ns/0/"><trackList>
              <track><location>file:///storage/emulated/0/Music/%D8%B3%D9%84%D8%A7%D9%85.mp3</location><title>Salam</title><duration>240000</duration></track>
              <track><title>rel</title><location>sub/a.mp3</location></track>
              <track><location>file://localhost/storage/emulated/0/Music/Ebi%20&amp;%20Shadmehr.mp3</location></track>
              <track><location>https://example.com/x.mp3</location></track>
              <track><location>/storage/emulated/0/Music/Pop/dup%20gone.mp3</location></track>
            </trackList></playlist>"""
        val e = Playlists.parse(xml.toByteArray(), "x.xspf", base)
        assertEquals("Salam", e[0].title); assertEquals(240, e[0].durationSec)
        assertEquals(listOf(3L, 1L, 7L, null, null), Playlists.resolve(e, songs).map { it.songId })
        assertTrue(e[3].isStream); assertFalse(e[4].isStream)
        assertEquals("dup gone.mp3", e[4].fileName)
    }

    @Test
    fun decodeAndNormalize() {
        assertEquals("/a/c", Playlists.normalize("/a/b/../c/./"))
        assertEquals("ab", Playlists.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 'a'.code.toByte(), 'b'.code.toByte())))
        assertEquals("100%", Playlists.percentDecode("100%"))
        assertEquals("<a & b>", Playlists.xmlUnescape("&lt;a &amp; b&gt;"))
    }
}
