package ir.musictag.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FallbackTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI())
    private fun pcm(name: String): ShortArray {
        val sb = ByteBuffer.wrap(res(name).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(sb.remaining()).also { sb.get(it) }
    }

    @Test
    fun chromaprintMatchesFpcalcExactly() {
        val raw = Chromaprint.rawFingerprint(pcm("preview_11k_120s.s16"))
        val expected = res("fpcalc_raw.txt").readText().trim().split(",").map { it.toLong().toInt() }
        println("chromaprint: ours=${raw.size} fpcalc=${expected.size} sub-fingerprints")
        assertEquals(expected.size, raw.size)
        val same = raw.indices.count { raw[it] == expected[it] }
        println("identical sub-fingerprints: $same / ${raw.size}")
        assertEquals(expected, raw.toList())
        assertEquals(res("fpcalc_fp.txt").readText().trim(), Chromaprint.encode(raw))
    }

    @Test
    fun chromaprintThroughOurResamplerIsClose() {
        // Same 120 s but decoded at 44.1 kHz and resampled by our own Resampler (what the phone does).
        val tmp = File.createTempFile("native", ".s16")
        assertEquals(0, ProcessBuilder("ffmpeg", "-v", "error", "-y", "-i", res("untagged_preview.mp3").path, "-t", "120",
            "-f", "s16le", "-ac", "1", "-ar", "44100", tmp.path).inheritIO().start().waitFor())
        val bytes = tmp.readBytes(); tmp.delete()
        val r = Resampler(44100, Chromaprint.SAMPLE_RATE)
        r.push(Pcm.s16leToMonoFloat(bytes, bytes.size, 1))
        val raw = Chromaprint.rawFingerprint(r.finish())
        val expected = res("fpcalc_raw.txt").readText().trim().split(",").map { it.toLong().toInt() }
        val n = minOf(raw.size, expected.size)
        var diff = 0
        for (i in 0 until n) diff += Integer.bitCount(raw[i] xor expected[i])
        val ber = diff.toDouble() / (n * 32)
        println("bit error rate vs fpcalc with our resampler: $ber")
        assertTrue(ber < 0.10) // AcoustID matches comfortably below ~0.35
    }

    @Test
    fun acoustIdRequestReachesServiceAndReportsBadKey() {
        val fp = Chromaprint.encode(Chromaprint.rawFingerprint(pcm("preview_11k_120s.s16")))
        try {
            AcoustId.lookup("not-a-real-key", fp, 198)
            throw AssertionError("expected an error for an invalid key")
        } catch (e: RecognitionServiceException) {
            println("AcoustID answered: ${e.message}")
            assertTrue(e.message!!.contains("key", ignoreCase = true))
        }
    }

    @Test
    fun acoustIdParsesLookupResponse() {
        val json = JSONObject("""{"status":"ok","results":[{"score":0.97,"id":"x","recordings":[{"id":"r","title":"I Will Survive",
            "duration":198,"artists":[{"name":"Gloria Gaynor"}],
            "releases":[{"id":"rel1","title":"Love Tracks","status":"Official","date":{"year":1978}}]}]}]}""")
        val info = AcoustId.parse(json)!!
        assertEquals("I Will Survive", info.title); assertEquals("Gloria Gaynor", info.artist)
        assertEquals("Love Tracks", info.album); assertEquals("1978", info.year)
        assertEquals("https://coverartarchive.org/release/rel1/front", info.coverUrl)
        assertNull(AcoustId.parse(JSONObject("""{"status":"ok","results":[]}""")))
    }

    @Test
    fun auddLiveWithoutTokenAndParsing() {
        val wav = Wav.fromPcm16Mono(ShazamSignature.middleSegment(pcm("preview_16k.s16"), 12), 16000)
        try {
            val info = AudD.recognize("", wav)
            println("AudD without token: $info")
        } catch (e: RecognitionServiceException) {
            println("AudD without token: ${e.message}")
        }
        val info = AudD.parse(JSONObject("""{"status":"success","result":{"artist":"Gloria Gaynor","title":"I Will Survive",
            "album":"Love Tracks","release_date":"1978-10-27",
            "apple_music":{"genreNames":["Disco","Music"],"artwork":{"url":"https://x/{w}x{h}bb.jpg"}}}}"""))!!
        assertEquals("1978", info.year); assertEquals("Disco", info.genre); assertEquals("https://x/1200x1200bb.jpg", info.coverUrl)
        assertNull(AudD.parse(JSONObject("""{"status":"success","result":null}""")))
    }

    @Test
    fun acrCloudSignatureAndParsing() {
        // Reference value computed independently with Python's hmac/hashlib.
        assertEquals("rSr74sJ2KKQgm2x1J4IqUlnNFgc=", AcrCloud.signature("mykey", "mysecret", "1700000000"))
        val info = AcrCloud.parse(JSONObject("""{"status":{"code":0,"msg":"Success"},"metadata":{"music":[{"title":"Soghati",
            "artists":[{"name":"Hayedeh"}],"album":{"name":"Best of"},"release_date":"1985-01-01","genres":[{"name":"Persian"}],
            "duration_ms":369000}]}}"""))!!
        assertEquals("Soghati", info.title); assertEquals("Hayedeh", info.artist); assertEquals("1985", info.year)
        assertNull(AcrCloud.parse(JSONObject("""{"status":{"code":1001,"msg":"No result"}}""")))
    }

    @Test
    fun fileNameParsing() {
        val cases = mapOf(
            "Hayedeh - Soghati.mp3" to ("Hayedeh" to "Soghati"),
            "01. Gloria Gaynor - I Will Survive (Official Audio) [320].mp3" to ("Gloria Gaynor" to "I Will Survive"),
            "Ebi_-_Khalij_(www.upmusics.com).mp3" to ("Ebi" to "Khalij"),
            "دانلود آهنگ هایده - سوغاتی با کیفیت 320.mp3" to ("هایده" to "سوغاتی"),
            "07 - Googoosh - Pol 128kbps.mp3" to ("Googoosh" to "Pol"),
        )
        for ((name, want) in cases) {
            val got = FileNameParser.parse(name)
            println("$name -> $got")
            assertEquals(name, want, got)
        }
        assertEquals(null to "Soghati", FileNameParser.parse("Soghati.mp3"))
    }

    @Test
    fun textMatchRejectsWrongCandidates() {
        assertNull(TextMatch.score("Soghati", "Hayedeh", "Soghati", "Hayedeh", 369, 732)) // duration off
        assertNull(TextMatch.score("Soghati", "Hayedeh", "Gole Yakh", "Hayedeh", 369, 369)) // other song
        assertNull(TextMatch.score("Soghati", "Hayedeh", "Soghati", "Arash Aria", 369, 369)) // other artist
        assertNotNull(TextMatch.score("Soghati", "Hayedeh", "Soghati", "هایده", 369, 369)) // script differs, duration ok
        assertNull(TextMatch.score("Soghati", "Hayedeh", "Soghati", "هایده", null, 369)) // script differs, no duration
        assertNotNull(TextMatch.score("سوغاتی", "هايده", "سوغاتی", "هایده", 369, 371)) // Arabic vs Persian yeh
    }

    @Test
    fun textSearchFindsHayedehFromFileName() {
        val info = TextSearch.find(SongHints("Hayedeh - Soghati.mp3", null, null, 369))
        println("Text search Hayedeh - Soghati: $info")
        assertNotNull(info)
        assertEquals("Soghati", info!!.title)
        assertTrue(info.source == "deezer-text" || info.source == "itunes-text")
    }

    @Test
    fun textSearchFindsSampleFromFileName() {
        val info = TextSearch.find(SongHints("01 Gloria Gaynor - I Will Survive (Official Audio).mp3", null, null, 198))
        println("Text search sample: $info")
        assertNotNull(info)
        assertTrue(info!!.title!!.contains("Survive"))
        assertTrue(info.artist!!.contains("Gaynor"))
    }

    @Test
    fun textSearchRejectsWrongDuration() {
        val info = TextSearch.find(SongHints("Gloria Gaynor - I Will Survive.mp3", null, null, 30))
        println("Text search with wrong duration: $info")
        assertNull(info)
    }

    @Test
    fun chainUsesShazamFirstThenFallsBackToText() {
        val pcm16 = pcm("preview_16k.s16")
        val real = object : AudioSource {
            override fun window16k(position: Double): ShortArray {
                val c = (pcm16.size * position).toInt(); val h = 7 * 16000
                return pcm16.copyOfRange(maxOf(0, c - h), minOf(pcm16.size, c + h))
            }
            override fun head11k(seconds: Int) = pcm("preview_11k_120s.s16")
        }
        val a = Recognizer.identifyWithFallbacks(real, SongHints("x.mp3", null, null, 198), ServiceKeys()) { println("  chain: $it") }
        assertEquals("shazam", a!!.source)
        // Audio Shazam can't match (noise) -> text search on the file name.
        val rnd = java.util.Random(1)
        val noise = object : AudioSource {
            override fun window16k(position: Double) = ShortArray(14 * 16000) { (rnd.nextGaussian() * 3000).toInt().toShort() }
            override fun head11k(seconds: Int) = ShortArray(seconds * 11025) { (rnd.nextGaussian() * 3000).toInt().toShort() }
        }
        val b = Recognizer.identifyWithFallbacks(noise, SongHints("Hayedeh - Soghati.mp3", null, null, 369), ServiceKeys()) { println("  chain: $it") }
        println("noise + file name -> $b")
        assertNotNull(b)
        assertTrue(b!!.source!!.endsWith("-text"))
    }

    @Test
    fun deezerEnrichment() {
        val probe = Deezer.search("Gloria Gaynor I Will Survive", 3)
        assumeTrue("Deezer API not reachable from this network (HTTP 403 from Akamai)", probe.isNotEmpty())
        val info = TrackInfo(title = "I Will Survive", artist = "Gloria Gaynor", durationSec = 198)
        Deezer.enrich(info)
        println("Deezer enrich: album=${info.album} year=${info.year} genre=${info.genre} cover=${info.deezerCover}")
        assertNotNull(info.deezerCover)
    }
}
