package ir.musictag.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class FileRenameTest {
    private lateinit var dir: File

    @Before fun setup() { dir = Files.createTempDirectory("mtf-rename").toFile().canonicalFile }
    @After fun cleanup() { dir.deleteRecursively() }

    private fun file(name: String, text: String = "audio"): File =
        File(dir, name).apply { parentFile.mkdirs(); writeText(text) }

    private fun update(text: String, name: String = "list.m3u8", base: String = dir.path,
                       old: String = "${dir.path}/old song.mp3", new: String = "${dir.path}/Artist - New.mp3"): String =
        String(FileRename.updatePlaylist(text.toByteArray(Charsets.UTF_8), name, base, old, new), Charsets.UTF_8)

    @Test fun englishPersianAndMissingTags() {
        assertEquals("Artist - Title.MP3", FileRename.fileName("Artist", "Title", "old.MP3"))
        assertEquals("ابی - سلطان قلب‌ها.mp3", FileRename.fileName("ابی", "سلطان قلب‌ها", "x.mp3"))
        assertEquals("Title.flac", FileRename.fileName(null, "Title", "x.flac"))
        assertEquals("Title.m4a", FileRename.fileName("  ", "Title", "x.m4a"))
        assertEquals("Title.mp3", FileRename.fileName("<unknown>", "Title", "x.mp3"))
        assertNull(FileRename.fileName("Artist", null, "x.mp3"))
        assertNull(FileRename.fileName("Artist", "   ", "x.mp3"))
        assertNull(FileRename.fileName("Artist", ".. /?*", "x.mp3"))
    }

    @Test fun removesIllegalCharactersAndExtraSpaces() {
        assertEquals("A B C D E F G H I J - Song.mp3",
            FileRename.fileName("A/B\\C:D*E?F\"G<H>I|J", "Song", "x.mp3"))
        assertEquals("Artist - Title.mp3", FileRename.fileName(".. Artist  ", " Title . . ", "x.mp3"))
        assertEquals("One Two - Three Four.mp3", FileRename.fileName("One\n\tTwo", "Three\u0000Four", "x.mp3"))
        val n = FileRename.fileName("a/b", "c\\d:e*f?g\"h<i>j|k", "x.mp3")!!
        assertTrue(n.none { it in "/\\:*?\"<>|" || it.code < 32 })
    }

    @Test fun capsLongNamesWithoutSplittingUnicode() {
        for (title in listOf("a".repeat(500), "آهنگ".repeat(200), "🎵".repeat(300))) {
            val n = FileRename.fileName(null, title, "x.mp3")!!
            val base = n.removeSuffix(".mp3")
            assertTrue(base.length <= 180)
            assertTrue(base.toByteArray(Charsets.UTF_8).size <= 200)
            assertFalse(Character.isHighSurrogate(base.last()))
            val c = FileRename.targetName("x.mp3", null, title, listOf("x.mp3", n))!!
            assertTrue(c.endsWith(" (2).mp3"))
            assertTrue(c.removeSuffix(".mp3").length <= 180)
        }
    }

    @Test fun collisionsAndIdenticalNames() {
        assertNull(FileRename.targetName("A - B.mp3", "A", "B", listOf("A - B.mp3", "A - B (2).mp3")))
        assertNull(FileRename.targetName("x.mp3", "A", "", listOf("x.mp3")))
        assertEquals("A - B.mp3", FileRename.targetName("x.mp3", "A", "B", listOf("x.mp3")))
        assertEquals("A - B (2).mp3", FileRename.targetName("x.mp3", "A", "B", listOf("x.mp3", "A - B.mp3")))
        assertEquals("A - B (3).mp3", FileRename.targetName("x.mp3", "A", "B",
            listOf("x.mp3", "a - b.MP3", "A - B (2).mp3")))
        assertNull(FileRename.targetName("A - B (2).mp3", "A", "B", listOf("A - B (2).mp3", "A - B.mp3")))
        assertEquals("A - B.mp3", FileRename.targetName("a - b.mp3", "A", "B", listOf("a - b.mp3")))
    }

    @Test fun renamesFilesWithoutOverwritingAndHandlesCaseOnlyChanges() {
        val a = file("a - b.mp3", "first")
        val other = file("Other.mp3", "other")
        val steps = ArrayList<String>()
        val b = FileRename.perform(a, "A - B.mp3") { from, name ->
            steps.add(name)
            FileRename.moveFile(from, name)
        }
        assertEquals(2, steps.size)
        assertEquals("A - B.mp3", steps.last())
        assertEquals("first", b.readText())
        assertTrue(dir.list()!!.contains("A - B.mp3"))

        try {
            FileRename.moveFile(b, "Other.mp3")
            fail("must not overwrite")
        } catch (_: IOException) {}
        assertEquals("other", other.readText())
        assertEquals("first", b.readText())
    }

    @Test fun failedCaseOnlyRenameRestoresOriginal() {
        val a = file("a.mp3", "first")
        try {
            FileRename.perform(a, "A.mp3") { from, name ->
                if (name == "A.mp3") throw IOException("denied")
                FileRename.moveFile(from, name)
            }
            fail("expected failure")
        } catch (_: IOException) {}
        assertEquals("first", a.readText())
        assertEquals(listOf("a.mp3"), dir.list()!!.toList())
    }

    @Test fun updatesAbsoluteRelativeAndEncodedEntriesPreservingStyle() {
        val old = "${dir.path}/Music/old song.mp3"
        val new = "${dir.path}/Music/ابی - آهنگ جدید.mp3"
        val base = "${dir.path}/Lists"
        val before = "#EXTM3U\r\n" +
            "#EXTINF:123,Old Artist - ${old}\r\n" +
            "$old\r\n" +
            "#EXTINF:123,Song\r\n" +
            "../Music/old song.mp3\r\n" +
            "file://${dir.path}/Music/old%20song.mp3\r\n" +
            "../Music/old%20song.mp3\n" +
            "..\\Music\\old song.mp3\n" +
            "${dir.path}/Other/old song.mp3\n" +
            "https://example.com/old%20song.mp3\n" +
            "content://media/external/audio/media/12\n" +
            "unrelated.mp3"
        val expected = "#EXTM3U\r\n" +
            "#EXTINF:123,Old Artist - ${old}\r\n" +
            "$new\r\n" +
            "#EXTINF:123,Song\r\n" +
            "../Music/ابی - آهنگ جدید.mp3\r\n" +
            "file://${dir.path}/Music/" + FileRename.percentEncode("ابی - آهنگ جدید.mp3") + "\r\n" +
            "../Music/" + FileRename.percentEncode("ابی - آهنگ جدید.mp3") + "\n" +
            "..\\Music\\ابی - آهنگ جدید.mp3\n" +
            "${dir.path}/Other/old song.mp3\n" +
            "https://example.com/old%20song.mp3\n" +
            "content://media/external/audio/media/12\n" +
            "unrelated.mp3"
        assertEquals(expected, update(before, base = base, old = old, new = new))
        assertEquals("./Artist - New.mp3\n", update("./old song.mp3\n"))
    }

    @Test fun matchesCanonicalDirectories() {
        val real = File(dir, "real").apply { mkdirs() }
        val song = File(real, "old.mp3").apply { writeText("a") }
        val link = File(dir, "link")
        Files.createSymbolicLink(link.toPath(), real.toPath())
        val new = File(real, "new.mp3")
        song.renameTo(new)
        assertEquals("${link.path}/new.mp3\n",
            update("${link.path}/old.mp3\n", old = song.path, new = new.path))
        assertEquals("old2.mp3\nAndroid",
            update("old2.mp3\nAndroid", old = song.path, new = new.path))
    }

    @Test fun matchesAndroidStorageAliases() {
        assertEquals("/sdcard/Music/New.mp3",
            update("/sdcard/Music/Old.mp3", base = "/sdcard/Music",
                old = "/storage/emulated/0/Music/Old.mp3", new = "/storage/emulated/0/Music/New.mp3"))
    }

    @Test fun updatesSeveralPlaylistFilesAndLeavesOthersUntouched() {
        val old = file("old song.mp3")
        val one = file("one.m3u", "#EXTM3U\n#EXTINF:10,Song\nold song.mp3\nkeep.mp3\n")
        val two = file("lists/two.m3u8", "#EXTM3U\n${old.path}\n")
        val three = file("three.m3u8", "#EXTM3U\nkeep.mp3\n/${old.name}\n")
        val untouched = three.readBytes()
        three.setLastModified(1_600_000_000_000L)
        val time = three.lastModified()
        val new = FileRename.perform(old, "Artist - New.mp3")
        assertTrue(FileRename.updatePlaylistFile(one, old.path, new.path))
        assertTrue(FileRename.updatePlaylistFile(two, old.path, new.path))
        assertFalse(FileRename.updatePlaylistFile(three, old.path, new.path))
        assertEquals("#EXTM3U\n#EXTINF:10,Song\nArtist - New.mp3\nkeep.mp3\n", one.readText())
        assertEquals("#EXTM3U\n${new.path}\n", two.readText())
        assertArrayEquals(untouched, three.readBytes())
        assertEquals(time, three.lastModified())
        assertFalse(FileRename.updatePlaylistFile(one, old.path, new.path))
    }

    @Test fun supportsOtherFormatsAndPreservesBom() {
        assertEquals("[playlist]\nFile1=Artist - New.mp3\nTitle1=old song.mp3\n",
            update("[playlist]\nFile1=old song.mp3\nTitle1=old song.mp3\n", name = "a.pls"))
        assertEquals("<media src=\"Artist - New.mp3\"/><media src=\"keep.mp3\"/>",
            update("<media src=\"old song.mp3\"/><media src=\"keep.mp3\"/>", name = "a.wpl"))
        assertEquals("<playlist><trackList><track><location>file://${dir.path}/Artist%20-%20New.mp3</location></track></trackList></playlist>",
            update("<playlist><trackList><track><location>file://${dir.path}/old%20song.mp3</location></track></trackList></playlist>", name = "a.xspf"))
        assertEquals("<media src=\"A &amp; B.mp3\"/>",
            update("<media src=\"old song.mp3\"/>", name = "a.wpl", new = "${dir.path}/A & B.mp3"))

        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val data = bom + "old song.mp3\n".toByteArray()
        val out = FileRename.updatePlaylist(data, "a.m3u8", dir.path, "${dir.path}/old song.mp3", "${dir.path}/new.mp3")
        assertArrayEquals(bom + "new.mp3\n".toByteArray(), out)

        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "old song.mp3\r\n".toByteArray(Charsets.UTF_16LE)
        val out16 = FileRename.updatePlaylist(utf16, "a.m3u", dir.path, "${dir.path}/old song.mp3", "${dir.path}/آهنگ.mp3")
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "آهنگ.mp3\r\n".toByteArray(Charsets.UTF_16LE), out16)

        val unrelated = "keep.mp3\n".toByteArray()
        assertSame(unrelated, FileRename.updatePlaylist(unrelated, "a.m3u", dir.path, "${dir.path}/old song.mp3", "${dir.path}/new.mp3"))
    }
}
