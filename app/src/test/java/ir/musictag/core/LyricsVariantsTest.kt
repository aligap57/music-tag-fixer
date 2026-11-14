package ir.musictag.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder

class LyricsVariantsTest {
    private val original = Lyrics.lrclibGet
    @After fun restore() { Lyrics.lrclibGet = original }

    @Test fun transliteration() {
        assertEquals("Asal", Persian.romanize("عسل"))
        assertEquals("Googoosh", Persian.romanize("گوگوش"))
        assertEquals("Ebi", Persian.latinArtist("ابی"))
        assertEquals("Shadmehr Aghili", Persian.latinArtist("شادمهر عقیلی"))
        assertEquals("Mohsen Yeganeh", Persian.latinArtist("محسن يگانه")) // Arabic yeh
        assertEquals("Hayedeh", Persian.latinArtist("هایده"))
        assertEquals("Ebi", Persian.latinArtist("Ebi"))
        // Rough romanization still matches the usual spelling for the sanity matcher.
        assertTrue(MatchCheck.similarity(Persian.romanize("سقوط"), "Soghoot") >= 0.7)
    }

    @Test fun cleanTitles() {
        assertEquals("Asal", Lyrics.cleanTitle("02 Asal (Live) [320]"))
        assertEquals("Asal", Lyrics.cleanTitle("Asal - Remastered"))
        assertEquals("Asal", Lyrics.cleanTitle("Asal feat. Someone"))
        assertEquals("Levels", Lyrics.cleanTitle("Levels (Original Mix)"))
        assertEquals("Mr. Brightside", Lyrics.cleanTitle("Mr. Brightside"))
    }

    @Test fun variantOrder() {
        val info = TrackInfo(title = "عسل (Live)", artist = "ابی")
        val v = Lyrics.nameVariants(info, "Ebi - Asal [320].mp3")
        assertEquals("ابی" to "عسل (Live)", v[0])        // (a) final tags
        assertTrue(v.contains("ابی" to "عسل"))            // (c) cleaned
        assertTrue(v.contains("Ebi" to "Asal"))            // (b) file name / transliteration
        assertTrue(v.indexOf("Ebi" to "Asal") > 0)
        // Catalog Latin names are used too.
        val i2 = TrackInfo(title = "عسل", artist = "ابی")
        Lyrics.noteAltName(i2, "Ebi", "Asal"); Lyrics.noteAltName(i2, "Tinlicker", "Children")
        assertEquals(listOf("Ebi" to "Asal"), i2.altNames)
        assertTrue(Lyrics.nameVariants(i2).contains("Ebi" to "Asal"))
    }

    private fun rec(id: Int, artist: String, track: String, dur: Double, synced: Boolean) = JSONObject()
        .put("id", id).put("artistName", artist).put("trackName", track).put("albumName", "Asal").put("duration", dur)
        .put("instrumental", false).put("plainLyrics", "plain $id").put("syncedLyrics", if (synced) "[00:01.00] synced $id" else JSONObject.NULL)

    /** Mock of LRCLIB as measured live: Persian names find nothing, Latin "Ebi - Asal" has several entries. */
    private fun mockLrclib(calls: MutableList<String>): (String) -> HttpResponse = { url ->
        calls.add(URLDecoder.decode(url, "UTF-8"))
        val u = URLDecoder.decode(url, "UTF-8")
        val latin = u.contains("Asal") && u.contains("Ebi")
        val body = when {
            u.contains("/get?") && latin -> rec(6548046, "Ebi", "Asal", 335.0, true).toString()
            u.contains("/get?") -> """{"code":404,"name":"TrackNotFound"}"""
            latin -> JSONArray().put(rec(13730311, "Ebi", "02 Asal", 338.0, true)).put(rec(6548049, "Ebi", "Asal", 335.0, true))
                .put(rec(6548891, "Ebi", "Chera", 328.0, false)).toString()
            else -> "[]"
        }
        HttpResponse(if (u.contains("/get?") && !latin) 404 else 200, body.toByteArray())
    }

    @Test fun ebiAsalFromPersianNames() {
        val calls = ArrayList<String>()
        Lyrics.lrclibGet = mockLrclib(calls)
        val info = TrackInfo(title = "عسل", artist = "ابی", album = "عسل", durationSec = 336)
        Lyrics.fetchLrclib(info, "Ebi - Asal.mp3")
        assertNotNull(info.syncedLyrics)
        assertEquals("[00:01.00] synced 6548049", info.syncedLyrics) // closest duration, exact title
        assertEquals("lrclib", info.lyricsSource)
        assertTrue(calls.size <= Lyrics.MAX_LRCLIB_CALLS)
        assertTrue(calls[0].contains("/get?artist_name=ابی"))
        assertEquals(3, calls.size) // get + Persian search + first Latin search, then stop
    }

    @Test fun ebiAsalWithoutFileNameUsesAliasAndTransliteration() {
        val calls = ArrayList<String>()
        Lyrics.lrclibGet = mockLrclib(calls)
        val info = TrackInfo(title = "عسل", artist = "ابی", durationSec = 334)
        Lyrics.fetchLrclib(info, "track01.mp3")
        assertNotNull(info.syncedLyrics)
    }

    @Test fun farDurationGivesPlainOnly() {
        val calls = ArrayList<String>()
        Lyrics.lrclibGet = mockLrclib(calls)
        val info = TrackInfo(title = "Asal", artist = "Ebi", durationSec = 300) // e.g. a radio edit
        Lyrics.fetchLrclib(info)
        assertNull(info.syncedLyrics)
        assertNotNull(info.plainLyrics)
        assertTrue(calls.size <= Lyrics.MAX_LRCLIB_CALLS)
    }

    @Test fun callsAreBounded() {
        val calls = ArrayList<String>()
        Lyrics.lrclibGet = { calls.add(it); HttpResponse(200, "[]".toByteArray()) }
        val info = TrackInfo(title = "عسل (Live) feat. X", artist = "ابی & شهره", altNames = mutableListOf("Ebi" to "Asal", "Ebi" to "Asal Live"))
        Lyrics.fetchLrclib(info, "05 - Ebi - Asal (Original Mix) [320].mp3")
        assertTrue(calls.size in 1..Lyrics.MAX_LRCLIB_CALLS)
        assertNull(info.plainLyrics)
    }

    @Test fun wrongSongIsNotUsed() {
        Lyrics.lrclibGet = { HttpResponse(200, JSONArray().put(rec(1, "Ebi", "Chera", 336.0, true)).toString().toByteArray()) }
        val info = TrackInfo(title = "Asal", artist = "Ebi", durationSec = 336)
        Lyrics.fetchLrclib(info)
        assertNull(info.syncedLyrics); assertNull(info.plainLyrics)
    }
}
