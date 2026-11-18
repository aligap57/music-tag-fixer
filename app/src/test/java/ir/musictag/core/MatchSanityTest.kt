package ir.musictag.core

import org.junit.Assert.*
import org.junit.Test

/** 1.39: radio shows / mixes and loose file names ("Ebi-Shab-Geryeh-320.mp3" tagged as "Radio Alizo 41"). */
class MatchSanityTest {
    private fun shazam(artist: String, title: String, album: String? = null, dur: Int? = null) =
        TrackInfo(title = title, artist = artist, album = album, source = "shazam", catalogDurationSec = dur)
    private fun hints(file: String, title: String? = null, artist: String? = null, dur: Int? = 290) = SongHints(file, title, artist, dur)
    private val ebiFile = "Ebi-Shab-Geryeh-320.mp3"

    @Test fun looseSplits() {
        val s = FileNameParser.looseSplits(ebiFile)
        assertTrue(s.contains(null to "Ebi Shab Geryeh"))
        assertTrue(s.contains("Ebi" to "Shab Geryeh"))
        assertTrue(FileNameParser.looseSplits("Ebi Shab Geryeh.mp3").contains("Ebi" to "Shab Geryeh"))
        assertTrue(FileNameParser.looseSplits("Ebi_Shab_Geryeh.mp3").contains("Ebi" to "Shab Geryeh"))
        // Proper "Artist - Title" names and meaningless names give none.
        assertTrue(FileNameParser.looseSplits("Ebi - Shab Geryeh.mp3").isEmpty())
        assertTrue(FileNameParser.looseSplits("track01.mp3").isEmpty())
        assertTrue(FileNameParser.looseSplits("AUD-20230101-WA0001.mp3").isEmpty())
        assertTrue(FileNameParser.looseSplits("Retrida.mp3").isEmpty())
        assertTrue(FileNameParser.looseSplits("12345678.mp3").isEmpty())
    }

    @Test fun mixDetection() {
        assertTrue(MixTitle.looksLikeMixName("Radio Alizo 41", "Alizo"))
        assertTrue(MixTitle.looksLikeMixName("Radio Alizo 41"))
        assertTrue(MixTitle.looksLikeMixName("Persian Party Mix 2020"))
        assertTrue(MixTitle.looksLikeMixName("Tehran Nights Podcast"))
        assertTrue(MixTitle.looksLikeMixName("Episode 112"))
        assertTrue(MixTitle.looksLikeMixName("Summer Vibes Ep. 7"))
        assertTrue(MixTitle.looksLikeMixName("Live Set @ Club X"))
        assertTrue(MixTitle.looksLikeMixName("DJ Set Tehran"))
        assertTrue(MixTitle.looksLikeMixName("Nonstop Persian Dance"))
        assertTrue(MixTitle.looksLikeMixName("Megamix"))
        assertTrue(MixTitle.looksLikeMixName("Session 14"))
        assertTrue(MixTitle.looksLikeMixName("Alizo Show 23", "Alizo"))
        assertTrue(MixTitle.looksLikeMixName("رادیو جوان ۴۱"))
        assertTrue(MixTitle.looksLikeMixName("میکس شاد ایرانی"))
        assertTrue(MixTitle.looksLikeMixName("پادکست موسیقی"))
        // Ordinary songs and versions are not mixes.
        assertFalse(MixTitle.looksLikeMixName("Shab Geryeh", "Ebi"))
        assertFalse(MixTitle.looksLikeMixName("Children (Dream Mix)"))
        assertFalse(MixTitle.looksLikeMixName("Retrida (Original Mix)"))
        assertFalse(MixTitle.looksLikeMixName("Levels - Radio Edit"))
        assertFalse(MixTitle.looksLikeMixName("Song 2", "Blur"))
        assertFalse(MixTitle.looksLikeMixName("Summer of 69"))
        assertFalse(MixTitle.looksLikeMixName("7 rings"))
        assertFalse(MixTitle.looksLikeMixName("ریمیکس"))
        assertTrue(MixTitle.albumLooksLikeShow("Radio Alizo"))
        assertTrue(MixTitle.albumLooksLikeShow("Tehran Nights Podcast"))
        assertFalse(MixTitle.albumLooksLikeShow("Greatest Hits"))
        assertFalse(MixTitle.albumLooksLikeShow("Radio Edits"))
    }

    @Test fun ebiRadioAlizoIsRejected() {
        val r = shazam("Alizo", "Radio Alizo 41", album = "Radio Alizo")
        val a = MatchCheck.assess(r, hints(ebiFile), 290, strict = false)
        assertFalse(a.ok)
        assertTrue(a.flags.any { it.kind == ReviewReason.Kind.MIX })
        assertTrue(a.flags.any { it.kind == ReviewReason.Kind.MISMATCH })
        assertTrue((a.score ?: 1.0) < 0.5)
        // Same with existing tags from an earlier correct fix, and with the earlier wrong tags still in the file.
        assertFalse(MatchCheck.assess(r, hints(ebiFile, "Shab Geryeh", "Ebi"), 290, false).ok)
        assertFalse(MatchCheck.assess(r, hints(ebiFile, "Radio Alizo 41", "Alizo"), 290, false).ok)
        // Persian or spaced file names too.
        assertFalse(MatchCheck.assess(r, hints("ابی - شب گریه.mp3"), 290, false).ok)
        assertFalse(MatchCheck.assess(r, hints("Ebi Shab Geryeh.mp3"), 290, false).ok)
        // Even with no usable name, the radio-show title alone is suspicious.
        assertFalse(MatchCheck.assess(r, hints("track01.mp3"), 290, false).ok)
    }

    @Test fun normalEbiMatchesPass() {
        val ok = listOf(
            shazam("Ebi", "Shab Geryeh", album = "Shab Geryeh") to ebiFile,
            shazam("Ebi", "Shab Gerye") to ebiFile,
            shazam("Ebi", "Khalij") to "Ebi-Khalij-320.mp3",
            shazam("Ebi", "Khalij") to "Ebi - Khalij.mp3",
            shazam("ابی", "شب گریه") to ebiFile,
            shazam("Ebi", "Shab Geryeh") to "ابی - شب گریه.mp3",
            shazam("Ebi", "Shab Geryeh") to "Ebi_Shab_Geryeh_(128).mp3",
            shazam("Ebi", "Shab Geryeh") to "Ebi Shab Geryeh.mp3",
            shazam("Ebi", "Gol-e Yakh") to "Ebi-Gole-Yakh.mp3",
            shazam("Ebi", "Navazesh") to "track07.mp3",
            shazam("Ebi & Shadmehr Aghili", "Shab Geryeh") to "Shab-Geryeh.mp3",
        )
        for ((r, f) in ok) {
            val a = MatchCheck.assess(r, hints(f), 290, false)
            assertTrue("$f -> ${r.artist} - ${r.title}: ${a.flags}", a.ok)
        }
        assertTrue((MatchCheck.score(shazam("Ebi", "Shab Geryeh"), hints(ebiFile)) ?: 0.0) >= 0.9)
    }

    @Test fun clearlyDifferentSongFromLooseName() {
        assertFalse(MatchCheck.assess(shazam("Googoosh", "Talagh"), hints(ebiFile), 290, false).ok)
        // A single word name says too little.
        assertTrue(MatchCheck.assess(shazam("Googoosh", "Talagh"), hints("Retrida.mp3"), 290, false).ok)
    }

    @Test fun strictResultsNeedTheArtistForLooseNames() {
        // A text search must name the artist: "Shab Geryeh" by someone else is not enough for "Ebi-Shab-Geryeh".
        val other = TrackInfo(title = "Shab Geryeh", artist = "Someone Else", source = "deezer-text")
        assertFalse(MatchCheck.assess(other, hints(ebiFile), 290, true).ok)
        val right = TrackInfo(title = "Shab Geryeh", artist = "Ebi", source = "deezer-text")
        assertTrue(MatchCheck.assess(right, hints(ebiFile), 290, true).ok)
    }

    @Test fun verifierRejectsRadioAlizoAndFindsEbi() {
        val enrich: (TrackInfo) -> Unit = {}
        val radio = shazam("Alizo", "Radio Alizo 41", album = "Radio Alizo")
        // Another sample hits the real song: that one is written.
        var confirms = 0
        val viaSample = Verifier.verify(radio, hints(ebiFile), 290, enrich,
            confirm = { confirms++; if (confirms == 2) shazam("Ebi", "Shab Geryeh") else radio.copy() }, textSearch = { null })
        assertFalse(viaSample.needsReview); assertEquals("Ebi", viaSample.info.artist); assertEquals(2, confirms)
        // Every sample says Radio Alizo (stops after 2 agreeing), another service finds Ebi.
        confirms = 0
        val viaOther = Verifier.verify(radio, hints(ebiFile), 290, enrich, confirm = { confirms++; radio.copy() }, textSearch = { null },
            others = { listOf(TrackInfo(title = "Shab Geryeh", artist = "Ebi", source = "acrcloud")) })
        assertFalse(viaOther.needsReview); assertEquals("acrcloud", viaOther.info.source); assertEquals(2, confirms)
        // Nothing but the text search ("Ebi Shab Geryeh"): a strong match is written.
        val viaText = Verifier.verify(radio, hints(ebiFile), 290, enrich, confirm = { null },
            textSearch = { TrackInfo(title = "Shab Geryeh", artist = "Ebi", source = "deezer-text", catalogDurationSec = 288) })
        assertFalse(viaText.needsReview); assertEquals("deezer-text", viaText.info.source)
        // Nothing fits: review, never written; the reason says why.
        val review = Verifier.verify(radio, hints(ebiFile), 290, enrich, confirm = { radio.copy() }, textSearch = { null })
        assertTrue(review.needsReview)
        val flags = ReviewReason.decode(review.reason)!!
        assertTrue(flags.any { it.kind == ReviewReason.Kind.MIX && it.detail == "Radio Alizo 41" })
        assertTrue(flags.any { it.kind == ReviewReason.Kind.MISMATCH && it.detail.contains("Shab Geryeh") })
        assertTrue(flags.any { it.kind == ReviewReason.Kind.RETRIED })
        assertTrue(flags.any { it.kind == ReviewReason.Kind.NO_CONFIRM })
        // The file-name title is offered as a choice.
        assertTrue(review.candidates.any { it.title?.contains("Shab Geryeh") == true })
        // A normal Ebi match needs nothing more.
        confirms = 0
        assertFalse(Verifier.verify(shazam("Ebi", "Shab Geryeh"), hints(ebiFile), 290, enrich, { confirms++; null }, { null }).needsReview)
        assertEquals(0, confirms)
    }

    @Test fun meaninglessNamesKeepOldBehaviour() {
        val enrich: (TrackInfo) -> Unit = {}
        var confirms = 0
        val out = Verifier.verify(shazam("Tinlicker", "Children"), hints("track01.mp3"), 290, enrich, { confirms++; null }, { null })
        assertFalse(out.needsReview); assertEquals(0, confirms)
        assertFalse(Verifier.verify(shazam("Tinlicker", "Children"), hints("AUD-20230101-WA0001.mp3"), 290, enrich, { null }, { null }).needsReview)
    }

    @Test fun auditOfExistingTags() {
        // Already written wrong: flagged for review.
        val f = MatchCheck.audit("Radio Alizo 41", "Alizo", "Radio Alizo", ebiFile)
        assertTrue(f.any { it.kind == ReviewReason.Kind.MIX }); assertTrue(f.any { it.kind == ReviewReason.Kind.MISMATCH })
        assertTrue(MatchCheck.audit("Talagh", "Googoosh", null, "Ebi - Shab Geryeh.mp3").any { it.kind == ReviewReason.Kind.MISMATCH })
        // Fine tags, or nothing to compare with.
        assertTrue(MatchCheck.audit("Shab Geryeh", "Ebi", "Shab Geryeh", ebiFile).isEmpty())
        assertTrue(MatchCheck.audit("شب گریه", "ابی", null, ebiFile).isEmpty())
        assertTrue(MatchCheck.audit("Children", "Tinlicker", null, "track01.mp3").isEmpty())
        assertTrue(MatchCheck.audit("Titanium (feat. Sia)", "David Guetta", null, "Sia - Titanium.mp3").isEmpty())
        // A mix the file name itself announces is expected.
        assertTrue(MatchCheck.audit("Radio Alizo 41", "Alizo", null, "Radio Alizo 41.mp3").isEmpty())
    }

    @Test fun reasonRoundTrip() {
        val flags = listOf(ReviewReason.Flag(ReviewReason.Kind.MIX, "Radio Alizo 41"), ReviewReason.Flag(ReviewReason.Kind.RETRIED, "3"))
        assertEquals(flags, ReviewReason.decode(ReviewReason.encode(flags)))
        assertNull(ReviewReason.decode("differs from filename \"Angelov - Retrida\""))
    }

    @Test fun textSearchTriesLooseSplits() {
        val q = TextSearch.queries(hints(ebiFile))
        assertTrue(q.toString(), q.contains("Ebi" to "Shab Geryeh"))
    }
}
