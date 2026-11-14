package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Fixtures in resources/legacy were produced by the REAL tagging code of the old releases: classes of
 * dist/MusicTagFixer-1.0.apk and -1.5.apk (dex2jar), Recognizer.enrichAndFetchCover (live iTunes/Deezer/LRCLIB)
 * + Tagger.write, and Tagger.writeTracklist (1.5 full scan) — see tools/legacy/OldRun.java.
 * orig.* are the untouched inputs (ffmpeg: ID3v2.4 + ID3v1 for mp3); other_tool.mp3 = tagged by another tool.
 */
class LegacyTraceTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource("legacy/$name")!!.toURI())
    private fun copy(name: String): File {
        val f = File.createTempFile("lgc", "." + name.substringAfterLast('.')); res(name).copyTo(f, overwrite = true); return f
    }
    private val installed = 1_700_000_000_000L
    private val after = installed + 86_400_000L
    private fun score(name: String, modified: Long = after) = LegacyTrace.analyze(res(name), modified, installed)

    @Test
    fun oldPipelineFilesScoreAboveThreshold() {
        for (v in listOf("1.0", "1.5")) {
            val mp3 = score("legacy_$v.mp3")
            println("legacy_$v.mp3 -> $mp3")
            assertTrue(mp3.probable)
            assertEquals(12, mp3.score)
            assertEquals(setOf(LegacyTrace.Trait.ID3V23_NO_V1, LegacyTrace.Trait.COVER_FRONT, LegacyTrace.Trait.COVER_SIZE,
                LegacyTrace.Trait.USLT, LegacyTrace.Trait.SYLT, LegacyTrace.Trait.FIELDS_ALL, LegacyTrace.Trait.AFTER_INSTALL), mp3.traits)
            for (ext in listOf("m4a", "flac")) {
                val r = score("legacy_$v.$ext"); println("legacy_$v.$ext -> $r")
                assertTrue(r.probable)
                assertEquals(8, r.score)
            }
        }
        val fs = score("legacy_1.5_fullscan.mp3"); println("legacy_1.5_fullscan.mp3 -> $fs")
        assertTrue(fs.probable && fs.fullScan)
    }

    @Test
    fun untouchedAndOtherToolFilesStayBelow() {
        val o = score("orig.mp3"); println("orig.mp3 -> $o")
        assertFalse(o.probable); assertEquals(LegacyTrace.Exclusion.HAS_ID3V1, o.exclusion)
        for (n in listOf("orig.m4a", "orig.flac", "other_tool.mp3")) {
            val r = score(n); println("$n -> $r")
            assertFalse(r.probable); assertNull(r.exclusion)
            assertTrue(r.score < r.threshold)
        }
        // Same old-pipeline file, but its date is before the app was installed: cannot be ours.
        val early = score("legacy_1.5.mp3", modified = installed - 86_400_000L)
        assertFalse(early.probable); assertEquals(LegacyTrace.Exclusion.MODIFIED_BEFORE_INSTALL, early.exclusion)
        // Unknown install time: still probable on the tag traces alone.
        assertTrue(LegacyTrace.analyze(res("legacy_1.5.mp3"), after, 0).probable)
    }

    @Test
    fun confirmWritesOnlyTheMarker() {
        for (n in listOf("legacy_1.0.mp3", "legacy_1.5.m4a", "legacy_1.5.flac", "legacy_1.5_fullscan.mp3")) {
            val f = copy(n)
            val before = Tagger.read(f)
            val chaptersBefore = Id3Chapters.read(f)
            val txxxBefore = Tagger.txxxDescriptions(f)
            val m = FixMarker("1.7", "2026-11-11", FixMarker.TYPE_LEGACY, "trace")
            Tagger.addMarker(f, m)
            assertEquals(m, Tagger.readMarker(f)); assertTrue(Tagger.readMarker(f)!!.isLegacy)
            assertEquals("$n tags changed", before, Tagger.read(f))
            assertEquals(chaptersBefore, Id3Chapters.read(f))
            assertEquals(txxxBefore + (if (n.endsWith("mp3")) listOf(FixMarker.KEY) else emptyList()), Tagger.txxxDescriptions(f))
            if (n.endsWith("mp3")) assertTrue(org.jaudiotagger.audio.AudioFileIO.read(f).let { it is org.jaudiotagger.audio.mp3.MP3File && !it.hasID3v1Tag() })
            // Marked files are skipped by the trace scan (they count as fixed).
            assertEquals(LegacyTrace.Exclusion.HAS_MARKER, LegacyTrace.analyze(f, after, installed).exclusion)
            f.delete()
        }
    }

    @Test
    fun resultCacheFormat() {
        val r = score("legacy_1.5.mp3")
        assertEquals(r, LegacyTrace.Result.parse(r.format()))
        val x = score("orig.mp3")
        assertEquals(x, LegacyTrace.Result.parse(x.format()))
        assertNull(LegacyTrace.Result.parse("junk"))
    }

    @Test
    fun coverSidesFromTheDownloadOrder() {
        // Minimal JPEG: SOI + SOF0 header (what ImageSize reads) + EOI.
        fun jpeg(w: Int, h: Int) = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8,
            (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte(), 3) + ByteArray(9) + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        for ((w, h) in listOf(1200 to 1200, 1200 to 1190, 1000 to 1000, 600 to 600, 400 to 400, 100 to 100))
            assertTrue("${w}x$h", LegacyTrace.coverSizeMatches(jpeg(w, h)))
        for ((w, h) in listOf(500 to 500, 300 to 300, 1400 to 1400, 800 to 800))
            assertFalse("${w}x$h", LegacyTrace.coverSizeMatches(jpeg(w, h)))
    }
}
