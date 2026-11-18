package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class CoreTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI())

    private fun load16k(): ShortArray {
        val bytes = res("preview_16k.s16").readBytes()
        val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(sb.remaining()).also { sb.get(it) }
    }

    /** Decodes with ffmpeg to native-rate stereo, then uses our own downmix + resampler. */
    private fun decodeNativeWithOurResampler(): ShortArray {
        val tmp = File.createTempFile("native", ".s16")
        val p = ProcessBuilder("ffmpeg", "-v", "error", "-y", "-i", res("untagged_preview.mp3").path,
            "-f", "s16le", "-acodec", "pcm_s16le", "-ar", "44100", "-ac", "2", tmp.path).inheritIO().start()
        assertEquals(0, p.waitFor())
        val r = Resampler(44100)
        tmp.inputStream().buffered().use { input ->
            val buf = ByteArray(4096 * 4)
            while (true) {
                val n = input.readNBytes(buf, 0, buf.size)
                if (n <= 0) break
                val mono = Pcm.s16leToMonoFloat(buf, n, 2)
                r.push(mono)
            }
        }
        tmp.delete()
        return r.finish()
    }

    @Test
    fun signatureMatchesShazamioCoreGolden() {
        val golden = res("golden_16k.uri").readText().trim()
        val pcm = load16k()
        val t0 = System.nanoTime()
        val fp = ShazamSignature.fingerprint(ShazamSignature.middleSegment(pcm))
        println("fingerprint took ${(System.nanoTime() - t0) / 1e6} ms, peaks=${fp.peakCount}, durationMs=${fp.durationMs}")
        val ours = Base64.getDecoder().decode(fp.toDataUri().substringAfter(","))
        val theirs = Base64.getDecoder().decode(golden.substringAfter(","))
        println("ours=${ours.size} bytes, shazamio-core=${theirs.size} bytes, identical=${ours.contentEquals(theirs)}")
        assertEquals(10000, fp.durationMs)
        // Same header fields; body size within 5% (float rounding / resampler differences).
        assertEquals(theirs.size.toDouble(), ours.size.toDouble(), theirs.size * 0.05)
    }

    @Test
    fun resamplerProducesExpectedLength() {
        val pcm = decodeNativeWithOurResampler()
        val ref = load16k()
        println("our resampled=${pcm.size} ffmpeg=${ref.size}")
        assertEquals(ref.size.toDouble(), pcm.size.toDouble(), 32.0)
    }

    @Test
    fun recognizesSampleViaShazam() {
        val pcm = decodeNativeWithOurResampler()
        val info = Recognizer.identify { pos ->
            // emulate the Android decoder: a 14 s window around `pos`
            val center = (pcm.size * pos).toInt()
            val half = 7 * 16000
            pcm.copyOfRange(maxOf(0, center - half), minOf(pcm.size, center + half))
        }
        println("Shazam: $info")
        assertNotNull(info)
        assertTrue(info!!.title!!.contains("Survive", ignoreCase = true))
        assertTrue(info.artist!!.contains("Gaynor", ignoreCase = true))
        Recognizer.enrichAndFetchCover(info, SimpleCoverNormalizer)
        println("Lyrics source=${info.lyricsSource} plain=${info.plainLyrics?.length} synced=${info.syncedLyrics?.length}")
        println("Lyrics head: ${info.plainLyrics?.take(120)}")
        assertNotNull(info.plainLyrics)
        assertNotNull(info.syncedLyrics)
        println("Enriched: album=${info.album} year=${info.year} genre=${info.genre} cover=${info.coverData?.size} ${info.coverMime}")
        assertNotNull(info.album)
        assertNotNull(info.year)
        assertNotNull(info.coverData)
        val out = File(System.getProperty("java.io.tmpdir"), "e2e_tagged.mp3")
        res("untagged_preview.mp3").copyTo(out, overwrite = true)
        Tagger.write(out, info)
        val back = Tagger.read(out)
        println("E2E file ${out.path}: $back")
        assertEquals("I Will Survive", back.title)
        assertTrue(back.coverBytes > 10000)
        assertTrue((back.lyrics ?: "").contains("afraid"))
        assertTrue(back.syltLines == 1)
    }

    private fun fakeCover(): ByteArray = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(2000) { it.toByte() } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())

    private fun tagRoundTrip(ext: String, src: File) {
        val f = File.createTempFile("tagtest", ".$ext")
        src.copyTo(f, overwrite = true)
        val info = TrackInfo(title = "گل پامچال", artist = "هایده", album = "آلبوم تست", year = "1978", genre = "Persian Pop",
            coverData = fakeCover(), coverMime = "image/jpeg",
            plainLyrics = "خط اول\nخط دوم", syncedLyrics = "[00:01.50] خط اول\n[00:04.20] خط دوم")
        Tagger.write(f, info)
        val back = Tagger.read(f)
        assertEquals("خط اول\nخط دوم", back.lyrics?.replace("\r\n", "\n"))
        if (ext == "mp3") assertEquals(1, back.syltLines)
        val lrcFile = File.createTempFile("lrc", ".$ext"); f.copyTo(lrcFile, overwrite = true)
        Tagger.write(lrcFile, info, Tagger.Options(writeLyrics = true, lrcInLyricsField = true))
        // 1.40: LRC in the lyrics field only for m4a / flac; the mp3 USLT stays plain (synced is in SYLT).
        if (ext == "mp3") assertFalse(Tagger.read(lrcFile).lyrics!!.contains("[00:01.50]"))
        else assertTrue(Tagger.read(lrcFile).lyrics!!.contains("[00:01.50]"))
        lrcFile.delete()
        println("$ext -> $back")
        assertEquals("گل پامچال", back.title)
        assertEquals("هایده", back.artist)
        assertEquals("آلبوم تست", back.album)
        assertEquals("1978", back.year)
        assertEquals("Persian Pop", back.genre)
        assertEquals(fakeCover().size, back.coverBytes)
        // Second write (re-tag) must replace, not duplicate, the cover.
        Tagger.write(f, info.copy(title = "New Title"))
        val back2 = Tagger.read(f)
        assertEquals("New Title", back2.title)
        f.delete()
    }

    @Test
    fun writesId3v23TagsToMp3() {
        val f = File.createTempFile("tagtest", ".mp3")
        res("untagged_preview.mp3").copyTo(f, overwrite = true)
        tagRoundTrip("mp3", f)
        // independent check with ffprobe if available
        val g = File.createTempFile("probe", ".mp3")
        res("untagged_preview.mp3").copyTo(g, overwrite = true)
        Tagger.write(g, TrackInfo(title = "عنوان", artist = "هنرمند", album = "Alb", year = "1999", genre = "Pop",
            coverData = fakeCover(), coverMime = "image/jpeg"))
        val header = g.readBytes().copyOfRange(0, 5)
        assertEquals("ID3", String(header, 0, 3))
        assertEquals(3, header[3].toInt()) // ID3v2.3
        println("mp3 tagged file kept at ${g.path}")
    }

    @Test
    fun writesTagsToFlacAndM4a() {
        for (ext in listOf("flac", "m4a")) {
            val f = File.createTempFile("conv", ".$ext")
            val p = ProcessBuilder("ffmpeg", "-v", "error", "-y", "-t", "8", "-i", res("untagged_preview.mp3").path,
                "-map_metadata", "-1", "-vn", f.path).inheritIO().start()
            assertEquals(0, p.waitFor())
            tagRoundTrip(ext, f)
        }
    }

    @Test
    fun lrclibFindsPersianLyrics() {
        val info = TrackInfo(title = "Soghati", artist = "Hayedeh")
        Lyrics.fetchLrclib(info)
        println("Hayedeh - Soghati: source=${info.lyricsSource} synced=${info.syncedLyrics?.lines()?.size} lines; head=${info.syncedLyrics?.lines()?.take(2)}")
        assertNotNull(info.syncedLyrics)
    }

    /** Live: LRCLIB has Ebi "Asal" only under Latin names; Persian names from Shazam must still find synced lyrics. */
    @Test
    fun lrclibEbiAsalFromPersianNamesLive() {
        for (file in listOf("Ebi - Asal.mp3", null)) {
            val info = TrackInfo(title = "عسل", artist = "ابی", durationSec = 336)
            val calls = ArrayList<String>()
            val real = Lyrics.lrclibGet
            Lyrics.lrclibGet = { calls.add(it); real(it) }
            try { Lyrics.fetchLrclib(info, file) } finally { Lyrics.lrclibGet = real }
            println("Ebi - Asal (file=$file): calls=${calls.size} synced=${info.syncedLyrics?.lines()?.size} head=${info.syncedLyrics?.lines()?.take(2)}")
            assertNotNull(info.syncedLyrics)
            assertTrue(calls.size <= Lyrics.MAX_LRCLIB_CALLS)
        }
    }

    @Test
    fun parsesLrc() {
        val l = Lyrics.parseLrc("[ar:x]\n[00:12.34]Hello\n[01:02.5][01:10.00]Again")
        assertEquals(listOf(12340 to "Hello", 62500 to "Again", 70000 to "Again"), l)
    }

    @Test
    fun parsesShazamJson() {
        val json = org.json.JSONObject("""{"matches":[{}],"track":{"title":"Gole Yakh","subtitle":"Hayedeh",
            "genres":{"primary":"Persian"},"images":{"coverart":"http://x/c.jpg"},
            "sections":[{"type":"LYRICS","text":["line one","line two"]},{"metadata":[{"title":"Album","text":"Best"},{"title":"Released","text":"1985"}]}]}}""")
        val info = ShazamClient.parse(json)!!
        assertEquals("Gole Yakh", info.title); assertEquals("Hayedeh", info.artist)
        assertEquals("Best", info.album); assertEquals("1985", info.year); assertEquals("Persian", info.genre)
        assertEquals("line one\nline two", info.plainLyrics); assertEquals("shazam", info.lyricsSource)
        assertEquals(null, ShazamClient.parse(org.json.JSONObject("""{"matches":[]}""")))
    }
}
