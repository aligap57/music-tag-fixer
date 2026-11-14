package ir.musictag.core

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class LyricsEditorTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI())

    @Test fun lrcDetection() {
        assertTrue(Lyrics.isLrc("[00:12.34] Hello\n[00:15.00] World"))
        assertTrue(Lyrics.isLrc("[ar:Ebi]\n[ti:Asal]\n[00:49.71] میام از شهر عشق\n[00:58.02] پر از تکرار\n\n[01:02]"))
        assertTrue(Lyrics.isLrc("[1:02.5][1:10.00]Again\n[01:20.123] x"))
        assertFalse(Lyrics.isLrc("Hello\nWorld"))
        assertFalse(Lyrics.isLrc("[Chorus]\nla la\n[Verse 2]\nfoo"))
        assertFalse(Lyrics.isLrc("[00:12.34] only one timestamp\nand\nmany\nplain\nlines"))
    }

    @Test fun editorParsing() {
        val (plain, lrc) = Lyrics.fromEditor("[ar:Ebi]\r\n[00:49.71] میام از شهر عشق\r\n[00:58.02] پر از تکرار\r\n")!!
        assertEquals("میام از شهر عشق\nپر از تکرار", plain)
        assertNotNull(lrc)
        assertEquals(listOf(49710 to "میام از شهر عشق", 58020 to "پر از تکرار"), Lyrics.parseLrc(lrc!!))
        assertEquals("line 1\nline 2" to null, Lyrics.fromEditor("  line 1\nline 2  \n"))
        assertNull(Lyrics.fromEditor("   \n  "))
    }

    @Test fun languageDetection() {
        assertEquals("per", Lyrics.languageOf("میام از شهر عشق و کوله بار من غزل"))
        assertEquals("per", Lyrics.languageOf("یا حبیبی عسل"))           // Arabic script
        assertEquals("eng", Lyrics.languageOf("I will survive"))
        assertEquals("per", Lyrics.languageOf("عشق من، love"))            // mostly Persian letters
        assertEquals("eng", Lyrics.languageOf("Hello my love, دل"))      // mostly Latin
        assertEquals("eng", Lyrics.languageOf("1234"))
    }

    private fun roundTrip(ext: String, src: File) {
        val f = File.createTempFile("lyred", ".$ext"); src.copyTo(f, overwrite = true)
        val marker = FixMarker.now("1.13", FixMarker.TYPE_TAG, "shazam")
        Tagger.write(f, TrackInfo(title = "عسل", artist = "ابی", album = "Asal", year = "1999"), Tagger.Options(writeLyrics = false, marker = marker))
        val before = Tagger.read(f)
        // LRC paste: plain without timestamps (+ SYLT for mp3).
        Tagger.writeLyricsOnly(f, "[00:01.50] خط اول\n[00:04.20] خط دوم")
        var back = Tagger.read(f)
        assertEquals("خط اول\nخط دوم", back.lyrics?.replace("\r\n", "\n"))
        if (ext == "mp3") assertEquals(1, back.syltLines) // one SYLT frame
        assertEquals("خط اول\nخط دوم", Tagger.readLyrics(f)?.replace("\r\n", "\n"))
        // Other tags and the marker untouched.
        assertEquals(before.title, back.title); assertEquals(before.artist, back.artist)
        assertEquals(before.album, back.album); assertEquals(before.year, back.year)
        assertEquals(marker.format(), Tagger.readMarker(f)?.format())
        // Plain save replaces the text and drops the old SYLT.
        Tagger.writeLyricsOnly(f, "Hello\nWorld")
        back = Tagger.read(f)
        assertEquals("Hello\nWorld", back.lyrics?.replace("\r\n", "\n"))
        if (ext == "mp3") assertEquals(0, back.syltLines)
        // Clear + save removes lyrics.
        Tagger.writeLyricsOnly(f, "")
        assertNull(Tagger.readLyrics(f))
        assertEquals(before.title, Tagger.read(f).title)
    }

    @Test fun mp3RoundTrip() = roundTrip("mp3", res("untagged_preview.mp3"))

    @Test fun flacAndM4aRoundTrip() {
        assumeTrue("ffmpeg needed", File("/usr/bin/ffmpeg").exists())
        for (ext in listOf("flac", "m4a")) {
            val f = File.createTempFile("conv", ".$ext")
            val p = ProcessBuilder("ffmpeg", "-v", "error", "-y", "-t", "6", "-i", res("untagged_preview.mp3").path,
                "-map_metadata", "-1", "-vn", f.path).inheritIO().start()
            assertEquals(0, p.waitFor())
            roundTrip(ext, f)
        }
    }
}
