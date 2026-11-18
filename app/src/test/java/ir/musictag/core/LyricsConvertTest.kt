package ir.musictag.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import ir.musictag.core.Tagger.LyricsState

class LyricsConvertTest {
    private val original = Lyrics.lrclibGet
    @After fun restore() { Lyrics.lrclibGet = original }

    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI())

    @Test fun stripsTimestampsAndMetadata() {
        val lrc = "[ar:Ebi]\n[ti:Asal]\n[al:Asal]\n[00:49.71] میام از شهر عشق\n[00:58.02] پر از تکرار\n\n[01:02.00]"
        assertEquals("میام از شهر عشق\nپر از تکرار", Lyrics.toPlainLyrics(lrc))
        assertEquals("Again", Lyrics.toPlainLyrics("[00:01.50][00:10.00]Again"))
        assertEquals("Hello\nWorld", Lyrics.toPlainLyrics("[00:12.34] Hello\r\n[00:15.00] World"))
        assertEquals("plain line", Lyrics.toPlainLyrics("plain line"))
        assertEquals("", Lyrics.toPlainLyrics("[ar:x]\n[ti:y]\n"))
    }

    @Test fun lrcDetection() {
        assertTrue(Lyrics.isLrc("[00:12.34] Hello\n[00:15.00] World"))
        assertTrue(Lyrics.isLrc("[ar:Ebi]\n[ti:Asal]\n[00:49.71] میام از شهر عشق\n[00:58.02] پر از تکرار"))
        assertFalse(Lyrics.isLrc("Hello\nWorld"))
        assertFalse(Lyrics.isLrc("[Chorus]\nla la\n[Verse 2]\nfoo"))
        assertFalse(Lyrics.isLrc(Lyrics.toPlainLyrics("[00:12.34] Hello\n[00:15.00] World")))
    }

    @Test fun formatAndParseLrcRoundTrip() {
        val lines = listOf(1500 to "خط اول", 4200 to "خط دوم")
        val lrc = Lyrics.formatLrc(lines)
        assertEquals("[00:01.50] خط اول\n[00:04.20] خط دوم", lrc)
        assertEquals(lines, Lyrics.parseLrc(lrc))
        assertEquals("خط اول\nخط دوم", Lyrics.toPlainLyrics(lrc))
    }

    @Test fun syltBytesRoundTrip() {
        val lines = listOf(1500 to "Hello", 4200 to "World")
        val back = Lyrics.parseSylt(Lyrics.syltBytes(lines), encoding = 1)
        assertEquals(lines, back)
        assertEquals(Lyrics.formatLrc(lines), Lyrics.formatLrc(back))
    }

    @Test fun mp3ConvertToPlainRemovesSylt() {
        val f = File.createTempFile("lyc", ".mp3")
        res("untagged_preview.mp3").copyTo(f, overwrite = true)
        val cover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(2000) { it.toByte() } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        Tagger.write(f, TrackInfo(title = "Asal", artist = "Ebi", album = "Asal", year = "1999",
            coverData = cover, coverMime = "image/jpeg", source = "shazam"), Tagger.Options(writeLyrics = false))
        Tagger.writeLyricsOnly(f, "[00:01.50] خط اول\n[00:04.20] خط دوم")
        val synced = Tagger.readLyricsState(f)
        assertTrue(synced.hasSylt)
        assertTrue(synced.hasSynced)
        assertTrue(synced.fieldIsLrc.not())
        assertEquals("خط اول\nخط دوم", synced.plain)
        assertNotNull(synced.syltLrc)
        assertTrue(Lyrics.isLrc(synced.syltLrc!!))
        assertEquals(listOf(1500 to "خط اول", 4200 to "خط دوم"), Lyrics.parseLrc(synced.syltLrc!!))
        val beforeCover = Tagger.read(f).coverBytes
        assertTrue(beforeCover > 0)
        val title = Tagger.read(f).title
        Tagger.writeLyricsOnly(f, synced.plain, lrcInLyricsField = false)
        val back = Tagger.readLyricsState(f)
        val read = Tagger.read(f)
        assertFalse(back.hasSylt)
        assertFalse(back.hasSynced)
        assertEquals("خط اول\nخط دوم", back.plain.replace("\r\n", "\n"))
        assertEquals(0, read.syltLines)
        assertEquals(title, read.title)
        assertEquals(beforeCover, read.coverBytes)
    }

    @Test fun mp3LrcInFieldIsDetectedAndPromoted() {
        val f = File.createTempFile("lyc", ".mp3")
        res("untagged_preview.mp3").copyTo(f, overwrite = true)
        val lrc = "[00:01.50] خط اول\n[00:04.20] خط دوم"
        Tagger.writeLyricsOnly(f, lrc, lrcInLyricsField = true)
        val st = Tagger.readLyricsState(f)
        assertTrue(st.hasSylt) // writeLyricsOnly with LRC also writes SYLT
        // 1.40: the mp3 USLT is always plain, even with lrcInLyricsField.
        assertFalse(st.fieldIsLrc)
        assertTrue(st.hasSynced)
        assertTrue(st.canPromoteLocal(true).not()) // has SYLT, no promote needed
        // An older file with LRC only in USLT (no SYLT) is still detected and can be promoted.
        val old = LyricsState(fieldText = lrc, hasSylt = false, syltLrc = null)
        assertTrue(old.canPromoteLocal(true))
    }

    @Test fun flacWritesLrcInFieldWhenRequested() {
        assumeTrue("ffmpeg needed", File("/usr/bin/ffmpeg").exists())
        val src = File.createTempFile("conv", ".flac")
        val p = ProcessBuilder("ffmpeg", "-v", "error", "-y", "-t", "6", "-i", res("untagged_preview.mp3").path,
            "-map_metadata", "-1", "-vn", src.path).inheritIO().start()
        assertEquals(0, p.waitFor())
        val lrc = "[00:01.50] خط اول\n[00:04.20] خط دوم"
        Tagger.writeLyricsOnly(src, lrc, lrcInLyricsField = true)
        val st = Tagger.readLyricsState(src)
        assertFalse(st.hasSylt)
        assertTrue(st.fieldIsLrc)
        assertTrue(st.hasSynced)
        assertEquals("خط اول\nخط دوم", st.plain)
        Tagger.writeLyricsOnly(src, st.plain, lrcInLyricsField = false)
        val plain = Tagger.readLyricsState(src)
        assertFalse(plain.hasSynced)
        assertEquals("خط اول\nخط دوم", plain.plain.replace("\r\n", "\n"))
    }

    private fun rec(id: Int, artist: String, track: String, dur: Double, synced: Boolean) = JSONObject()
        .put("id", id).put("artistName", artist).put("trackName", track).put("duration", dur)
        .put("instrumental", false).put("plainLyrics", "plain $id")
        .put("syncedLyrics", if (synced) "[00:01.00] line one\n[00:04.00] line two" else JSONObject.NULL)

    @Test fun fetchSyncedUsesLrclibAndDurationTolerance() {
        val calls = ArrayList<String>()
        Lyrics.lrclibGet = { url ->
            calls.add(url)
            val body = JSONArray().put(rec(1, "Ebi", "Asal", 335.0, true)).toString()
            HttpResponse(200, body.toByteArray())
        }
        val found = Lyrics.fetchSyncedLyrics(TrackInfo(title = "Asal", artist = "Ebi", durationSec = 336), "Ebi - Asal.mp3")
        assertTrue(found is Lyrics.SyncedFetch.Found)
        assertEquals("[00:01.00] line one\n[00:04.00] line two", (found as Lyrics.SyncedFetch.Found).lrc)
        assertTrue(calls.isNotEmpty())
        assertTrue(calls.all { it.contains("lrclib.net") })

        // Far from 335 s: synced is not used (same as fetchLrclib).
        calls.clear()
        val miss = Lyrics.fetchSyncedLyrics(TrackInfo(title = "Asal", artist = "Ebi", durationSec = 300))
        assertTrue(miss is Lyrics.SyncedFetch.NotFound)

        val none = Lyrics.fetchSyncedLyrics(TrackInfo(title = "Asal", artist = "Ebi", durationSec = 336))
        // still Found with duration 336 in a fresh call — already tested.

        Lyrics.lrclibGet = { throw java.net.UnknownHostException("offline") }
        val net = Lyrics.fetchSyncedLyrics(TrackInfo(title = "Asal", artist = "Ebi", durationSec = 336))
        assertTrue(net is Lyrics.SyncedFetch.NetworkError)

        assertTrue(Lyrics.fetchSyncedLyrics(TrackInfo(title = "Asal", artist = null)) is Lyrics.SyncedFetch.NotFound)
    }

    /**
     * The post-preview "Save to file" path: write the fetched LRC the same way [ir.musictag.app.MainViewModel.writeSyncedLyrics]
     * does ([Tagger.writeLyricsOnly]), then the song view should reload as synced (editorText is LRC, SYLT present).
     */
    @Test fun saveSyncedFromPreviewWritePath() {
        val f = File.createTempFile("lyc", ".mp3")
        res("untagged_preview.mp3").copyTo(f, overwrite = true)
        Tagger.write(f, TrackInfo(title = "Asal", artist = "Ebi", album = "Asal"), Tagger.Options(writeLyrics = false))
        Tagger.writeLyricsOnly(f, "plain line one\nplain line two", lrcInLyricsField = false)
        assertFalse(Tagger.readLyricsState(f).hasSynced)

        val fetched = "[00:01.00] line one\n[00:04.00] line two"
        // Same call as writeLyricsFile after the preview is confirmed.
        Tagger.writeLyricsOnly(f, fetched, lrcInLyricsField = false)
        val st = Tagger.readLyricsState(f)
        assertTrue(st.hasSylt)
        assertTrue(st.hasSynced)
        assertEquals("line one\nline two", st.plain)
        assertTrue(Lyrics.isLrc(st.editorText))
        assertTrue(st.editorText.contains("[00:01"))
        assertEquals("Asal", Tagger.read(f).title)
        assertEquals("Ebi", Tagger.read(f).artist)
    }


    @Test fun planToLrcPromotesLocalLrcOnMp3() {
        val st = Tagger.LyricsState(fieldText = "[00:01.00] one\n[00:04.00] two", hasSylt = false, syltLrc = null)
        assertTrue(st.fieldIsLrc)
        assertEquals(LyricsConvert.Plan.PromoteLocal, LyricsConvert.planToLrc(st, isMp3 = true))
        assertEquals(LyricsConvert.Plan.AlreadySynced, LyricsConvert.planToLrc(st, isMp3 = false))
    }

    @Test fun planToLrcSkipsAlreadySyncedAndFetchesPlain() {
        val synced = Tagger.LyricsState(fieldText = "one\ntwo", hasSylt = true, syltLrc = "[00:01.00] one\n[00:04.00] two")
        assertEquals(LyricsConvert.Plan.AlreadySynced, LyricsConvert.planToLrc(synced, isMp3 = true))
        val plain = Tagger.LyricsState(fieldText = "one\ntwo", hasSylt = false, syltLrc = null)
        assertEquals(LyricsConvert.Plan.Fetch, LyricsConvert.planToLrc(plain, isMp3 = true))
        val empty = Tagger.LyricsState()
        assertEquals(LyricsConvert.Plan.Fetch, LyricsConvert.planToLrc(empty, isMp3 = true))
    }

    @Test fun planToPlain() {
        val synced = Tagger.LyricsState(fieldText = "one", hasSylt = true, syltLrc = "[00:01.00] one")
        assertEquals(LyricsConvert.Plan.AlreadySynced, LyricsConvert.planToPlain(synced))
        val lrcField = Tagger.LyricsState(fieldText = "[00:01.00] one\n[00:04.00] two", hasSylt = false, syltLrc = null)
        assertEquals(LyricsConvert.Plan.AlreadySynced, LyricsConvert.planToPlain(lrcField))
        val plain = Tagger.LyricsState(fieldText = "one\ntwo", hasSylt = false, syltLrc = null)
        assertEquals(LyricsConvert.Plan.AlreadyPlain, LyricsConvert.planToPlain(plain))
        assertEquals(LyricsConvert.Plan.NoLyrics, LyricsConvert.planToPlain(Tagger.LyricsState()))
    }

    @Test fun searchInfoUsesTagsThenFileName() {
        val fromTags = LyricsConvert.searchInfo(
            Tagger.TextFields(title = "Didi", artist = "Amir Tataloo"),
            songTitle = "Angel Album Mix, Vol. 1", songArtist = "Amir Tataloo",
            displayName = "Amir-Tataloo-Didi-320.mp3", durationMs = 240_000,
        )
        assertEquals("Didi", fromTags.title)
        assertEquals("Amir Tataloo", fromTags.artist)
        assertEquals(240, fromTags.durationSec)
        val fromName = LyricsConvert.searchInfo(
            Tagger.TextFields(),
            songTitle = null, songArtist = null,
            displayName = "Hayedeh - Soghati.mp3", durationMs = 0,
        )
        assertEquals("Soghati", fromName.title)
        assertEquals("Hayedeh", fromName.artist)
        assertNull(fromName.durationSec)
        assertTrue(LyricsConvert.hasSearchNames(fromName))
        assertFalse(LyricsConvert.hasSearchNames(TrackInfo(title = "X", artist = null)))
    }
}
