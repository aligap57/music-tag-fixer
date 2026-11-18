package ir.musictag.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileRepairTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(name: String, bytes: ByteArray): File = File(tmp.root, name).also { it.writeBytes(bytes) }

    /** The head of a song damaged the way the old versions did it: our tag, then a few cut-off bytes, then the AAC stream. */
    private fun damaged(withMarker: Boolean = true): Pair<File, ByteArray> {
        val src = file("tagsrc.mp3", Synth.mp3(40))
        Tagger.write(src, TrackInfo(title = "عسل", artist = "ابی", album = "آلبوم"),
            Tagger.Options(marker = if (withMarker) FixMarker.now("1.37", FixMarker.TYPE_TAG, "shazam") else null))
        val tagBytes = src.readBytes().let { it.copyOf(AudioFormat.detect(src).tagLen.toInt()) }
        val stream = Synth.adts(300)
        val cut = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00) + ByteArray(113) { 0x42 } // a fake mp3 header and the tail of an AAC frame
        return file("damaged.mp3", tagBytes + cut + stream) to stream
    }

    @Test fun classifiesByContent() {
        assertEquals(FileRepair.Verdict.HEALTHY, FileRepair.classify(file("a.mp3", Synth.mp3())).verdict)
        assertEquals(FileRepair.Verdict.HEALTHY, FileRepair.classify(file("a.m4a", Synth.mp4())).verdict)
        assertEquals(FileRepair.Verdict.MISMATCH_INTACT, FileRepair.classify(file("b.mp3", Synth.mp4())).verdict)
        assertEquals(FileRepair.Verdict.MISMATCH_INTACT, FileRepair.classify(file("c.mp3", Synth.adts())).verdict)
        assertEquals(FileRepair.Verdict.MISMATCH_INTACT, FileRepair.classify(file("d.m4a", Synth.mp3())).verdict)
        assertEquals(FileRepair.Verdict.UNKNOWN, FileRepair.classify(file("e.mp3", ByteArray(3000))).verdict)
        assertEquals(FileRepair.Verdict.UNKNOWN, FileRepair.classify(file("f.ogg", Synth.mp3())).verdict)
    }

    @Test fun tagPlusCutAacStreamIsRecoverable() {
        val (f, stream) = damaged()
        val plan = FileRepair.classify(f)
        assertEquals(FileRepair.Verdict.RECOVERABLE_ADTS, plan.verdict)
        val out = File(tmp.root, "fixed.mp3")
        FileRepair.rebuildAdts(f, out)
        val tagLen = plan.info.tagLen.toInt()
        val bytes = out.readBytes()
        assertArrayEquals("tag kept", f.readBytes().copyOf(tagLen), bytes.copyOf(tagLen))
        assertArrayEquals("clean stream", stream, bytes.copyOfRange(tagLen, bytes.size))
        val info = AudioFormat.detect(out)
        assertEquals(AudioKind.AAC_ADTS, info.kind)
        assertEquals(0L, info.gap)
        // the repaired file is not written to again as an mp3
        assertEquals(FileRepair.Verdict.MISMATCH_INTACT, FileRepair.classify(out).verdict)
        try { Tagger.write(out, TrackInfo(title = "x")); fail() } catch (_: FormatMismatchException) { }
    }

    @Test fun tagPlusNoAudioNeedsMarkerCheck() {
        val withTag = damaged(true).first
        val tagLen = AudioFormat.detect(withTag).tagLen
        val none = file("nodata.mp3", withTag.readBytes().copyOf(tagLen.toInt()) + ByteArray(20_000) { 0x42 })
        val plan = FileRepair.classify(none)
        assertEquals(FileRepair.Verdict.NEEDS_MARKER_CHECK, plan.verdict)
        assertTrue(FileRepair.hasMarker(none, plan.info.tagLen))
        val foreignTag = file("foreign.mp3", Synth.id3Header(300) + ByteArray(300) + ByteArray(20_000) { 0x42 })
        val p2 = FileRepair.classify(foreignTag)
        assertEquals(FileRepair.Verdict.NEEDS_MARKER_CHECK, p2.verdict)
        assertFalse(FileRepair.hasMarker(foreignTag, p2.info.tagLen))
    }

    @Test fun rebuildRefusesOtherShapes() {
        try { FileRepair.rebuildAdts(file("x.mp3", Synth.mp3()), File(tmp.root, "o.mp3")); fail() } catch (_: IllegalArgumentException) { }
    }

    /** A cover scaled down by [normalizer]; the tag, lyrics and audio around it stay. */
    @Test fun shrinkCoverKeepsTagsLyricsAndAudio() {
        val f = file("c.mp3", Synth.mp3(200))
        val original = File(tmp.root, "o.mp3").also { f.copyTo(it) }
        val big = ByteArray(900_000) { 0x55 }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() }
        val small = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4, 5, 6)
        Tagger.write(f, TrackInfo(title = "T", artist = "A", album = "B", plainLyrics = "line one\nline two", coverData = big, coverMime = "image/jpeg"),
            Tagger.Options(marker = FixMarker.now("1.37", FixMarker.TYPE_TAG, "x")))
        assertEquals(FileRepair.Verdict.HEALTHY, FileRepair.classify(f).verdict)
        val shrink = object : CoverNormalizer { override fun normalize(data: ByteArray) = small to "image/jpeg" }
        assertTrue(Tagger.shrinkCover(f, shrink))
        val info = Tagger.readCurrent(f)
        assertEquals("T", info.title); assertEquals("A", info.artist)
        assertArrayEquals(small, info.coverData)
        assertEquals("line one\nline two", Tagger.readLyrics(f))
        assertNotNull(Tagger.readMarker(f))
        WriteGuard.checkWritten(original, f, "mp3")
        assertFalse("second run changes nothing", Tagger.shrinkCover(f, object : CoverNormalizer { override fun normalize(data: ByteArray) = data to "image/jpeg" }))
    }

    @Test fun coverPolicyLimits() {
        assertTrue(CoverPolicy.fits(600, 600, 120_000, "image/jpeg"))
        assertFalse("1200 px is over the limit", CoverPolicy.fits(1200, 1200, 330_000, "image/jpeg"))
        assertFalse(CoverPolicy.fits(500, 500, 200_000, "image/jpeg"))
        assertFalse("progressive JPEG", CoverPolicy.fits(500, 500, 50_000, "image/jpeg", progressive = true))
        assertFalse(CoverPolicy.fits(500, 500, 100_000, "image/webp"))
        assertFalse(CoverPolicy.fits(0, 0, 1000, "image/jpeg"))
    }

    /** Format-wise a tagged file with a big cover is healthy: only [Id3Cover] decides whether its cover gets shrunk. */
    @Test fun normalTaggedFileIsNotTouched() {
        val f = file("n.mp3", Synth.mp3(200))
        Tagger.write(f, TrackInfo(title = "T", coverData = ByteArray(330_000) { 0x44 }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() }, coverMime = "image/jpeg"))
        assertEquals(FileRepair.Verdict.HEALTHY, FileRepair.classify(f).verdict)
    }
}
