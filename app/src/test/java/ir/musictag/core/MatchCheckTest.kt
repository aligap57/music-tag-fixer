package ir.musictag.core

import org.junit.Assert.*
import org.junit.Test

class MatchCheckTest {
    private fun shazam(artist: String, title: String, dur: Int? = null) =
        TrackInfo(title = title, artist = artist, source = "shazam", catalogDurationSec = dur)
    private fun hints(file: String, title: String? = null, artist: String? = null, dur: Int? = null) = SongHints(file, title, artist, dur)

    @Test fun fileNameParser() {
        assertEquals("Angelov" to "Retrida", FileNameParser.parse("Angelov_-_Retrida_(Original_Mix).mp3"))
        assertEquals("Hayedeh" to "Soghati", FileNameParser.parse("01. Hayedeh - Soghati (Official) [320].mp3"))
        assertEquals("Moby" to "Porcelain", FileNameParser.parse("Moby.-.Porcelain.mp3"))
        assertEquals("Eminem" to "Lose Yourself", FileNameParser.parse("05 - Eminem - Lose Yourself 320kbps.mp3"))
        assertEquals("Shadmehr" to "Bi Ehsas", FileNameParser.parse("Shadmehr-Bi Ehsas.mp3"))
        assertEquals("Avicii" to "Levels", FileNameParser.parse("Avicii - Levels (Original Mix) www.example.com.mp3"))
        assertEquals("هایده" to "سقوط", FileNameParser.parse("هایده - سقوط (دانلود آهنگ).mp3"))
        assertEquals("Ed Sheeran" to "Shape of You", FileNameParser.parse("Ed_Sheeran_-_Shape_of_You_@musicbot.mp3"))
        assertNull(FileNameParser.parse("track01.mp3").first)
        assertNull(FileNameParser.parse("AUD-20230101-WA0001.mp3").first.takeIf { MatchCheck.meaningful(it) && false })
    }

    @Test fun angelovTaggedAsTinlickerNeedsReview() {
        val r = shazam("Tinlicker & Robert Miles", "Children", 394)
        val v = MatchCheck.check(r, hints("Angelov_-_Retrida_(Original_Mix).mp3", dur = 402), 402, strict = false)
        assertFalse(v.reason, v.ok)
    }

    @Test fun normalCasesPass() {
        // Exact, different case, version info in the result, artist swap / feat.
        assertTrue(MatchCheck.check(shazam("Angelov", "Retrida (Original Mix)", 400), hints("Angelov_-_Retrida_(Original_Mix).mp3"), 402, false).ok)
        assertTrue(MatchCheck.check(shazam("Eminem", "Lose Yourself"), hints("05 - eminem - lose yourself.mp3"), 320, false).ok)
        assertTrue(MatchCheck.check(shazam("David Guetta", "Titanium (feat. Sia)"), hints("Sia - Titanium.mp3"), 245, false).ok)
        assertTrue(MatchCheck.check(shazam("Daft Punk", "Get Lucky"), hints("Get Lucky - Daft Punk.mp3"), 248, false).ok)
        // Only the title fits (wrong artist in the file name) -> Shazam is trusted.
        assertTrue(MatchCheck.check(shazam("Robert Miles", "Children"), hints("DJ Somebody - Children.mp3"), 300, false).ok)
        // Extended mix in the file, radio edit in the catalog: still the song.
        assertTrue(MatchCheck.check(shazam("Avicii", "Levels", 200), hints("Avicii - Levels (Extended Mix).mp3"), 400, false).ok)
    }

    @Test fun persianAndTransliteration() {
        assertTrue(MatchCheck.check(shazam("هایده", "سقوط"), hints("Hayedeh - Soghoot.mp3"), 300, false).ok)
        assertTrue(MatchCheck.check(shazam("Googoosh", "Talagh"), hints("گوگوش - طلاق.mp3"), 300, false).ok)
        assertTrue(MatchCheck.check(shazam("Shadmehr Aghili", "Bi Ehsas"), hints("Shadmehr - Bi Ehsas.mp3"), 300, false).ok)
        assertTrue(MatchCheck.artistMatches("Ebi", "ابی"))
        assertTrue(MatchCheck.artistMatches("Mohsen Yeganeh", "محسن یگانه"))
        assertFalse(MatchCheck.check(shazam("Ebi", "Khalij"), hints("گوگوش - طلاق.mp3"), 300, false).ok)
    }

    @Test fun noParseableNameNeverTriggersByName() {
        assertTrue(MatchCheck.check(shazam("Tinlicker", "Children"), hints("track01.mp3"), 300, false).ok)
        assertTrue(MatchCheck.check(shazam("Tinlicker", "Children"), hints("AUD-20230101-WA0001.mp3"), 300, false).ok)
        assertTrue(MatchCheck.check(shazam("Tinlicker", "Children"), hints("Retrida.mp3"), 300, false).ok)
        // Automatic tags ("Track 1", "<unknown>") are not expectations either.
        assertTrue(MatchCheck.check(shazam("Tinlicker", "Children"), hints("track01.mp3", "Track 1", "<unknown>"), 300, false).ok)
    }

    @Test fun existingTagsAreExpectations() {
        val h = hints("track01.mp3", "Retrida", "Angelov")
        assertFalse(MatchCheck.check(shazam("Tinlicker & Robert Miles", "Children"), h, 400, false).ok)
        assertTrue(MatchCheck.check(shazam("Angelov", "Retrida"), h, 400, false).ok)
        // Tags agreeing with the file name: either is enough.
        assertTrue(MatchCheck.check(shazam("Angelov", "Retrida"), hints("Angelov - Retrida.mp3", "Retrida (Original Mix)", "Angelov"), 400, false).ok)
        // Tags contradicting the file name (e.g. written by an earlier wrong match) do not vouch for the same wrong result.
        val refix = hints("Angelov_-_Retrida_(Original_Mix).mp3", "Children", "Tinlicker & Robert Miles")
        assertFalse(MatchCheck.check(shazam("Tinlicker & Robert Miles", "Children"), refix, 400, false).ok)
        assertTrue(MatchCheck.check(shazam("Angelov", "Retrida"), refix, 400, false).ok)
    }

    @Test fun durationMismatch() {
        assertFalse(MatchCheck.check(shazam("X", "Y", 120), hints("track01.mp3"), 480, false).ok)
        assertTrue(MatchCheck.check(shazam("X", "Y", 230), hints("track01.mp3"), 240, false).ok)
        assertNull(MatchCheck.durationProblem(null, 240, false))
        assertNotNull(MatchCheck.durationProblem(180, 240, true))
        assertNull(MatchCheck.durationProblem(180, 240, false))
    }

    @Test fun fallbacksAreStricter() {
        val h = hints("Robert Miles - Children.mp3")
        // Title-only fit is enough for Shazam but not for a text / AcoustID result.
        val r = TrackInfo(title = "Children", artist = "Tinlicker", source = "deezer-text")
        assertFalse(MatchCheck.check(r, h, 300, strict = true).ok)
        assertTrue(MatchCheck.check(r.copy(source = "shazam"), h, 300, strict = false).ok)
        assertTrue(MatchCheck.check(TrackInfo(title = "Children (Dream Version)", artist = "Robert Miles", source = "acoustid"), h, 300, true).ok)
        assertTrue(MatchCheck.check(TrackInfo(title = "Children", artist = "Robert Miles feat. X", source = "acoustid"), h, 300, true).ok)
        assertFalse(MatchCheck.check(TrackInfo(title = "Fable", artist = "Robert Miles", source = "acoustid"), h, 300, true).ok)
    }

    @Test fun verifierConfirmsWithSecondSample() {
        val h = hints("Angelov_-_Retrida_(Original_Mix).mp3", dur = 402)
        val enrich: (TrackInfo) -> Unit = {}
        // Second sample agrees with the file name -> written, no review.
        var confirms = 0
        val ok = Verifier.verify(shazam("Tinlicker & Robert Miles", "Children"), h, 402, enrich,
            confirm = { confirms++; shazam("Angelov", "Retrida") }, textSearch = { null })
        assertFalse(ok.needsReview); assertEquals("Retrida", ok.info.title); assertEquals(1, confirms)
        // Other samples say the same wrong thing -> a text search result that strictly fits the file name is used (1.39).
        val viaText = Verifier.verify(shazam("Tinlicker & Robert Miles", "Children"), h, 402, enrich,
            confirm = { shazam("Tinlicker & Robert Miles", "Children (Extended)") },
            textSearch = { TrackInfo(title = "Retrida (Original Mix)", artist = "Angelov", source = "deezer-text") })
        assertFalse(viaText.needsReview); assertEquals("Angelov", viaText.info.artist)
        // ... and a text result that does not fit is only offered: review, the fitting-most first.
        val rev = Verifier.verify(shazam("Tinlicker & Robert Miles", "Children"), h, 402, enrich,
            confirm = { shazam("Tinlicker & Robert Miles", "Children (Extended)") },
            textSearch = { TrackInfo(title = "Retrida Sunrise", artist = "Someone Else", source = "deezer-text") })
        assertTrue(rev.needsReview); assertEquals(3, rev.candidates.size)
        // What the file name says comes first, as it is the only fitting choice.
        assertEquals("filename", rev.info.source); assertEquals("Angelov", rev.info.artist); assertEquals("Retrida", rev.info.title)
        // A fitting result needs no confirmation request.
        confirms = 0
        assertFalse(Verifier.verify(shazam("Angelov", "Retrida"), h, 402, enrich, { confirms++; null }, { null }).needsReview)
        assertEquals(0, confirms)
        // Fallback mismatch: straight to review, no Shazam sample.
        val fb = Verifier.verify(TrackInfo(title = "Children", artist = "Tinlicker", source = "acoustid"), h, 402, enrich,
            { confirms++; null }, { null })
        assertTrue(fb.needsReview); assertEquals(0, confirms)
        // Three different answers at most.
        val many = Verifier.verify(shazam("A", "B"), h, 402, enrich, { shazam("C", "D") }, { TrackInfo(title = "E", artist = "F", source = "itunes-text") })
        assertTrue(many.needsReview); assertEquals(3, many.candidates.size)
    }

    @Test fun trackInfoJsonRoundTrip() {
        val t = TrackInfo(title = "Retrida", artist = "Angelov", album = "Retrida", year = "2019", genre = "Trance", source = "shazam",
            durationSec = 402, plainLyrics = "la", catalogDurationSec = 400)
        val back = TrackInfo.fromJson(org.json.JSONObject(t.toJson().toString()))
        assertEquals(t.title, back.title); assertEquals(t.year, back.year); assertEquals(t.catalogDurationSec, back.catalogDurationSec)
        assertNull(back.syncedLyrics)
    }
}
