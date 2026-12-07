package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdStripperTest {
    private val s = AdStripper()
    private fun c(v: String) = s.clean(v)

    @Test fun bracketedSites() {
        assertEquals("Gole Yakh", c("Gole Yakh [ PapilMusic.ir ]"))
        assertEquals("Gole Yakh", c("Gole Yakh (www.MusicFa.com)"))
        assertEquals("Gole Yakh", c("Gole Yakh {RozMusic.com}"))
        assertEquals("Gole Yakh", c("【MusicFa】 Gole Yakh"))
        assertEquals("Gole Yakh", c("Gole Yakh «Upmusics.com»"))
        assertEquals("Gole Yakh", c("Gole Yakh [@PapilMusic]"))
        assertEquals("Gole Yakh", c("Gole Yakh <www.site.ir>"))
    }

    @Test fun persianExamples() {
        assertEquals("گل یخ", c("گل یخ [ PapilMusic.ir ]"))
        assertEquals("ابی", c("ابی - دانلود از پاپیل موزیک"))
        assertEquals("ابی", c("ابی (دانلود از سایت موزیک فا)"))
        assertEquals("عسل", c("عسل | کانال تلگرام: @music_channel"))
        assertEquals("شادمهر عقیلی", c("شادمهر عقیلی @RozMusic"))
        assertEquals("گل یخ", c("گل یخ www.Nex1Music.ir"))
        assertEquals("آلبوم تازه", c("آلبوم تازه - MusicDel.com"))
        assertEquals("", c("دانلود از سایت موزیک فا"))
    }

    @Test fun englishPromo() {
        assertEquals("Song", c("Song - Download from Mp3Lyrics.org"))
        assertEquals("Song", c("Song (Downloaded from www.xyz.com)"))
        assertEquals("", c("Downloaded From PapilMusic.ir"))
        assertEquals("Song", c("Song | Free Download"))
        assertEquals("Artist", c("Artist - Telegram: @channel"))
        assertEquals("Song", c("Song http://t.me/somechannel"))
        assertEquals("Song", c("Song - https://music.example.com/track/1"))
        assertEquals("", c("info@papilmusic.ir"))
        assertEquals("Song", c("Song ~ MusicFa ~"))
        assertEquals("Song", c("Song @MusicFa_Channel"))
        assertEquals("Hits 2024", c("Hits 2024 (Uploaded by DJ Junk)"))
    }

    @Test fun bareSiteNames() {
        assertEquals("Song", c("Song MusicFa"))
        assertEquals("Song", c("Song - Mp3Lyrics"))
        assertEquals("Song", c("Song (Music-Fa)"))
        assertEquals("Song", c("Song - Musicfa.com"))
    }

    @Test fun keepsLegitText() {
        for (v in listOf(
            "Mr. Mister", "will.i.am", "t.A.T.u.", "B.B. King", "Dr. Dre", "R.E.M.", "Song (Live)", "Song [Remix]",
            "Song (feat. Ebi)", "Song (Acoustic Version)", "Hello [Radio Edit]", "(What's the Story) Morning Glory?",
            "Panic! at the Disco", "AC/DC", "Sigur Rós", "M.I.A.", "Mötley Crüe", "Song - Remastered 2011",
            "ابی", "گل یخ (اجرای زنده)", "Love Me Do (Mono)", "St. Vincent", "Jay-Z", "N.W.A", "Ms. Lauryn Hill",
            "Pt. 2", "Vol. 1", "No. 5", "Live at Wembley 1986", "Rock & Roll", "Hey Jude - Remastered", "Song (2009 Remaster)",
            "The Dark Side of the Moon", "Mp3 Song Remix", "Simple Plan", "Boards of Canada", "Track 01",
            "Café Tacvba", "Everything Everything", "deadmau5", "Daft Punk - Homework", "Song <3",
        )) {
            assertEquals(v, c(v))
            assertFalse(v, s.hasJunk(v))
        }
    }

    @Test fun multilineComment() {
        val tracklist = "00:00 Artist - One\n03:20 Artist - Two\nDownloaded from www.MusicFa.com"
        assertEquals("00:00 Artist - One\n03:20 Artist - Two", c(tracklist))
        assertEquals("00:00 Artist - One\n03:20 Artist - Two", c("00:00 Artist - One\n03:20 Artist - Two"))
    }

    @Test fun nullAndBlank() {
        assertEquals(null, s.clean(null))
        assertEquals("  ", s.clean("  "))
    }

    @Test fun customRules() {
        val x = AdStripper(listOf("MySite", "re:\\bpromo\\d+\\b", "# comment", ""))
        assertEquals("Song", x.clean("Song [MySite]"))
        assertEquals("Song", x.clean("Song promo123"))
        assertEquals("Song MusicFa", x.clean("Song MusicFa"))   // not in the custom list
        assertEquals("Song", x.clean("Song (www.other.com)")) // domains are always removed
        // A broken regex is ignored instead of crashing.
        assertEquals("Song", AdStripper(listOf("re:([")).clean("Song"))
    }

    @Test fun genreAndAlbumArtist() {
        assertEquals("Pop", c("Pop - www.PapilMusic.ir"))
        assertEquals("Various Artists", c("Various Artists [MusicFa.com]"))
    }

    @Test fun hasJunk() {
        assertTrue(s.hasJunk("Song [ PapilMusic.ir ]"))
        assertTrue(s.hasJunk("Song @channel"))
    }
}
