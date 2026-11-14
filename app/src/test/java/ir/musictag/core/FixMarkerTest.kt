package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class FixMarkerTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI())

    @Test
    fun formatAndParse() {
        val m = FixMarker("1.6", "2026-11-11", FixMarker.TYPE_TAG, "shazam")
        assertEquals("v=1.6;date=2026-11-11;type=tag;source=shazam", m.format())
        assertEquals(m, FixMarker.parse(m.format()))
        assertEquals(FixMarker("1.6", "2026-11-11", "fullscan", null), FixMarker.parse("v=1.6;date=2026-11-11;type=fullscan"))
        assertNull(FixMarker.parse("")); assertNull(FixMarker.parse("garbage"))
    }

    @Test
    fun mp3MarkerKeepsOtherTxxxAndSurvivesRetagging() {
        val f = File.createTempFile("mark", ".mp3"); res("untagged_preview.mp3").copyTo(f, overwrite = true)
        assertNull(Tagger.readMarker(f))
        // A file that already has another TXXX (ReplayGain), like many real files.
        val audio = org.jaudiotagger.audio.AudioFileIO.read(f) as org.jaudiotagger.audio.mp3.MP3File
        val tag = org.jaudiotagger.tag.id3.ID3v23Tag()
        val rg = org.jaudiotagger.tag.id3.ID3v23Frame("TXXX")
        rg.body = org.jaudiotagger.tag.id3.framebody.FrameBodyTXXX(0.toByte(), "REPLAYGAIN_TRACK_GAIN", "-6.5 dB")
        tag.setField(rg); audio.setID3v2Tag(tag as org.jaudiotagger.tag.id3.AbstractID3v2Tag); audio.save()

        val m = FixMarker("1.6", "2026-11-11", FixMarker.TYPE_TAG, "shazam")
        Tagger.write(f, TrackInfo(title = "I Will Survive", artist = "Gloria Gaynor"), Tagger.Options(marker = m))
        assertEquals(m, Tagger.readMarker(f))
        val descs = Tagger.txxxDescriptions(f)
        println("TXXX: $descs")
        assertTrue(descs.contains("REPLAYGAIN_TRACK_GAIN") && descs.contains(FixMarker.KEY))
        // Fixed again: one marker, updated.
        val m2 = m.copy(version = "1.7", source = "acoustid")
        Tagger.write(f, TrackInfo(title = "I Will Survive", artist = "Gloria Gaynor"), Tagger.Options(marker = m2))
        assertEquals(m2, Tagger.readMarker(f))
        assertEquals(1, Tagger.txxxDescriptions(f).count { it == FixMarker.KEY })
        // Re-tag without marker (e.g. another app via jaudiotagger) keeps it.
        Tagger.write(f, TrackInfo(title = "X", artist = "Y"))
        assertEquals(m2, Tagger.readMarker(f))
        f.delete()
    }

    @Test
    fun fullScanMarkerAndM4aFlac() {
        val f = File.createTempFile("mark", ".mp3"); res("untagged_preview.mp3").copyTo(f, overwrite = true)
        Tagger.write(f, TrackInfo(title = "Mix", artist = "DJ"))
        val segs = listOf(FullScan.Segment(0.0, 60.0, "A", "B", null, 2, 30.0))
        val fs = FixMarker("1.6", "2026-11-11", FixMarker.TYPE_FULLSCAN, "shazam")
        Tagger.writeTracklist(f, FullScan.Result(segs, 2, 2, 0, null, 60.0), marker = fs)
        assertEquals(fs, Tagger.readMarker(f)); assertTrue(Tagger.readMarker(f)!!.isFullScan)
        assertEquals(1, Id3Chapters.read(f).size)
        f.delete()
        assumeTrue(File("/usr/bin/ffmpeg").exists())
        for (ext in listOf("m4a", "flac")) {
            val src = File("/tmp/mark_src.$ext")
            ProcessBuilder("ffmpeg", "-loglevel", "error", "-y", "-i", res("untagged_preview.mp3").path, "-t", "5",
                *(if (ext == "m4a") arrayOf("-c:a", "aac") else arrayOf()), src.path).start().waitFor()
            assertNull(Tagger.readMarker(src))
            val m = FixMarker("1.6", "2026-11-11", FixMarker.TYPE_TAG, "audd")
            Tagger.write(src, TrackInfo(title = "T $ext", artist = "A"), Tagger.Options(marker = m))
            println("$ext marker -> ${Tagger.readMarker(src)}")
            assertEquals(m, Tagger.readMarker(src))
            assertEquals("T $ext", Tagger.read(src).title)
            src.delete()
        }
    }
}
