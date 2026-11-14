package ir.musictag.core

import org.junit.Assert.*
import org.junit.Test

class AlbumChooserTest {
    private fun c(album: String, year: String?, src: String = "itunes", aa: String? = null, type: String? = null) =
        AlbumCandidate(album, year, src, aa, type)

    @Test fun compilationDetection() {
        val a = "Robert Miles"
        for (n in listOf("Greatest Hits of the 90s", "The Best of Trance", "Now That's What I Call Music! 34", "Ibiza Annual 2019",
                "Trance Collection", "Ministry of Sound: Anthems", "Summer 2021 Hits", "Cafe del Mar Vol. 5", "گلچین بهترین ها"))
            assertTrue(n, AlbumChooser.isCompilation(c(n, "2010"), a))
        assertTrue(AlbumChooser.isCompilation(c("Dreamland", "2000", aa = "Various Artists"), a))
        assertTrue(AlbumChooser.isCompilation(c("Dreamland", "2000", "deezer", type = "compile"), a))
        assertTrue(AlbumChooser.isCompilation(c("Trance Anthems", "2000", aa = "Armin van Buuren"), a))
        assertFalse(AlbumChooser.isCompilation(c("Dreamland", "1996", aa = "Robert Miles"), a))
        assertFalse(AlbumChooser.isCompilation(c("Children - Single", "1995"), a, "Children"))
        assertFalse(AlbumChooser.isCompilation(c("Hitsville", "1995"), a))
        // A single named like a compilation word is still the single.
        assertFalse(AlbumChooser.isCompilation(c("Gold - Single", "1983"), "Spandau Ballet", "Gold"))
    }

    @Test fun prefersOriginalAndEarliest() {
        val info = TrackInfo(title = "Children", artist = "Robert Miles", album = "Ibiza Classics 2015", year = "2015", source = "shazam")
        info.albumCandidates += listOf(
            c("Ibiza Classics 2015", "2015", "shazam"),
            c("Greatest Hits of the 90s", "2008", aa = "Various Artists"),
            c("Dreamland (Remastered)", "2011", aa = "Robert Miles"),
            c("Dreamland", "1996", "deezer", aa = "Robert Miles", type = "album"),
        )
        AlbumChooser.apply(info)
        assertEquals("Dreamland", info.album); assertEquals("1996", info.year)
    }

    @Test fun neverDowngradesToCompilation() {
        val info = TrackInfo(title = "Retrida", artist = "Angelov", album = "Retrida", year = "2019", source = "shazam")
        info.albumCandidates += listOf(c("Retrida", "2019", "shazam"), c("Trance Top 100 2018", "2018", "deezer", "Various Artists", "compile"))
        AlbumChooser.apply(info)
        assertEquals("Retrida", info.album); assertEquals("2019", info.year)
    }

    @Test fun onlyCompilationsKeepsEarliestOfThem() {
        val info = TrackInfo(title = "X", artist = "Y", source = "shazam")
        info.albumCandidates += listOf(c("Hits 2020", "2020"), c("Best of 2019", "2019"))
        AlbumChooser.apply(info)
        assertEquals("Best of 2019", info.album)
        assertNull(AlbumChooser.choose(emptyList(), "Y"))
    }
}
