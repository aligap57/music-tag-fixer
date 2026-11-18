package ir.musictag.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

/** Synthetic audio streams (valid headers, silent payload) so the tests need no audio files. */
object Synth {
    fun mp3(frames: Int = 120): ByteArray {
        val out = ByteArrayOutputStream()
        repeat(frames) {
            val f = ByteArray(417)
            f[0] = 0xFF.toByte(); f[1] = 0xFB.toByte(); f[2] = 0x90.toByte(); f[3] = 0x00
            for (i in 4 until f.size) f[i] = (0x11 + (it + i) % 7).toByte()
            out.write(f)
        }
        return out.toByteArray()
    }

    fun adts(frames: Int = 120, len: Int = 200): ByteArray {
        val out = ByteArrayOutputStream()
        repeat(frames) {
            val f = ByteArray(len)
            f[0] = 0xFF.toByte(); f[1] = 0xF1.toByte(); f[2] = 0x50; f[3] = (0x80 or ((len shr 11) and 3)).toByte()
            f[4] = ((len shr 3) and 0xFF).toByte(); f[5] = (((len and 7) shl 5) or 0x1F).toByte(); f[6] = 0xFC.toByte()
            for (i in 7 until len) f[i] = (0x21 + (it + i) % 9).toByte()
            out.write(f)
        }
        return out.toByteArray()
    }

    fun box(type: String, payload: ByteArray): ByteArray {
        val n = payload.size + 8
        return byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + type.toByteArray() + payload
    }

    /** ftyp + mdat + moov (not a playable m4a, but a faithful box layout for format sniffing). */
    fun mp4(): ByteArray = box("ftyp", "M4A \u0000\u0000\u0000\u0000M4A isom".toByteArray()) +
        box("mdat", ByteArray(40_000) { (it % 200).toByte() }) + box("moov", ByteArray(500) { 1 })

    fun id3Header(size: Int) = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0,
        ((size shr 21) and 0x7F).toByte(), ((size shr 14) and 0x7F).toByte(), ((size shr 7) and 0x7F).toByte(), (size and 0x7F).toByte())
}

class FormatGuardTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(name: String, bytes: ByteArray): File = File(tmp.root, name).also { it.writeBytes(bytes) }

    @Test fun detectsRealFormatFromBytes() {
        assertEquals(AudioKind.MP3, AudioFormat.detect(file("a.mp3", Synth.mp3())).kind)
        assertEquals(AudioKind.AAC_ADTS, AudioFormat.detect(file("b.mp3", Synth.adts())).kind)
        assertEquals(AudioKind.MP4, AudioFormat.detect(file("c.mp3", Synth.mp4())).kind)
        assertEquals(AudioKind.FLAC, AudioFormat.detect(file("d.flac", "fLaC".toByteArray() + ByteArray(100))).kind)
        assertEquals(AudioKind.UNKNOWN, AudioFormat.detect(file("e.mp3", ByteArray(5000) { 7 })).kind)
    }

    @Test fun skipsStackedId3TagsAndJunk() {
        val tag = Synth.id3Header(300) + ByteArray(300)
        val mp3 = tag + tag + ByteArray(1000) + Synth.mp3()
        val info = AudioFormat.detect(file("a.mp3", mp3))
        assertEquals(AudioKind.MP3, info.kind)
        assertEquals(620, info.tagLen)
        assertEquals(1000, info.gap)
    }

    @Test fun mislabeledFilesAreNeverWritten() {
        val cases = mapOf("m4a-as.mp3" to Synth.mp4(), "aac-as.mp3" to Synth.adts(), "mp3-as.m4a" to Synth.mp3(),
            "mp3-as.flac" to Synth.mp3(), "unknown.mp3" to ByteArray(4000) { 3 })
        for ((name, bytes) in cases) {
            val f = file(name, bytes)
            val before = f.readBytes()
            val info = TrackInfo(title = "T", artist = "A", album = "B")
            val calls = listOf<(File) -> Unit>(
                { Tagger.write(it, info) },
                { Tagger.writeLyricsOnly(it, "hello") },
                { Tagger.writeTextFields(it, Tagger.TextFields(title = "x")) },
                { Tagger.addMarker(it, FixMarker.now("1.38", FixMarker.TYPE_TAG, "test")) },
                { Id3Chapters.write(it, listOf(Id3Chapters.Chapter(0, 1000, "a"))) },
                { Tagger.shrinkCover(it, SimpleCoverNormalizer) },
            )
            for (c in calls) {
                try { c(f); fail("$name was written") } catch (e: FormatMismatchException) { /* expected */ }
                assertArrayEquals("$name changed", before, f.readBytes())
            }
        }
    }

    @Test fun matchingFileIsWrittenAndAudioIsUnchanged() {
        val f = file("ok.mp3", Synth.mp3())
        val original = File(tmp.root, "orig.mp3").also { f.copyTo(it) }
        Tagger.write(f, TrackInfo(title = "عنوان", artist = "هنرمند", album = "آلبوم"))
        assertEquals("عنوان", Tagger.readCurrent(f).title)
        WriteGuard.checkWritten(original, f, "mp3") // does not throw
        assertEquals(AudioPayload.of(original), AudioPayload.of(f))
    }

    @Test fun checkWrittenCatchesChangedAudio() {
        val a = file("a.mp3", Synth.mp3(100))
        val damaged = file("b.mp3", Synth.mp3(100).also { it[5000] = 0x55 })
        try { WriteGuard.checkWritten(a, damaged, "mp3"); fail() } catch (e: AudioChangedException) { }
        val cut = file("c.mp3", Synth.mp3(60))
        try { WriteGuard.checkWritten(a, cut, "mp3"); fail() } catch (e: AudioChangedException) { }
        val other = file("d.mp3", Synth.mp4())
        try { WriteGuard.checkWritten(a, other, "mp3"); fail() } catch (e: FormatMismatchException) { }
    }

    @Test fun fingerprintsMp4AndFlacByAudioOnly() {
        val m = Synth.mp4()
        val f1 = file("1.m4a", m)
        val f2 = file("2.m4a", Synth.box("ftyp", "M4A ".toByteArray() + ByteArray(8)) + Synth.box("free", ByteArray(3000)) + m.copyOfRange(m.size - 40_000 - 8 - 508, m.size))
        assertNotNull(AudioPayload.of(f1))
        assertEquals(AudioPayload.of(f1), AudioPayload.of(f2))
        val flacA = "fLaC".toByteArray() + byteArrayOf(0x80.toByte(), 0, 0, 4, 1, 2, 3, 4) + ByteArray(2000) { 9 }
        val flacB = "fLaC".toByteArray() + byteArrayOf(0x80.toByte(), 0, 0, 10) + ByteArray(10) + ByteArray(2000) { 9 }
        assertEquals(AudioPayload.of(file("a.flac", flacA)), AudioPayload.of(file("b.flac", flacB)))
    }
}
