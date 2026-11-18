package ir.musictag.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CoverShrinkTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun res(name: String): ByteArray = javaClass.classLoader!!.getResource(name)!!.readBytes()
    private fun jpeg(side: Int, progressive: Boolean = false): ByteArray = when {
        progressive -> res("cover500_progressive.jpg")
        side >= 1000 -> res("cover1200.jpg")
        else -> res("cover600.jpg")
    }

    /** Stands in for the app's normalizer (Android bitmaps): returns the 600 px baseline picture for anything over the policy. */
    private val normalizer = object : CoverNormalizer {
        override fun normalize(data: ByteArray): Pair<ByteArray, String>? =
            if (CoverPolicy.fits(data)) data to "image/jpeg" else res("cover600.jpg") to "image/jpeg"
    }

    @Test fun imageInfoReadsJpegHeaders() {
        val base = ImageInfo.of(jpeg(600))
        assertEquals(600, base.width); assertFalse(base.progressive)
        assertTrue(ImageInfo.of(jpeg(500, progressive = true)).progressive)
    }

    @Test fun inspectFindsTheCoverOfATaggedFile() {
        val f = File(tmp.root, "a.mp3").also { it.writeBytes(Synth.mp3(150)) }
        Tagger.write(f, TrackInfo(title = "T", coverData = jpeg(1200), coverMime = "image/jpeg"))
        val pics = f.inputStream().use { Id3Cover.inspect(it) }!!
        assertEquals(1, pics.size)
        assertEquals(1200, pics[0].width)
        assertTrue(Id3Cover.needsShrink(pics))
        val small = File(tmp.root, "b.mp3").also { it.writeBytes(Synth.mp3(150)) }
        Tagger.write(small, TrackInfo(title = "T", coverData = normalizer.normalize(jpeg(1200))!!.first, coverMime = "image/jpeg"))
        assertFalse(Id3Cover.needsShrink(small.inputStream().use { Id3Cover.inspect(it) }!!))
        assertNull(File(tmp.root, "none.bin").also { it.writeBytes(ByteArray(50)) }.inputStream().use { Id3Cover.inspect(it) })
    }

    @Test fun shrinkCoverMakesA600pxBaselineJpegAndKeepsEverythingElse() {
        val f = File(tmp.root, "c.mp3").also { it.writeBytes(Synth.mp3(250)) }
        val original = File(tmp.root, "o.mp3").also { f.copyTo(it) }
        val big = jpeg(1200)
        assertTrue("test cover is big enough", big.size > CoverPolicy.MAX_BYTES)
        Tagger.write(f, TrackInfo(title = "عنوان", artist = "هنرمند", album = "آلبوم", year = "2020", genre = "Pop", coverData = big, coverMime = "image/jpeg",
            plainLyrics = "خط اول\nخط دوم", syncedLyrics = "[00:01.00]خط اول\n[00:03.50]خط دوم"), Tagger.Options(marker = FixMarker.now("1.37", FixMarker.TYPE_TAG, "x")))
        val before = Tagger.readLyricsState(f)
        assertTrue(Tagger.shrinkCover(f, normalizer))
        val info = Tagger.readCurrent(f)
        assertEquals("عنوان", info.title); assertEquals("هنرمند", info.artist); assertEquals("آلبوم", info.album)
        val cover = info.coverData!!
        val ci = ImageInfo.of(cover)
        assertTrue("side ${ci.width}", ci.width <= CoverPolicy.MAX_SIDE && ci.height <= CoverPolicy.MAX_SIDE)
        assertFalse(ci.progressive)
        assertTrue("size ${cover.size}", cover.size <= CoverPolicy.MAX_BYTES)
        assertEquals(before.fieldText, Tagger.readLyricsState(f).fieldText)
        assertTrue(Tagger.readLyricsState(f).hasSylt)
        assertNotNull(Tagger.readMarker(f))
        WriteGuard.checkWritten(original, f, "mp3")
        assertFalse(Tagger.shrinkCover(f, normalizer)) // second run: nothing left to do
    }
}
