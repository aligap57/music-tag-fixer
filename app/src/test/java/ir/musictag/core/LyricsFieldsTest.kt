package ir.musictag.core

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.mp3.MP3File
import org.jaudiotagger.tag.id3.ID3v23Frame
import org.jaudiotagger.tag.id3.framebody.FrameBodySYLT
import org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 1.40: plain lyrics fields never carry LRC timestamps; SYLT is written to the ID3 spec. */
class LyricsFieldsTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI())
    private fun fresh(): File = File.createTempFile("lyf", ".mp3").also { res("untagged_preview.mp3").copyTo(it, overwrite = true); it.deleteOnExit() }

    private val lrc = "[ar:Ebi]\n[ti:Shab Geryeh]\n[length:04:10]\n[00:22.23] On a long and lonesome highway\n[00:25.10] east of Omaha\n[00:31.00]<00:31.00> word <00:31.50>stamps"

    @Test fun plainForFieldStripsEverything() {
        assertEquals("On a long and lonesome highway\neast of Omaha\nword stamps", Lyrics.plainForField(lrc))
        assertTrue(Lyrics.hasTimestamps("[00:22.23] x"))
        assertTrue(Lyrics.hasTimestamps("[ar:Ebi]\nplain"))
        assertTrue(Lyrics.hasTimestamps("a <00:01.20>b"))
        assertFalse(Lyrics.hasTimestamps("[Chorus]\nla la\n\n[Verse 2]"))
        // Plain text stays as it is, stanza breaks included.
        assertEquals("line 1\n\nline 2", Lyrics.plainForField("line 1\r\n\r\nline 2\n"))
        assertEquals("خط اول\nخط دوم", Lyrics.plainForField("[00:01.50] خط اول\n[00:04.20][00:09.00] خط دوم"))
    }

    /** Raw ID3v2.3 frame body by id (first one). */
    private fun rawFrame(f: File, id: String): ByteArray? {
        val d = f.readBytes()
        assertEquals("ID3", String(d, 0, 3, Charsets.ISO_8859_1))
        val size = (0 until 4).fold(0) { a, i -> (a shl 7) or (d[6 + i].toInt() and 0x7F) }
        var p = 10
        while (p + 10 <= 10 + size) {
            val fid = String(d, p, 4, Charsets.ISO_8859_1)
            if (d[p].toInt() == 0) break
            val fs = ((d[p + 4].toInt() and 0xFF) shl 24) or ((d[p + 5].toInt() and 0xFF) shl 16) or ((d[p + 6].toInt() and 0xFF) shl 8) or (d[p + 7].toInt() and 0xFF)
            if (fid == id) return d.copyOfRange(p + 10, p + 10 + fs)
            p += 10 + fs
        }
        return null
    }

    private fun hex(b: ByteArray) = b.joinToString(" ") { "%02x".format(it) }

    @Test fun syltIsSpecCorrect() {
        val f = fresh()
        Tagger.write(f, TrackInfo(title = "Highway", artist = "X", syncedLyrics = "[00:01.50] Hi\n[00:04.20] Yo", source = "shazam"),
            Tagger.Options(writeLyrics = true, lrcInLyricsField = true))
        val body = rawFrame(f, "SYLT")!!
        // encoding 1, "eng", format 2 (ms), type 1 (lyrics), description = BOM + 00 00
        assertEquals("01 65 6e 67 02 01 ff fe 00 00", hex(body.copyOfRange(0, 10)))
        // entry 1: BOM "Hi" 00 00 + 1500 ms; entry 2: BOM "Yo" 00 00 + 4200 ms
        assertEquals("ff fe 48 00 69 00 00 00 00 00 05 dc ff fe 59 00 6f 00 00 00 00 00 10 68", hex(body.copyOfRange(10, body.size)))
        // USLT stays plain even though "LRC in the lyrics field" was on (that option is only for m4a / flac now).
        val st = Tagger.readLyricsState(f)
        assertEquals("Hi\nYo", st.fieldText)
        assertTrue(st.hasSylt)
        assertEquals("[00:01.50] Hi\n[00:04.20] Yo", st.syltLrc)
        val uslt = rawFrame(f, "USLT")!!
        assertFalse(String(uslt, Charsets.UTF_16LE).contains("[00:"))
        f.copyTo(File(System.getProperty("java.io.tmpdir"), "mtf-sylt-check.mp3"), overwrite = true)
    }

    @Test fun syltOffKeepsOnlyPlainAndDropsOldSylt() {
        val f = fresh()
        val info = TrackInfo(title = "Highway", artist = "X", syncedLyrics = "[00:01.50] Hi\n[00:04.20] Yo", source = "shazam")
        Tagger.write(f, info, Tagger.Options(writeLyrics = true))
        assertTrue(Tagger.readLyricsState(f).hasSylt)
        Tagger.write(f, info, Tagger.Options(writeLyrics = true, writeSylt = false))
        val st = Tagger.readLyricsState(f)
        assertFalse(st.hasSylt)
        assertEquals("Hi\nYo", st.fieldText)
    }

    @Test fun editorSaveWritesPlainUslt() {
        val f = fresh()
        Tagger.writeLyricsOnly(f, lrc, lrcInLyricsField = true)
        val st = Tagger.readLyricsState(f)
        assertFalse(Lyrics.hasTimestamps(st.fieldText!!))
        assertTrue(st.hasSylt)
        Tagger.writeLyricsOnly(f, lrc, writeSylt = false)
        assertFalse(Tagger.readLyricsState(f).hasSylt)
    }

    /** A song fixed by an older version: LRC in USLT and an old-style SYLT (description without BOM). */
    private fun oldStyle(withSylt: Boolean): File {
        val f = fresh()
        Tagger.write(f, TrackInfo(title = "Highway", artist = "X", source = "shazam"), Tagger.Options(writeLyrics = false))
        val audio = AudioFileIO.read(f) as MP3File
        val tag = audio.iD3v2Tag
        tag.setFrame(ID3v23Frame("USLT").apply { body = FrameBodyUSLT(1.toByte(), "eng", "", "[00:01.50] Hi\n[00:04.20] Yo") })
        if (withSylt) tag.setFrame(ID3v23Frame("SYLT").apply { body = FrameBodySYLT(1, "eng", 2, 1, "", byteArrayOf(0) + Lyrics.syltBytes(listOf(1500 to "Hi", 4200 to "Yo"))) })
        audio.save()
        return f
    }

    @Test fun cleanMovesLrcOutOfUslt() {
        val f = oldStyle(withSylt = true)
        assertEquals("01 65 6e 67 02 01 00 00 ff fe", hex(rawFrame(f, "SYLT")!!.copyOfRange(0, 10)))
        val before = Tagger.read(f)
        assertEquals(Tagger.CleanResult.CHANGED, Tagger.cleanLyrics(f, keepSylt = true, lrcInFieldNonMp3 = false, dryRun = true))
        assertTrue(Lyrics.hasTimestamps(Tagger.readLyricsState(f).fieldText!!)) // dry run changed nothing
        assertEquals(Tagger.CleanResult.CHANGED, Tagger.cleanLyrics(f, keepSylt = true, lrcInFieldNonMp3 = false))
        val st = Tagger.readLyricsState(f)
        assertEquals("Hi\nYo", st.fieldText)
        assertEquals("[00:01.50] Hi\n[00:04.20] Yo", st.syltLrc)
        assertEquals("01 65 6e 67 02 01 ff fe 00 00 ff fe", hex(rawFrame(f, "SYLT")!!.copyOfRange(0, 12)))
        val after = Tagger.read(f)
        assertEquals(before.title, after.title); assertEquals(before.artist, after.artist)
        assertEquals(Tagger.CleanResult.ALREADY_CLEAN, Tagger.cleanLyrics(f, keepSylt = true, lrcInFieldNonMp3 = false))
    }

    @Test fun cleanCreatesSyltFromUsltLrcWhenMissing() {
        val f = oldStyle(withSylt = false)
        assertEquals(Tagger.CleanResult.CHANGED, Tagger.cleanLyrics(f, keepSylt = true, lrcInFieldNonMp3 = false))
        val st = Tagger.readLyricsState(f)
        assertEquals("Hi\nYo", st.fieldText)
        assertEquals("[00:01.50] Hi\n[00:04.20] Yo", st.syltLrc)
    }

    @Test fun cleanWithSyltOffRemovesSylt() {
        val f = oldStyle(withSylt = true)
        assertEquals(Tagger.CleanResult.CHANGED, Tagger.cleanLyrics(f, keepSylt = false, lrcInFieldNonMp3 = false))
        val st = Tagger.readLyricsState(f)
        assertEquals("Hi\nYo", st.fieldText)
        assertFalse(st.hasSylt)
        assertEquals(Tagger.CleanResult.ALREADY_CLEAN, Tagger.cleanLyrics(f, keepSylt = false, lrcInFieldNonMp3 = false))
    }

    @Test fun cleanLeavesSongsWithoutLyrics() {
        val f = fresh()
        Tagger.write(f, TrackInfo(title = "A", artist = "B", source = "shazam"), Tagger.Options(writeLyrics = false))
        assertEquals(Tagger.CleanResult.NO_LYRICS, Tagger.cleanLyrics(f, keepSylt = true, lrcInFieldNonMp3 = false))
    }

    @Test fun parsesNewAndOldSyltBodies() {
        val lines = listOf(1500 to "سلام", 4200 to "Yo")
        val body = Tagger.syltBody("per", lines)
        assertEquals(lines, Lyrics.parseSylt(body.lyrics, 1))
        assertEquals(lines, Lyrics.parseSylt(byteArrayOf(0) + Lyrics.syltBytes(lines), 1))
    }
}
