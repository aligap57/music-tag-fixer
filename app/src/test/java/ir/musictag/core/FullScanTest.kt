package ir.musictag.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FullScanTest {
    private val rate = 16000
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI())
    private fun s16(f: File): ShortArray {
        val sb = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(sb.remaining()).also { sb.get(it) }
    }
    private fun ti(a: String, t: String, off: Double? = null) = TrackInfo(title = t, artist = a, matchOffsetSec = off)

    @Test
    fun timeFormat() {
        assertEquals("00:00", FullScan.formatTime(0.0, false))
        assertEquals("03:25", FullScan.formatTime(205.4, false))
        assertEquals("1:02:03", FullScan.formatTime(3723.0, true))
        assertEquals("0:09:48", FullScan.formatTime(588.0, true))
    }

    @Test
    fun mergeOffline() {
        val hits = listOf(
            FullScan.Hit(5.0, null), FullScan.Hit(35.0, ti("A", "One", 30.0)), FullScan.Hit(65.0, ti("A", "One", 60.0)),
            FullScan.Hit(95.0, null), // a miss inside the song is bridged
            FullScan.Hit(125.0, ti("a", "ONE", 120.0)), FullScan.Hit(155.0, ti("B", "Two", 10.0)),
            FullScan.Hit(185.0, ti("B", "Two", 40.0)), FullScan.Hit(215.0, ti("C", "Three", 200.0)), // offset way too big
        )
        val segs = FullScan.merge(hits, 300.0)
        segs.forEach { println(it) }
        assertEquals(listOf("A - One", "B - Two", "C - Three"), segs.map { it.label })
        assertEquals(0.0, segs[0].startSec, 0.01)            // 35 - 30 = 5 -> snapped to 0
        assertEquals(145.0, segs[1].startSec, 0.01)          // 155 - 10
        assertTrue(segs[2].startSec in 197.0..215.0)         // offset unusable: midway after B's last sample
        assertEquals(segs[1].startSec, segs[0].endSec, 0.01)
        assertEquals(300.0, segs[2].endSec, 0.01)
        assertEquals(3, segs[0].hits)
    }

    @Test
    fun backoffWaitsThenResumes() {
        val clip = s16(res("preview_16k.s16")).copyOfRange(0, 60 * rate)
        RateLimiterTest.fake {
            val busy = ArrayList<Long>(); var calls = 0; var resumed = 0
            val l = object : FullScan.Listener {
                override fun busy(waitMs: Long) { busy.add(waitMs) }
                override fun resumed() { resumed++ }
            }
            val r = FullScan.scan(PcmAudioSource(clip), 60.0, l) {
                calls++; if (calls <= 2) throw ShazamException("Shazam HTTP 429", 429) else ti("X", "Y", 10.0)
            }
            println("busy waits: $busy")
            assertTrue(busy.contains(34_000L) && busy.contains(68_000L)); assertTrue(resumed >= 1); assertEquals(null, r.error)
            assertEquals(1, r.segments.size)
            // Exhausted retries -> partial result with a network error, not a crash.
            val r2 = FullScan.scan(PcmAudioSource(clip), 60.0) { throw ShazamException("Shazam HTTP 429", 429) }
            assertTrue(r2.error is ServiceNetworkException)
        }
    }

    private fun preview(term: String, artistContains: String): ShortArray? {
        val q = URLEncoder.encode(term, "UTF-8")
        val js = org.json.JSONObject(Http.request("https://itunes.apple.com/search?term=$q&entity=song&limit=10").text).getJSONArray("results")
        val r = (0 until js.length()).map { js.getJSONObject(it) }.firstOrNull { it.optString("artistName").contains(artistContains, true) } ?: return null
        val m4a = File.createTempFile("prev", ".m4a"); m4a.writeBytes(Http.request(r.getString("previewUrl"), maxBytes = 5 shl 20).body)
        val raw = File.createTempFile("prev", ".s16")
        ProcessBuilder("ffmpeg", "-loglevel", "error", "-y", "-i", m4a.path, "-ac", "1", "-ar", "16000", "-f", "s16le", raw.path).start().waitFor()
        return s16(raw).also { m4a.delete(); raw.delete() }
    }

    @Test
    fun syntheticMixLive() {
        assumeTrue("ffmpeg needed", File("/usr/bin/ffmpeg").exists())
        val rnd = java.util.Random(5)
        fun quiet(sec: Int) = ShortArray(sec * rate) { (rnd.nextGaussian() * 16).toInt().toShort() }
        val parts = ArrayList<Pair<String, ShortArray>>()
        parts.add("" to quiet(20))
        parts.add("Gloria Gaynor" to s16(res("preview_16k.s16")).copyOfRange(0, 120 * rate))
        parts.add("" to quiet(15))
        parts.add("Metallica" to preview("metallica to live is to die", "Metallica")!!)
        parts.add("Queen" to preview("queen bohemian rhapsody", "Queen")!!)
        parts.add("Daft Punk" to preview("daft punk get lucky", "Daft Punk")!!)
        val truth = ArrayList<Pair<String, Double>>(); var pos = 0
        for ((n, p) in parts) { if (n.isNotEmpty()) truth.add(n to pos.toDouble() / rate); pos += p.size }
        val mix = ShortArray(pos); pos = 0
        for ((_, p) in parts) { System.arraycopy(p, 0, mix, pos, p.size); pos += p.size }
        val dur = mix.size.toDouble() / rate
        println("mix ${FullScan.formatTime(dur, false)}; truth: " + truth.joinToString { "${it.first}@${FullScan.formatTime(it.second, false)}" })
        val client = ShazamClient()
        val r = FullScan.scan(PcmAudioSource(mix), dur, log = { println("  $it") }) { ShazamClient.parse(client.recognize(it)) }
        println("samples=${r.samples} sent=${r.sent} quiet=${r.quietSkipped} error=${r.error}")
        println(FullScan.tracklistText(r))
        assertEquals(null, r.error)
        assertEquals(truth.map { it.first }, r.segments.map { s -> truth.first { s.artist.contains(it.first, true) }.first })
        for ((s, t) in r.segments.zip(truth)) assertTrue("${s.label} at ${s.startSec} vs ${t.second}", kotlin.math.abs(s.startSec - t.second) <= 20)
        assertTrue("Gloria start ${r.segments[0].startSec}", kotlin.math.abs(r.segments[0].startSec - 20) <= 3)

        // Save into an mp3 and read everything back.
        val mp3 = File.createTempFile("mix", ".mp3"); res("untagged_preview.mp3").copyTo(mp3, overwrite = true)
        Tagger.write(mp3, TrackInfo(title = "My DJ Mix", artist = "DJ Test"))
        Tagger.writeTracklist(mp3, r)
        val ch = Id3Chapters.read(mp3)
        ch.forEach { println("  CHAP ${it.startMs}-${it.endMs} ${it.title}") }
        assertEquals(r.segments.map { it.label }, ch.map { it.title })
        assertEquals((r.segments[1].startSec * 1000).toLong(), ch[1].startMs)
        val back = Tagger.read(mp3)
        assertEquals("My DJ Mix", back.title); assertEquals("DJ Test", back.artist)
        assertEquals(FullScan.tracklistText(r), back.lyrics)
        // ffprobe as an independent reader of the chapter frames.
        if (File("/usr/bin/ffprobe").exists()) {
            val out = ProcessBuilder("ffprobe", "-v", "error", "-show_chapters", "-of", "compact", mp3.path).start().inputStream.bufferedReader().readText()
            println(out)
            assertEquals(r.segments.size, out.lines().count { it.startsWith("chapter|") })
            assertTrue(out.contains(r.segments[0].label))
        }
        // Normal re-tagging keeps the chapters.
        Tagger.write(mp3, TrackInfo(title = "My DJ Mix 2", artist = "DJ Test"))
        assertEquals(ch, Id3Chapters.read(mp3))
        mp3.delete()
    }

    @Test
    fun chaptersRoundTripPersianAndM4aFlacText() {
        val mp3 = File.createTempFile("chap", ".mp3"); res("untagged_preview.mp3").copyTo(mp3, overwrite = true)
        Tagger.write(mp3, TrackInfo(title = "میکس", artist = "دی‌جی"))
        val segs = listOf(FullScan.Segment(0.0, 61.5, "هایده", "سوغاتی", null, 2, 30.0), FullScan.Segment(61.5, 120.0, "Ebi", "Khalij", null, 1, 90.0))
        val res = FullScan.Result(segs, 4, 3, 1, null, 120.0)
        Tagger.writeTracklist(mp3, res)
        val ch = Id3Chapters.read(mp3)
        assertEquals(listOf(Id3Chapters.Chapter(0, 61500, "هایده - سوغاتی"), Id3Chapters.Chapter(61500, 120000, "Ebi - Khalij")), ch)
        assertEquals("00:00 هایده - سوغاتی\n01:01 Ebi - Khalij", Tagger.read(mp3).lyrics)
        assertEquals("میکس", Tagger.read(mp3).title)
        mp3.delete()
        for (ext in listOf("m4a", "flac")) {
            val src = File("/tmp/rt_src.$ext")
            assumeTrue(File("/usr/bin/ffmpeg").exists())
            ProcessBuilder("ffmpeg", "-loglevel", "error", "-y", "-i", res("untagged_preview.mp3").path, "-t", "5",
                *(if (ext == "m4a") arrayOf("-c:a", "aac") else arrayOf()), src.path).start().waitFor()
            Tagger.write(src, TrackInfo(title = "Mix $ext", artist = "DJ"))
            Tagger.writeTracklist(src, res)
            val b = Tagger.read(src)
            println("$ext -> $b")
            assertEquals("Mix $ext", b.title); assertEquals(FullScan.tracklistText(res), b.lyrics)
            src.delete()
        }
    }
}
