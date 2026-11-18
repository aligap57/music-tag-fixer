package ir.musictag.core

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class TagEditTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI())

    @Test fun titleFromTatalooFileName() {
        val f = "Amir-Tataloo-Didi-320.mp3"
        assertEquals("Didi", FileNameParser.titleFromFileName(f))
        assertEquals("Didi", FileNameParser.titleFromFileName(f, "Amir Tataloo"))
        assertEquals("Didi", FileNameParser.titleFromFileName(f, "Amir-Tataloo"))
    }

    @Test fun titleFromFileNameCleanup() {
        assertEquals("Soghati", FileNameParser.titleFromFileName("Hayedeh - Soghati.mp3"))
        assertEquals("I Will Survive", FileNameParser.titleFromFileName("01. Gloria Gaynor - I Will Survive (Official Audio) [320].mp3"))
        assertEquals("Shape of You", FileNameParser.titleFromFileName("Ed_Sheeran_-_Shape_of_You.mp3"))
        assertEquals("Porcelain", FileNameParser.titleFromFileName("Moby.-.Porcelain.mp3"))
        assertEquals("Bi Ehsas", FileNameParser.titleFromFileName("Shadmehr-Bi Ehsas.mp3"))
        assertEquals("Only Title", FileNameParser.titleFromFileName("Only Title.mp3"))
    }

    private fun reason(title: String, album: String?, file: String, existing: String? = null) =
        MixTitle.reviewReason(title, album, file, existing)

    @Test fun tatalooMixTitleGoesToReview() {
        val reason = reason(
            "Angel Album Mix, Vol. 1",
            "Angel Album Mix, Vol. 1 - EP",
            "Amir-Tataloo-Didi-320.mp3",
        )
        assertEquals(MixTitle.REASON, reason)
        // A previous wrong write (existing title already the mix name) is still held for review.
        assertEquals(
            MixTitle.REASON,
            reason("Angel Album Mix, Vol. 1", "Angel Album Mix, Vol. 1 - EP", "Amir-Tataloo-Didi-320.mp3", "Angel Album Mix, Vol. 1"),
        )
    }

    @Test fun mixTitlePatterns() {
        assertEquals(MixTitle.REASON, reason("Summer Mixtape", "Hits", "song.mp3"))
        assertEquals(MixTitle.REASON, reason("Club Megamix", null, "track.mp3"))
        assertEquals(MixTitle.REASON, reason("Nonstop", "Party", "dance.mp3"))
        assertEquals(MixTitle.REASON, reason("80s Compilation", null, "hits.mp3"))
        assertEquals(MixTitle.REASON, reason("Hits, Vol. 2", null, "song.mp3"))
        assertEquals(MixTitle.REASON, reason("Dance Mix, Vol. 1", null, "song.mp3"))
        assertEquals(MixTitle.REASON, reason("Love EP", null, "love.mp3"))
        assertNull(reason("Sleep", null, "sleep.mp3"))
        assertNull(reason("Episode", null, "episode.mp3"))
        assertNull(reason("Didi", "Angel Album Mix, Vol. 1 - EP", "Amir-Tataloo-Didi-320.mp3"))
    }

    @Test fun titleEqualsAlbumWithSuffix() {
        assertEquals(MixTitle.REASON, reason("Angel Album Mix, Vol. 1", "Angel Album Mix, Vol. 1 - EP", "didi.mp3"))
        // Ordinary singles (title equals album minus " - Single") are not held.
        assertNull(reason("Midnight", "Midnight - Single", "song.mp3"))
        assertNull(reason("Didi", "Didi - Single", "Amir-Tataloo-Didi-320.mp3"))
    }

    @Test fun doNotFlagWhenFileNameHasMixWordsOrTitle() {
        assertNull(reason("Angel Album Mix, Vol. 1", "Angel Album Mix, Vol. 1 - EP", "Angel Album Mix, Vol. 1.mp3"))
        assertNull(reason("Club Megamix", null, "DJ_Club_Megamix.mp3"))
        assertNull(reason("Summer Compilation", null, "Summer Compilation (Live).mp3"))
        // Existing title already contains the identified text (and is not exactly equal): leave it.
        assertNull(reason("Angel Album Mix, Vol. 1", null, "didi.mp3", "Best of Angel Album Mix, Vol. 1 (Live)"))
    }

    @Test fun verifierHoldsTatalooAndOffersFileNameTitle() {
        val first = TrackInfo(
            title = "Angel Album Mix, Vol. 1",
            artist = "Amir Tataloo",
            album = "Angel Album Mix, Vol. 1 - EP",
            source = "shazam",
        )
        val hints = SongHints("Amir-Tataloo-Didi-320.mp3", null, null, 240)
        val out = Verifier.verify(first, hints, 240, enrich = {}, confirm = { null }, textSearch = { null })
        assertTrue(out.needsReview)
        assertTrue(ReviewReason.decode(out.reason)!!.any { it.kind == ReviewReason.Kind.MIX })
        assertTrue(out.candidates.any { it.title == "Didi" && it.artist == "Amir Tataloo" })
        assertEquals("Didi", out.info.title)
    }

    @Test fun verifierWritesWhenSecondSampleIsTheSong() {
        val first = TrackInfo(title = "Angel Album Mix, Vol. 1", artist = "Amir Tataloo",
            album = "Angel Album Mix, Vol. 1 - EP", source = "shazam")
        val hints = SongHints("Amir-Tataloo-Didi-320.mp3", null, null, 240)
        val out = Verifier.verify(first, hints, 240, enrich = {}, confirm = {
            TrackInfo(title = "Didi", artist = "Amir Tataloo", album = "Didi", source = "shazam")
        }, textSearch = { null })
        assertFalse(out.needsReview)
        assertEquals("Didi", out.info.title)
        assertEquals("confirmed by another sample", out.reason)
    }

    @Test fun verifierWritesWhenFileNameAlreadyLooksLikeAMix() {
        val first = TrackInfo(title = "Club Megamix", artist = "DJ X", album = "Club Megamix", source = "shazam")
        val hints = SongHints("DJ_X_-_Club_Megamix.mp3", null, null, 180)
        val out = Verifier.verify(first, hints, 180, enrich = {}, confirm = { null }, textSearch = { null })
        assertFalse(out.needsReview)
        assertEquals("Club Megamix", out.info.title)
    }

    private fun fakeCover(): ByteArray = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(2000) { it.toByte() } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())

    private fun textFieldsRoundTrip(ext: String, src: File) {
        val f = File.createTempFile("tagedit", ".$ext"); src.copyTo(f, overwrite = true)
        val cover = fakeCover()
        val written = TrackInfo(title = "Angel Album Mix, Vol. 1", artist = "Amir Tataloo",
            album = "Angel Album Mix, Vol. 1 - EP", year = "2020", genre = "Pop",
            coverData = cover, coverMime = "image/jpeg", source = "shazam")
        val shazam = FixMarker.now("1.20", FixMarker.TYPE_TAG, "shazam")
        Tagger.write(f, written, Tagger.Options(writeLyrics = false, marker = shazam))
        Tagger.writeLyricsOnly(f, "[00:01.50] خط اول\n[00:04.20] خط دوم")
        val before = Tagger.read(f)
        assertEquals("خط اول\nخط دوم", before.lyrics?.replace("\r\n", "\n"))
        assertTrue(before.coverBytes > 0)
        val manual = FixMarker.now("1.20", FixMarker.TYPE_TAG, "Manual")
        Tagger.writeTextFields(f, Tagger.TextFields(
            title = "Didi", artist = "Amir Tataloo", album = "Didi",
            albumArtist = "Amir Tataloo", year = "2013", genre = "Rap", track = "1",
        ), manual)
        val back = Tagger.read(f)
        val fields = Tagger.readTextFields(f)
        assertEquals("Didi", fields.title)
        assertEquals("Amir Tataloo", fields.artist)
        assertEquals("Didi", fields.album)
        assertEquals("Amir Tataloo", fields.albumArtist)
        assertEquals("2013", fields.year)
        assertEquals("Rap", fields.genre)
        assertEquals("1", fields.track)
        assertEquals("خط اول\nخط دوم", back.lyrics?.replace("\r\n", "\n"))
        if (ext == "mp3") assertEquals(before.syltLines, back.syltLines)
        assertEquals(before.coverBytes, back.coverBytes)
        assertEquals(manual.format(), Tagger.readMarker(f)?.format())
        assertEquals("Manual", Tagger.readMarker(f)?.source)
    }

    @Test fun mp3TextFieldsPreserveLyricsAndCover() = textFieldsRoundTrip("mp3", res("untagged_preview.mp3"))

    @Test fun flacAndM4aTextFieldsPreserveLyricsAndCover() {
        assumeTrue("ffmpeg needed", File("/usr/bin/ffmpeg").exists())
        for (ext in listOf("flac", "m4a")) {
            val f = File.createTempFile("conv", ".$ext")
            val p = ProcessBuilder("ffmpeg", "-v", "error", "-y", "-t", "6", "-i", res("untagged_preview.mp3").path,
                "-map_metadata", "-1", "-vn", f.path).inheritIO().start()
            assertEquals(0, p.waitFor())
            textFieldsRoundTrip(ext, f)
        }
    }
}
