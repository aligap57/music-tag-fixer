package ir.musictag.core

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.metadata.id3.ApicFrame
import androidx.media3.extractor.mp3.Mp3Extractor
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

/**
 * Runs the real Media3 (ExoPlayer) MP3 extractor over a file the way the in-app player does: sniff, read the ID3 tag
 * (cover, lyrics frames) and walk every audio frame, then seek. Proves a tagged file is something ExoPlayer can parse.
 */
class Media3ExtractorTest {
    @get:Rule val tmp = TemporaryFolder()

    class Result(var sniffed: Boolean = false, var samples: Int = 0, var bytes: Long = 0, var lastTimeUs: Long = 0,
                 var durationUs: Long = C.TIME_UNSET, var format: Format? = null, var metadata: Metadata? = null, var seekable: Boolean = false,
                 var timeWentBackwards: Boolean = false)

    private class FileReader(val raf: RandomAccessFile) : DataReader {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val n = raf.read(buffer, offset, length)
            return if (n < 0) C.RESULT_END_OF_INPUT else n
        }
    }

    fun parse(file: File, seekToUs: Long = -1): Result {
        val result = Result()
        RandomAccessFile(file, "r").use { raf ->
            val ex = Mp3Extractor()
            val track = object : TrackOutput {
                override fun format(format: Format) { result.format = format; result.metadata = format.metadata }
                override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
                    val buf = ByteArray(length); var got = 0
                    while (got < length) { val n = input.read(buf, got, length - got); if (n == C.RESULT_END_OF_INPUT) { if (allowEndOfInput) return n; throw java.io.EOFException() }; got += n }
                    return got
                }
                override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) { data.skipBytes(length) }
                override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                    result.samples++; result.bytes += size
                    if (timeUs < result.lastTimeUs) result.timeWentBackwards = true
                    result.lastTimeUs = timeUs
                }
            }
            val out = object : ExtractorOutput {
                override fun track(id: Int, type: Int): TrackOutput = track
                override fun endTracks() {}
                override fun seekMap(seekMap: SeekMap) { result.durationUs = seekMap.durationUs; result.seekable = seekMap.isSeekable }
            }
            val len = raf.length()
            var input = DefaultExtractorInput(FileReader(raf), 0, len)
            result.sniffed = ex.sniff(input) // like ExoPlayer: the same input is then used to read
            ex.init(out)
            val pos = PositionHolder()
            var guard = 0
            while (guard++ < 5_000_000) {
                val r = ex.read(input, pos)
                if (r == Extractor.RESULT_END_OF_INPUT) break
                if (r == Extractor.RESULT_SEEK) { raf.seek(pos.position); input = DefaultExtractorInput(FileReader(raf), pos.position, len) }
            }
            if (seekToUs >= 0) {
                ex.seek(0, seekToUs)
            }
        }
        return result
    }

    @Test fun taggedSyntheticFileParses() {
        val f = File(tmp.root, "t.mp3").also { it.writeBytes(Synth.mp3(300)) }
        val cover = ByteArray(330_000) { 0x55 }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() }
        Tagger.write(f, TrackInfo(title = "عنوان", artist = "هنرمند", album = "آلبوم", coverData = cover, coverMime = "image/jpeg",
            plainLyrics = "خط اول\nخط دوم", syncedLyrics = "[00:01.00]خط اول\n[00:03.50]خط دوم"),
            Tagger.Options(marker = FixMarker.now("1.38", FixMarker.TYPE_TAG, "t")))
        val r = parse(f)
        assertTrue(r.sniffed)
        assertEquals(300, r.samples)
        assertFalse(r.timeWentBackwards)
        val apic = (0 until (r.metadata?.length() ?: 0)).map { r.metadata!!.get(it) }.filterIsInstance<ApicFrame>()
        assertEquals(1, apic.size)
        assertEquals(cover.size, apic[0].pictureData.size)
    }

    private fun sample(n: Int): File? = File("/workspace/crash-samples/sample$n.mp3").takeIf { it.exists() }

    @Test fun userSamplesParseWithoutProblems() {
        val files = listOf(1, 2).mapNotNull { sample(it) }
        assumeTrue(files.isNotEmpty())
        for (f in files) {
            val r = parse(f)
            assertTrue("${f.name} sniff", r.sniffed)
            assertFalse("${f.name} time order", r.timeWentBackwards)
            // every frame of the file was delivered: samples * 1152 / 44100 s == duration
            assertTrue("${f.name} samples=${r.samples}", r.samples > 9000)
            val seconds = r.samples * 1152.0 / 44100
            assertEquals("${f.name} duration", seconds, r.lastTimeUs / 1e6, 1.0)
            val apic = (0 until (r.metadata?.length() ?: 0)).map { r.metadata!!.get(it) }.filterIsInstance<ApicFrame>()
            assertEquals("${f.name} apic", 1, apic.size)
            println("MEDIA3 ${f.name}: samples=${r.samples} bytes=${r.bytes} last=${r.lastTimeUs / 1e6}s dur=${r.durationUs / 1e6}s seekable=${r.seekable} apic=${apic[0].pictureData.size} fmt=${r.format?.sampleMimeType}")
        }
    }
}
